package io.github.fpqc.composecontent

import android.content.Context
import android.graphics.Canvas
import android.graphics.PixelFormat
import android.view.*
import android.widget.FrameLayout
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.viewinterop.AndroidView
import kotlinx.coroutines.suspendCancellableCoroutine

internal fun residentPages(center: Int, count: Int): IntArray {
    require(center in 0 until count)
    val pages = IntArray(3) { -1 }
    for (i in maxOf(0, center - 1)..minOf(count - 1, center + 1)) pages[i % 3] = i
    return pages
}

/** Snapshot of retained page buffers. Payload excludes stride padding, in-flight writes and shader scratch. */
data class Residency(
    val buffers: Int,
    val rgbaBytes: Long,
    val prepared: Boolean,
    /** Rejected writes to recycled slots since this surface was created. */
    val obsoleteWrites: Long,
)

internal interface MotionHost {
    fun progress(value: Float)
    fun position(page: Double)
    fun dragBy(pixels: Float)
    fun target(velocity: Float): Int
    suspend fun animateTo(page: Int, millis: Int): Boolean
    fun reset()
    fun sample(page: Int): Residency?
}

enum class Backend { Retained, ExperimentalCompositor }

/** Main thread only. The caller owns the logical page and commits after animateTo returns true. */
class ResidentMotion(
    internal val transition: Transition = Transition.Slide,
    private val onFailure: (String) -> Unit = {},
) {
    var fallbackCount = 0
        private set
    internal fun fail(reason: String) {
        if (fallbackCount != 0) return
        fallbackCount++
        android.util.Log.e("ComposeContent", "Fallback #$fallbackCount: $reason")
        onFailure(reason)
    }

    /** Signed logical progress in [-1, 1]. Positive advances the document. */
    fun progress(value: Float) { host?.progress(value) }
    suspend fun release(velocityPixelsPerSecond: Float, millis: Int): Int? {
        val destination = target(velocityPixelsPerSecond) ?: return null
        return destination.takeIf { animateTo(it, millis) }
    }

    /** Sample on demand, without subscribing to invalidations or publishing Compose state. */
    fun sample(page: Int): Residency? = host?.sample(page)

    internal var host: MotionHost? = null
    var backend = if (transition is Transition.Shader) Backend.ExperimentalCompositor else Backend.Retained
        private set

    constructor(backend: Backend, transition: Transition = Transition.Slide, onFailure: (String) -> Unit = {}) :
        this(transition, onFailure) {
        require(backend != Backend.Retained || transition !is Transition.Shader)
        require(backend != Backend.ExperimentalCompositor || transition != Transition.Stack)
        this.backend = backend
    }

    /** Read from a graphicsLayer block for Stack effects. Positive offsets are later pages. */
    internal var stack by mutableStateOf<StackFrame?>(null)
    fun pageOffset(index: Int): Float = stack?.offset(index) ?: 0f
    val backward get() = stack?.let { it.delta < 0f } ?: false
    val dragging get() = stack?.dragging ?: false

    /** Absolute logical position in page units. The host commits nearest-page changes separately. */
    fun position(page: Double) { host?.position(page) }
    fun dragBy(pixels: Float) { host?.dragBy(pixels) }
    fun target(velocity: Float): Int? = host?.target(velocity)
    suspend fun animateTo(page: Int, millis: Int): Boolean = host?.animateTo(page, millis) ?: false
    fun reset() { host?.reset() }
}

/** The current page and its available neighbors, keyed by page index. API 35+. */
@Composable
fun ResidentViewport(
    currentPage: Int,
    pageCount: Int,
    motion: ResidentMotion,
    modifier: Modifier = Modifier,
    reverse: Boolean = false,
    overview: Boolean = false,
    gapPixels: Float = 0f,
    durationMillis: Int = 220,
    background: Int = android.graphics.Color.BLACK,
    page: @Composable (Int) -> Unit,
) {
    require(currentPage in 0 until pageCount && gapPixels >= 0f)
    if (motion.backend == Backend.Retained) {
        RetainedViewport(currentPage, pageCount, motion, modifier, reverse, overview,
            gapPixels, durationMillis, background, page = page)
        return
    }
    val parent = rememberCompositionContext()
    val content = rememberUpdatedState(page)
    key(motion) {
        AndroidView(
            factory = { ResidentHost(it, motion, parent, content) },
            modifier = modifier,
            onRelease = { it.release() },
            update = {
                it.select(currentPage, pageCount, reverse)
                it.overview(overview, gapPixels, durationMillis, background)
            }
        )
    }
}

internal class ResidentHost(
    context: Context,
    private val motion: ResidentMotion,
    parent: CompositionContext,
    content: State<@Composable (Int) -> Unit>,
) : FrameLayout(context), MotionHost, SurfaceHolder.Callback, ViewTreeObserver.OnPreDrawListener {
    private val output = SurfaceView(context)
    private val ids = List(3) { mutableIntStateOf(-1) }
    private var center = -1
    private var direction = 1
    private var strip: SurfaceStrip? = null
    private var active = false
    private var offset = 0f
    private var generation = 0
    private var overview = false
    private var fraction = 0f
    private var gap = 0f
    private var paper = android.graphics.Color.BLACK
    private var position: Double? = null
    private var zoom: Choreographer.FrameCallback? = null
    private var total = 0
    private val clock = Choreographer.getInstance()
    private var scheduled = false
    private val dragFrame = Choreographer.FrameCallback { time ->
        scheduled = false
        present(time, true)
    }

    private fun cancelDrag() {
        if (scheduled) clock.removeFrameCallback(dragFrame)
        scheduled = false
    }

    private inline fun guard(block: () -> Unit) {
        if (motion.fallbackCount > 0) return
        try {
            block()
        } catch (e: Throwable) {
            if (e !is RuntimeException && e !is OutOfMemoryError && e !is LinkageError) throw e
            motion.fail("Resident viewport: $e")
        }
    }

    private fun present(time: Long, dragging: Boolean) = guard {
        val current = strip ?: return@guard
        if (offset == 0f) {
            current.reset()
        } else {
            val neighbor = center + if (offset > 0) 1 else -1
            if (!ready(neighbor)) return@guard
            val period = (1e9 / (display?.refreshRate ?: 60f).coerceAtLeast(1f)).toLong()
            current.transition(motion.transition, center % 3, neighbor % 3,
                TurnFrame(kotlin.math.abs(offset), offset < 0, direction < 0, dragging), time + period)
        }
    }

    init {
        output.holder.setFormat(PixelFormat.TRANSLUCENT)
        output.holder.addCallback(this)
        addView(output, -1, -1)
        ids.forEach { id ->
            addView(ComposeView(context).apply {
                setParentCompositionContext(parent)
                setContent {
                    val index = id.intValue
                    if (index >= 0) key(index) { content.value(index) }
                }
            }, -1, -1)
        }
    }

    private fun project() = guard {
        val current = strip ?: return@guard
        val delta = ((position ?: center.toDouble()) - center).toFloat() * direction
        current.project(StripProjection(current.width, current.height, 1f - .30f * fraction,
            gap * fraction), delta)
    }

    override fun position(page: Double) {
        if (!overview || !page.isFinite()) return
        val target = page.coerceIn(0.0, (total - 1).toDouble())
        val next = kotlin.math.floor(target + .5).toInt()
        if (next != center && !ready(next)) {
            motion.fail("Overview outran resident pages at $next")
            return
        }
        position = target
        project()
    }

    fun overview(open: Boolean, spacing: Float, millis: Int, color: Int) {
        if (paper != color) {
            paper = color
            if (active) guard { paintBackdrop(output.holder) }
        }
        if (overview == open && gap == spacing) return
        gap = spacing
        if (overview == open) {
            project()
            return
        }
        overview = open
        generation++
        cancelDrag()
        offset = 0f
        position = null
        zoom?.let(clock::removeFrameCallback)
        val start = System.nanoTime()
        val from = fraction
        val to = if (open) 1f else 0f
        val span = millis * 1e6f * android.animation.ValueAnimator.getDurationScale()
        android.os.Trace.beginSection(if (open) "CC.enterOverview" else "CC.exitOverview")
        try {
            project()
        } finally { android.os.Trace.endSection() }
        // The window and child surface have separate timelines. Mark both sides for trace joins.
        if (isAttachedToWindow && isHardwareAccelerated) {
            viewTreeObserver.registerFrameCommitCallback {
                android.os.Trace.beginSection(if (open) "CC.overviewWindowCommitted" else "CC.readerWindowCommitted")
                android.os.Trace.endSection()
            }
            invalidate()
        }
        val animation = object : Choreographer.FrameCallback {
            override fun doFrame(time: Long) {
                if (zoom !== this) return
                val t = if (span <= 0) 1f else ((time - start) / span).coerceIn(0f, 1f)
                fraction = from + (to - from) * FastOutSlowInEasing.transform(t)
                project()
                if (t < 1f) clock.postFrameCallback(this) else zoom = null
            }
        }
        zoom = animation
        clock.postFrameCallback(animation)
    }

    fun select(page: Int, count: Int, reverse: Boolean) {
        total = count
        val next = residentPages(page, count)
        val sign = if (reverse) -1 else 1
        val changed = BooleanArray(3) { next[it] != ids[it].intValue }
        if (page == center && sign == direction && changed.none { it }) return
        cancelDrag()
        generation++
        offset = 0f
        center = page
        direction = sign
        next.forEachIndexed { i, index ->
            ids[i].intValue = index
            // Keep noncurrent trees out of Android hit testing. Their local draw coordinates stay fixed.
            getChildAt(i + 1).translationX = if (index == page) 0f else 2f * resources.displayMetrics.widthPixels
            getChildAt(i + 1).importantForAccessibility =
                if (index == page) IMPORTANT_FOR_ACCESSIBILITY_AUTO else IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        }
        if (position?.let { kotlin.math.abs(it - page) > .501 } == true) position = null
        guard { strip?.arrange(offsets(), changed, ((position ?: page.toDouble()) - page).toFloat() * direction) }
        invalidate()
    }

    private fun offsets() = IntArray(3) {
        val page = ids[it].intValue
        if (page < 0) 2 else (page - center) * direction
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        motion.host = this
        viewTreeObserver.addOnPreDrawListener(this)
    }

    override fun onDetachedFromWindow() {
        viewTreeObserver.removeOnPreDrawListener(this)
        release()
        super.onDetachedFromWindow()
    }

    fun release() {
        zoom?.let(clock::removeFrameCallback)
        zoom = null
        fraction = if (overview) 1f else 0f
        if (motion.host === this) motion.host = null
        closeStrip()
    }

    private fun closeStrip() {
        cancelDrag()
        generation++
        offset = 0f
        val old = strip
        strip = null
        try { old?.close() } catch (e: RuntimeException) { motion.fail("Surface cleanup: $e") }
    }

    override fun surfaceCreated(holder: SurfaceHolder) { active = true }
    override fun surfaceChanged(holder: SurfaceHolder, format: Int, w: Int, h: Int) = guard {
        closeStrip()
        paintBackdrop(holder)
        invalidate()
    }

    private fun paintBackdrop(holder: SurfaceHolder) {
        holder.lockCanvas()?.let { canvas ->
            try { canvas.drawColor(paper, android.graphics.PorterDuff.Mode.SRC) }
            finally { holder.unlockCanvasAndPost(canvas) }
        }
        invalidate()
    }
    override fun surfaceDestroyed(holder: SurfaceHolder) {
        active = false
        closeStrip()
    }

    override fun drawChild(canvas: Canvas, child: View, drawingTime: Long): Boolean =
        child === output && super.drawChild(canvas, child, drawingTime)

    override fun onDescendantInvalidated(child: View, target: View) {
        val i = indexOfChild(child) - 1
        if (i >= 0) strip?.dirty(i)
        super.onDescendantInvalidated(child, target)
    }

    override fun onPreDraw(): Boolean {
        if (!active || !isShown || width <= 0 || height <= 0 || center < 0) return true
        guard {
            if (strip?.width != width || strip?.height != height) {
                closeStrip()
                strip = SurfaceStrip(this, width, height, 3, output.surfaceControl, motion::fail) {}.also {
                    it.arrange(offsets(), BooleanArray(3))
                }
                project()
            }
            repeat(3) { strip?.record(it, getChildAt(it + 1)) }
        }
        return true
    }

    override fun sample(page: Int) = strip?.sample(if (ready(page)) page % 3 else -1)

    private fun ready(page: Int) = page >= 0 && ids[page % 3].intValue == page &&
        strip?.available(page % 3) == true

    override fun reset() {
        cancelDrag()
        generation++
        offset = 0f
        guard { strip?.reset() }
    }

    override fun dragBy(pixels: Float) {
        if (width == 0 || !ready(center)) return
        progress(offset - pixels * direction / width)
    }

    override fun progress(value: Float) {
        if (!ready(center)) return
        generation++
        val next = value.coerceIn(-1f, 1f)
        offset = if (ready(center + if (next > 0) 1 else -1)) next else 0f
        if (motion.transition.route == Route.RENDER) {
            if (!scheduled) clock.postFrameCallback(dragFrame)
            scheduled = true
        } else present(System.nanoTime(), true)
    }

    override fun target(velocity: Float): Int {
        val delta = settleDelta(offset, -velocity * direction / width.coerceAtLeast(1))
        return if (ready(center + delta)) center + delta else center
    }

    override suspend fun animateTo(page: Int, millis: Int): Boolean {
        if (overview) {
            position = null
            project()
            return true
        }
        if (!ready(page) || !ready(center)) return false
        cancelDrag()
        val token = ++generation
        val start = System.nanoTime()
        val from = offset
        val span = millis * 1e6f * android.animation.ValueAnimator.getDurationScale()
        var finished = false
        try {
            do {
                var frameTime = System.nanoTime()
                val t = if (span <= 0 || from == (page - center).toFloat()) 1f else {
                    val time = suspendCancellableCoroutine<Long> { continuation ->
                        val tick = Choreographer.FrameCallback { continuation.resumeWith(Result.success(it)) }
                        continuation.invokeOnCancellation { clock.removeFrameCallback(tick) }
                        clock.postFrameCallback(tick)
                    }
                    frameTime = time
                    ((time - start) / span).coerceIn(0f, 1f)
                }
                if (token != generation) throw kotlinx.coroutines.CancellationException("Viewport changed")
                offset = from + (page - center - from) * FastOutSlowInEasing.transform(t)
                if (t < 1f || page == center || motion.transition.route != Route.RENDER) present(frameTime, false)
                if (motion.fallbackCount > 0) return false
            } while (t < 1f)
            finished = true
            return true
        } finally {
            if (!finished && token == generation) reset()
        }
    }
}
