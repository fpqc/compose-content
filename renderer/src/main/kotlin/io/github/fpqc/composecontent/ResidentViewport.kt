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

    internal var host: ResidentHost? = null
    fun dragBy(pixels: Float) { host?.dragBy(pixels) }
    fun target(velocity: Float): Int? = host?.target(velocity)
    suspend fun animateTo(page: Int, millis: Int): Boolean = host?.animateTo(page, millis) ?: false
    fun reset() { host?.reset() }
}

/** One live input tree and two adjacent trees, all recorded independently. API 35+. */
@Composable
fun ResidentViewport(
    currentPage: Int,
    pageCount: Int,
    motion: ResidentMotion,
    modifier: Modifier = Modifier,
    reverse: Boolean = false,
    page: @Composable (Int) -> Unit,
) {
    val parent = rememberCompositionContext()
    val content = rememberUpdatedState(page)
    key(motion) {
        AndroidView(
            factory = { ResidentHost(it, motion, parent, content) },
            modifier = modifier,
            onRelease = { it.release() },
            update = { it.select(currentPage, pageCount, reverse) }
        )
    }
}

internal class ResidentHost(
    context: Context,
    private val motion: ResidentMotion,
    parent: CompositionContext,
    content: State<@Composable (Int) -> Unit>,
) : FrameLayout(context), SurfaceHolder.Callback, ViewTreeObserver.OnPreDrawListener {
    private val output = SurfaceView(context)
    private val ids = List(3) { mutableIntStateOf(-1) }
    private var center = -1
    private var direction = 1
    private var strip: SurfaceStrip? = null
    private var active = false
    private var offset = 0f
    private var generation = 0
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

    fun select(page: Int, count: Int, reverse: Boolean) {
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
        guard { strip?.arrange(offsets(), changed) }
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
        // Publish a transparent backing frame for the SurfaceView and its child layers.
        holder.lockCanvas()?.let { canvas ->
            try { canvas.drawColor(0, android.graphics.PorterDuff.Mode.CLEAR) }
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
            }
            repeat(3) { strip?.record(it, getChildAt(it + 1)) }
        }
        return true
    }

    private fun ready(page: Int) = page >= 0 && ids[page % 3].intValue == page &&
        strip?.available(page % 3) == true

    fun reset() {
        cancelDrag()
        generation++
        offset = 0f
        guard { strip?.reset() }
    }

    fun dragBy(pixels: Float) {
        if (width == 0 || !ready(center)) return
        progress(offset - pixels * direction / width)
    }

    fun progress(value: Float) {
        if (!ready(center)) return
        generation++
        val next = value.coerceIn(-1f, 1f)
        offset = if (ready(center + if (next > 0) 1 else -1)) next else 0f
        if (motion.transition.route == Route.RENDER) {
            if (!scheduled) clock.postFrameCallback(dragFrame)
            scheduled = true
        } else present(System.nanoTime(), true)
    }

    fun target(velocity: Float): Int {
        val delta = settleDelta(offset, -velocity * direction / width.coerceAtLeast(1))
        return if (ready(center + delta)) center + delta else center
    }

    suspend fun animateTo(page: Int, millis: Int): Boolean {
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
