package io.github.fpqc.composecontent

import android.content.Context
import android.graphics.Canvas
import android.view.Choreographer
import android.view.View
import android.view.ViewTreeObserver
import android.widget.FrameLayout
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.viewinterop.AndroidView
import kotlin.math.roundToInt

@Composable
fun rememberContentState(initialPage: Int = 0): ContentState =
    remember { ContentState(initialPage) }

/** Main-thread controller. Only readiness and settled position are snapshot state. */
@Stable
class ContentState(initialPage: Int = 0) {
    init { require(initialPage >= 0) }
    var currentPage by mutableIntStateOf(initialPage)
        private set
    var isReady by mutableStateOf(false)
        private set
    internal var owner: PageHost? = null
        private set

    /** Return false if the strip isn't ready or the requested page isn't resident. */
    fun goTo(page: Int, durationMillis: Int = 0): Boolean {
        require(durationMillis >= 0)
        return owner?.navigate(page, durationMillis) ?: false
    }

    internal fun bind(host: PageHost, count: Int) {
        check(owner == null) { "A ContentState belongs to one viewport" }
        owner = host
        currentPage = currentPage.coerceAtMost(count - 1)
        isReady = true
    }

    internal fun unbind(host: PageHost) {
        if (owner === host) {
            owner = null
            isReady = false
        }
    }

    internal fun settle(page: Int) { currentPage = page }
}

/**
 * A rectangular, untransformed viewport of resident Compose pages.
 * Each page gets its own composition linked to the caller's composition context.
 * Keep controls outside this rectangle. Only the pixels of page content are exported.
 */
@Composable
fun ContentViewport(
    pageCount: Int,
    modifier: Modifier = Modifier,
    state: ContentState = rememberContentState(),
    page: @Composable (index: Int) -> Unit,
) {
    require(pageCount > 0)
    val parent = rememberCompositionContext()
    val latest = rememberUpdatedState(page)
    key(state, pageCount) {
        AndroidView(
            modifier = modifier,
            factory = { context -> PageHost(context, state, pageCount, parent, latest) },
            onRelease = { it.release() },
            update = {},
        )
    }
}

internal class PageHost(
    context: Context,
    private val state: ContentState,
    count: Int,
    parent: CompositionContext,
    page: State<@Composable (Int) -> Unit>,
) : FrameLayout(context), ViewTreeObserver.OnPreDrawListener {
    private var surface: SurfaceStrip? = null
    private val clock = Choreographer.getInstance()
    private var animation: Choreographer.FrameCallback? = null
    private var position = 0

    init {
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        descendantFocusability = FOCUS_BLOCK_DESCENDANTS
        repeat(count) { index ->
            addView(ComposeView(context).apply {
                setParentCompositionContext(parent)
                setContent { page.value(index) }
            }, -1, -1)
        }
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        viewTreeObserver.addOnPreDrawListener(this)
    }

    override fun onDetachedFromWindow() {
        viewTreeObserver.removeOnPreDrawListener(this)
        release()
        super.onDetachedFromWindow()
    }

    override fun onVisibilityAggregated(isVisible: Boolean) {
        super.onVisibilityAggregated(isVisible)
        surface?.show(isVisible)
    }

    // Live trees supply pixels only. Do not paint them into the host window.
    override fun dispatchDraw(canvas: Canvas) = Unit
    override fun dispatchTouchEvent(event: android.view.MotionEvent) = false

    override fun onDescendantInvalidated(child: View, target: View) {
        val index = indexOfChild(child)
        if (index >= 0) surface?.dirty(index)
        super.onDescendantInvalidated(child, target)
    }

    override fun onPreDraw(): Boolean {
        if (width == 0 || height == 0) {
            release()
            return true
        }
        if (!isShown) return true
        if (surface?.width != width || surface?.height != height) {
            release()
            surface = SurfaceStrip(this, width, height, childCount) {
                state.bind(this, childCount)
                position = state.currentPage * width
                surface?.move(position)
            }
        }
        val strip = checkNotNull(surface)
        strip.align()
        repeat(childCount) { strip.record(it, getChildAt(it)) }
        return true
    }

    internal fun navigate(page: Int, duration: Int): Boolean {
        if (page !in 0 until childCount) return false
        val strip = surface ?: return false
        animation?.let(clock::removeFrameCallback)
        animation = null
        val from = position
        val to = page * strip.width
        if (from == to || duration == 0 || !android.animation.ValueAnimator.areAnimatorsEnabled()) {
            position = to
            strip.move(to)
            state.settle(page)
            return true
        }
        val start = System.nanoTime()
        val span = duration * 1e6f * android.animation.ValueAnimator.getDurationScale()
        animation = object : Choreographer.FrameCallback {
            override fun doFrame(time: Long) {
                val t = ((time - start) / span).coerceIn(0f, 1f)
                val next = from + ((to - from) * FastOutSlowInEasing.transform(t)).roundToInt()
                if (next != position) {
                    position = next
                    strip.move(position)
                }
                if (t < 1f) clock.postFrameCallback(this) else {
                    animation = null
                    state.settle(page)
                }
            }
        }.also { clock.postFrameCallback(it) }
        return true
    }

    internal fun release() {
        animation?.let(clock::removeFrameCallback)
        animation = null
        state.unbind(this)
        surface?.close()
        surface = null
    }
}
