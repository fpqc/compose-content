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
    fun available(slot: Int) = published[slot]

    fun arrange(offsets: IntArray, changed: BooleanArray) {
        pages.forEachIndexed { i, page ->
            if (changed[i]) {
                epochs[i]++
                published[i] = false
                work.invalidate(i)
                tx.setVisibility(page.layer, false)
            }
            tx.setPosition(page.layer, offsets[i] * width.toFloat(), 0f)
        }
        tx.setPosition(strip, 0f, 0f).apply()
    }

    fun dirty(index: Int) {
        work.invalidate(index)
    }

    fun record(index: Int, view: View) {
        val page = pages[index]
        if (view.isLayoutRequested || !work.begin(index)) return
        val epoch = epochs[index]
        val node = RenderNode("Page$index")
        node.setPosition(0, 0, width, height)
        val canvas: Canvas = node.beginRecording()
        try { view.draw(canvas) } finally { node.endRecording() }
        val buffer = HardwareBuffer.create(width, height, HardwareBuffer.RGBA_8888, 1,
            HardwareBuffer.USAGE_GPU_COLOR_OUTPUT or HardwareBuffer.USAGE_GPU_SAMPLED_IMAGE or
                HardwareBuffer.USAGE_COMPOSER_OVERLAY)
        val renderer = HardwareBufferRenderer(buffer)
        renderer.setContentRoot(node)
        val main = host.context.mainExecutor
        renderer.obtainRenderRequest().draw(worker) { result ->
            val ok = result.fence.use { !it.isValid || it.await(Duration.ofSeconds(3)) }
            main.execute {
                // The callback may run before the main thread returns from HWUI's
                // native draw call. Only destroy the RenderProxy on that same thread.
                renderer.close()
                val again = work.finish(index)
                if (closed && work.idle) worker.shutdown()
                if (closed || epoch != epochs[index] || !ok || result.status != 0) {
                    buffer.close()
                    if (!closed && again) host.invalidate()
                    check(closed || (ok && result.status == 0)) { "Page rendering failed" }
                } else {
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
                }
            }
        }
    }

    override fun close() {
        if (closed) return
        closed = true
        tx.reparent(clip, null).apply()
        tx.close()
        pages.forEach { it.layer.release(); it.pixels?.close() }
        strip.release()
        clip.release()
        if (work.idle) worker.shutdown()
    }
}
