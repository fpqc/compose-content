package io.github.fpqc.composecontent

import android.graphics.Canvas
import android.graphics.HardwareBufferRenderer
import android.graphics.Rect
import android.graphics.RenderNode
import android.hardware.HardwareBuffer
import android.view.SurfaceControl
import android.view.View
import java.time.Duration
import java.util.concurrent.Executors

/** One native strip and one independently replaceable immutable buffer per page. */
internal class SurfaceStrip(
    private val host: View,
    val width: Int,
    val height: Int,
    count: Int,
    parent: SurfaceControl? = null,
    private val failure: (String) -> Unit = { android.util.Log.e("ComposeContent", it) },
    private val ready: () -> Unit,
) : AutoCloseable {
    private val clip = SurfaceControl.Builder().setName("ContentViewport").build()
    private val strip = SurfaceControl.Builder().setName("ContentStrip").setParent(clip).build()
    private val tx = SurfaceControl.Transaction()
    private val worker = Executors.newSingleThreadExecutor()
    private val location = IntArray(2)
    private var left = Int.MIN_VALUE
    private var top = Int.MIN_VALUE
    private val work = PageWork(count)
    private var closed = false
    private var initialized = false
    private var shader: ShaderFrames? = null
    private var activeShader: Transition.Shader? = null
    private var fading = false
    private var layout = IntArray(count) { it }
    private var lastIncoming = -1
    private var projection: StripProjection? = null

    fun project(view: StripProjection, offset: Float) {
        if (lastIncoming >= 0) restore()
        if (projection != view) {
            tx.setScale(strip, view.scale, view.scale)
            pages.forEachIndexed { i, page ->
                tx.setPosition(page.layer, layout[i] * view.stride / view.scale, 0f)
            }
        }
        projection = view
        tx.setPosition(strip, view.left(0, offset), view.top).apply()
    }


    private fun restore() {
        if (fading) {
            pages.forEachIndexed { index, page ->
                tx.setPosition(page.layer, layout[index] * width.toFloat(), 0f)
                    .setAlpha(page.layer, 1f).setLayer(page.layer, 0)
            }
            fading = false
        }
        shader?.hide(tx)
        activeShader?.reset()
        activeShader = null
        lastIncoming = -1
    }

    fun transition(effect: Transition, from: Int, to: Int, frame: TurnFrame, deadline: Long) {
        if (lastIncoming != to && lastIncoming >= 0) restore()
        lastIncoming = to
        val distance = width * layout[to]
        when (effect.route) {
            Route.STRIP -> move((frame.progress * distance).toInt())
            Route.ALPHA -> {
                fading = true
                tx.setLayer(pages[from].layer, 1)
                    .setPosition(pages[to].layer, 0f, 0f)
                    .setLayer(pages[to].layer, 2)
                    .setAlpha(pages[to].layer, frame.progress).apply()
            }
            Route.RENDER -> {
                val output = shader ?: ShaderFrames(host, clip, width, height, failure).also { shader = it }
                tx.apply()
                activeShader = effect as Transition.Shader
                output.render(effect, checkNotNull(pages[from].pixels),
                    checkNotNull(pages[to].pixels), frame, deadline)
            }
        }
    }

    fun reset() {
        restore()
        move(0)
    }

    private inner class Page(index: Int) {
        val layer = SurfaceControl.Builder().setParent(strip).setName("ContentPage$index").build()
        var pixels: HardwareBuffer? = null
        init {
            tx.setPosition(layer, index * width.toFloat(), 0f).setVisibility(layer, true)
        }
    }
    private val pages = List(count) { Page(it) }

    init {
        (if (parent == null) checkNotNull(host.rootSurfaceControl?.buildReparentTransaction(clip))
            else SurfaceControl.Transaction().reparent(clip, parent)).use {
            it.setLayer(clip, 1).setCrop(clip, Rect(0, 0, width, height)).apply()
        }
        tx.setVisibility(strip, true).apply()
        if (parent == null) align()
    }

    fun align() {
        host.getLocationInWindow(location)
        if (left != location[0] || top != location[1]) {
            left = location[0]
            top = location[1]
            tx.setPosition(clip, left.toFloat(), top.toFloat()).apply()
        }
    }

    fun show(visible: Boolean) {
        tx.setVisibility(clip, visible && work.ready).apply()
    }

    fun move(x: Int) {
        tx.setPosition(strip, -x.toFloat(), 0f).apply()
    }

    // Reposition and recycle slots atomically. Never publish a late frame for a previous key.
    private val epochs = IntArray(count)
    private val published = BooleanArray(count)
    private var obsoleteWrites = 0L

    fun sample(slot: Int): Residency {
        val count = pages.count { it.pixels != null }
        return Residency(count, count * width.toLong() * height * 4,
            slot in pages.indices && published[slot] && work.current(slot), obsoleteWrites)
    }

    fun available(slot: Int) = published[slot]

    fun arrange(offsets: IntArray, changed: BooleanArray, displacement: Float = 0f) {
        restore()
        layout = offsets
        pages.forEachIndexed { i, page ->
            if (changed[i]) {
                epochs[i]++
                published[i] = false
                work.invalidate(i)
                tx.setVisibility(page.layer, false)
            }
            val pitch = projection?.let { it.stride / it.scale } ?: width.toFloat()
            tx.setPosition(page.layer, offsets[i] * pitch, 0f)
        }
        val view = projection
        if (view == null) move(0) else project(view, displacement)
    }

    fun dirty(index: Int) {
        work.invalidate(index)
    }

    fun record(index: Int, view: View) {
        val page = pages[index]
        if (view.isLayoutRequested || !work.begin(index)) return
        var allocated: HardwareBuffer? = null
        var target: HardwareBufferRenderer? = null
        try {
            val epoch = epochs[index]
            val node = RenderNode("Page$index")
            node.setPosition(0, 0, width, height)
            val canvas: Canvas = node.beginRecording()
            try { view.draw(canvas) } finally { node.endRecording() }
            val buffer = HardwareBuffer.create(width, height, HardwareBuffer.RGBA_8888, 1,
                HardwareBuffer.USAGE_GPU_COLOR_OUTPUT or HardwareBuffer.USAGE_GPU_SAMPLED_IMAGE or
                    HardwareBuffer.USAGE_COMPOSER_OVERLAY)
            allocated = buffer
            val renderer = HardwareBufferRenderer(buffer)
            target = renderer
            renderer.setContentRoot(node)
            val main = host.context.mainExecutor
            renderer.obtainRenderRequest().draw(worker) { result ->
                val ok = runCatching { result.fence.use { !it.isValid || it.await(Duration.ofSeconds(1)) } }.getOrDefault(false)
                main.execute {
                    // The callback may run before the main thread returns from HWUI's
                    // native draw call. Only destroy the RenderProxy on that same thread.
                    renderer.close()
                    val again = work.finish(index)
                    if (closed && work.idle) worker.shutdown()
                    if (!closed && epoch != epochs[index]) obsoleteWrites++
                    if (closed || epoch != epochs[index] || !ok || result.status != 0) {
                        buffer.close()
                        if (!closed && again) host.invalidate()
                        if (!closed && (!ok || result.status != 0)) failure("Page draw failed or GPU fence timed out")
                    } else {
                        try {
                            val previous = page.pixels
                            published[index] = true
                            tx.setBuffer(page.layer, buffer).setVisibility(page.layer, true).apply()
                            page.pixels = buffer
                            previous?.close()
                            if (!initialized && work.ready && published.all { it }) {
                                initialized = true
                                ready()
                                show(host.isShown)
                            }
                            if (again) host.invalidate()
                        } catch (e: RuntimeException) {
                            if (page.pixels !== buffer) buffer.close()
                            failure("Page publication failed: $e")
                        }
                    }
                }
            }
        } catch (e: Throwable) {
            target?.close()
            allocated?.close()
            work.finish(index)
            throw e
        }
    }

    override fun close() {
        if (closed) return
        closed = true
        shader?.close()
        activeShader?.reset()
        activeShader = null
        tx.reparent(clip, null).apply()
        tx.close()
        pages.forEach { it.layer.release(); it.pixels?.close() }
        strip.release()
        clip.release()
        if (work.idle) worker.shutdown()
    }
}
