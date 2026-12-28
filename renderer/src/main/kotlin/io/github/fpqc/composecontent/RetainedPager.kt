package io.github.fpqc.composecontent

import android.animation.ValueAnimator
import android.view.Choreographer
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.ContentDrawScope
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.node.DrawModifierNode
import androidx.compose.ui.node.ModifierNodeElement
import androidx.compose.ui.node.invalidateDraw
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.zIndex
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.math.abs
import kotlin.math.roundToInt

internal data class StackFrame(val center: Int, val delta: Float, val dragging: Boolean) {
    fun offset(index: Int) = (index - center) - delta
}

internal fun visiblePair(relative: Int, delta: Float): Boolean =
    abs(relative - delta) < 1f

/** One stable composition and display list per resident page. Only the current page accepts input. */
@Composable
internal fun RetainedViewport(
    center: Int, count: Int, motion: ResidentMotion, modifier: Modifier,
    reverse: Boolean, overview: Boolean, gap: Float, duration: Int, background: Int,
    all: Boolean = false, page: @Composable (Int) -> Unit,
) {
    val zoom = animateFloatAsState(if (overview) 1f else 0f, tween(duration), label = "Overview")
    val pager = remember(motion) { RetainedPager(motion, all) }
    DisposableEffect(pager) {
        check(motion.host == null) { "A ResidentMotion belongs to one viewport" }
        motion.host = pager
        onDispose {
            pager.reset()
            motion.host = null
        }
    }
    SideEffect { pager.select(center, count, reverse, overview) }
    val range = if (all) 0 until count else maxOf(0, center - 1)..minOf(count - 1, center + 1)
    Box(modifier.clipToBounds().background(Color(background)).onSizeChanged { pager.resize(it.width) }) {
        for (index in range) key(pager, index) {
            val relative = index - center
            val order = when (motion.transition) {
                Transition.Stack -> -relative.toFloat()
                Transition.Fade -> abs(relative).toFloat()
                else -> 0f
            }
            // Park neighbors outside the hit region. Their draw node cancels this fixed placement.
            val input = if (relative == 0) Modifier else Modifier.clearAndSetSemantics {}.layout { m, c ->
                val child = m.measure(c)
                layout(child.width, child.height) { child.place(child.width * 2, 0) }
            }
            Box(Modifier.fillMaxSize().zIndex(order).then(input)
                .then(PageElement(pager, index, relative, zoom, gap))
                .graphicsLayer {
                    if (motion.transition == Transition.Fade && relative != 0) {
                        alpha = if (zoom.value > 0f) 1f else abs(pager.fade)
                    }
                }) { page(index) }
        }
    }
}

private data class PageElement(
    val pager: RetainedPager, val index: Int, val relative: Int, val zoom: State<Float>, val gap: Float,
) : ModifierNodeElement<PageNode>() {
    override fun create() = PageNode(this)
    override fun update(node: PageNode) { node.element = this }
}

private class PageNode(var element: PageElement) : Modifier.Node(), DrawModifierNode {
    override fun onAttach() { element.pager.nodes[element.index] = this }
    override fun onDetach() { element.pager.nodes.remove(element.index) }

    override fun ContentDrawScope.draw() {
        val (pager, _, relative, zoom, gap) = element
        val fraction = zoom.value
        val delta = pager.delta
        val slide = fraction > 0f || pager.overview || pager.transition == Transition.Slide
        if (!slide && !visiblePair(relative, delta)) return
        val scale = 1f - .30f * fraction
        val stride = size.width * scale + gap * fraction
        val left = if (slide) (relative - delta) * pager.direction * stride else 0f
        val x = if (fraction == 0f) left.roundToInt().toFloat() else left
        val parked = if (relative == 0) 0f else 2f * size.width
        translate(x - parked + size.width * (1f - scale) / 2f, size.height * (1f - scale) / 2f) {
            scale(scale, scale, Offset.Zero) { this@draw.drawContent() }
        }
    }
}

private class RetainedPager(private val motion: ResidentMotion, private val all: Boolean) : MotionHost {
    val nodes = mutableMapOf<Int, PageNode>()
    val transition get() = motion.transition
    var fade by mutableFloatStateOf(0f)
    var delta = 0f
        private set
    var overview = false
        private set
    var direction = 1
        private set
    private var center = -1
    private var count = 0
    private var width = 0
    private var generation = 0L
    private var absolute: Double? = null

    fun select(page: Int, total: Int, reverse: Boolean, zoom: Boolean) {
        val sign = if (reverse) -1 else 1
        if (center == page && count == total && direction == sign && overview == zoom) return
        generation++
        if (!zoom || !overview || total != count) absolute = null
        center = page
        count = total
        direction = sign
        overview = zoom
        val position = absolute?.takeIf { abs(it - page) <= .501 } ?: page.toDouble()
        show((position - page).toFloat())
    }

    fun resize(value: Int) {
        if (width != value) {
            width = value
            reset()
        }
    }

    private fun show(next: Float, dragging: Boolean = false) {
        delta = next
        when (transition) {
            Transition.Stack -> motion.stack = if (overview || next == 0f) null else StackFrame(center, next, dragging)
            Transition.Fade -> fade = next
            else -> Unit
        }
        nodes.values.forEach { it.invalidateDraw() }
    }

    private fun resident(page: Int) = page in 0 until count && (all || abs(page - center) <= 1)

    override fun sample(page: Int) = Residency(0, 0L, width > 0 && page in nodes, 0L)

    override fun position(page: Double) {
        if (!overview || !page.isFinite()) return
        val next = page.coerceIn(0.0, count - 1.0)
        absolute = next
        show((next - center).toFloat())
    }

    override fun dragBy(pixels: Float) {
        if (width > 0) progress(delta - pixels * direction / width)
    }

    override fun progress(value: Float) {
        if (overview || !value.isFinite()) return
        generation++
        show(value.coerceIn(if (center > 0) -1f else 0f, if (center + 1 < count) 1f else 0f), true)
    }

    override fun target(velocity: Float): Int {
        val step = settleDelta(delta, -velocity * direction / width.coerceAtLeast(1))
        return (center + step).coerceIn(0, count - 1)
    }

    override fun reset() {
        generation++
        absolute = null
        show(0f)
    }

    override suspend fun animateTo(page: Int, millis: Int): Boolean {
        if (overview) { reset(); return page in 0 until count }
        if (!resident(page)) return false
        val token = ++generation
        val from = delta
        val to = (page - center).toFloat()
        val span = millis * 1e6f * ValueAnimator.getDurationScale()
        val start = System.nanoTime()
        val clock = Choreographer.getInstance()
        try {
            while (span > 0f && from != to) {
                val time = suspendCancellableCoroutine<Long> { continuation ->
                    val tick = Choreographer.VsyncCallback { data ->
                        continuation.resumeWith(Result.success(data.preferredFrameTimeline.expectedPresentationTimeNanos))
                    }
                    continuation.invokeOnCancellation { clock.removeVsyncCallback(tick) }
                    clock.postVsyncCallback(tick)
                }
                if (token != generation) throw CancellationException("Viewport changed")
                val t = ((time - start) / span).coerceIn(0f, 1f)
                if (t >= 1f) break
                show(from + (to - from) * FastOutSlowInEasing.transform(t))
            }
            show(to)
            return true
        } catch (cancelled: CancellationException) {
            if (token == generation) reset()
            throw cancelled
        }
    }
}
