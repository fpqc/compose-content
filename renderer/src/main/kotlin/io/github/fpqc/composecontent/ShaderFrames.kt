package io.github.fpqc.composecontent

import android.graphics.Bitmap
import android.graphics.ColorSpace
import android.graphics.HardwareBufferRenderer
import android.graphics.RenderNode
import android.hardware.HardwareBuffer
import android.hardware.SyncFence
import android.view.SurfaceControl
import android.view.View
import java.time.Duration
import java.util.concurrent.Executors

/** Main-thread owner. Fence waits run off the UI and RenderThread. */
internal class ShaderFrames(
    private val host: View,
    parent: SurfaceControl,
    private val width: Int,
    private val height: Int,
    private val failure: (String) -> Unit,
) : AutoCloseable {
    private val layer = SurfaceControl.Builder().setParent(parent).setName("ComposeContentTransition").build()
    private val queue = FrameQueue(failure)
    private val buffers = arrayOfNulls<HardwareBuffer>(3)
    private val worker = Executors.newFixedThreadPool(3)
    private val main = host.context.mainExecutor
    private val space = ColorSpace.get(ColorSpace.Named.SRGB)
    private var closed = false

    fun hide(tx: SurfaceControl.Transaction) {
        queue.cancel()
        tx.setVisibility(layer, false).setBuffer(layer, null)
    }

    private fun done(ticket: FrameQueue.Ticket) {
        queue.release(ticket)
        if (closed && queue.busy == 0) worker.shutdown()
    }

    private fun waitFor(fence: SyncFence?): Boolean =
        fence == null || fence.use { !it.isValid || it.await(Duration.ofSeconds(1)) }

    private fun released(ticket: FrameQueue.Ticket, fence: SyncFence?) {
        worker.execute {
            val safe = runCatching { waitFor(fence) }.getOrDefault(false)
            main.execute {
                if (!safe && !closed) {
                    buffers[ticket.slot]?.close()
                    buffers[ticket.slot] = null
                    failure("Compositor release fence timed out")
                }
                done(ticket)
            }
        }
    }

    fun render(
        transition: Transition.Shader,
        outgoing: HardwareBuffer,
        incoming: HardwareBuffer,
        frame: TurnFrame,
        deadline: Long,
    ) {
        val ticket = queue.begin(deadline) ?: return
        var renderer: HardwareBufferRenderer? = null
        try {
            val buffer = buffers[ticket.slot] ?: HardwareBuffer.create(
                width, height, HardwareBuffer.RGBA_8888, 1,
                HardwareBuffer.USAGE_GPU_COLOR_OUTPUT or HardwareBuffer.USAGE_GPU_SAMPLED_IMAGE or
                    HardwareBuffer.USAGE_COMPOSER_OVERLAY
            ).also { buffers[ticket.slot] = it }
            val node = RenderNode("Transition").apply { setPosition(0, 0, width, height) }
            val canvas = node.beginRecording()
            try {
                canvas.drawColor(0, android.graphics.PorterDuff.Mode.CLEAR)
                transition.draw(canvas, checkNotNull(Bitmap.wrapHardwareBuffer(outgoing, space)),
                    checkNotNull(Bitmap.wrapHardwareBuffer(incoming, space)), frame)
            } finally {
                node.endRecording()
            }
            val target = HardwareBufferRenderer(buffer)
            renderer = target
            target.setContentRoot(node)
            target.obtainRenderRequest().draw(worker) { result ->
                val safe = runCatching { waitFor(result.fence) }.getOrDefault(false)
                main.execute {
                    target.close()
                    if (closed || !safe || result.status != 0) {
                        done(ticket)
                        if (!closed) failure("Shader draw failed or GPU fence timed out")
                    } else if (!queue.publish(ticket, System.nanoTime())) {
                        done(ticket)
                    } else {
                        try {
                            SurfaceControl.Transaction().use { tx ->
                                tx.setLayer(layer, 1).setVisibility(layer, true)
                                    .setBuffer(layer, buffer, null) { released(ticket, it) }.apply()
                            }
                        } catch (e: RuntimeException) {
                            failure("Shader transaction failed: $e")
                        }
                    }
                }
            }
        } catch (e: Throwable) {
            renderer?.close()
            done(ticket)
            throw e
        }
    }

    override fun close() {
        if (closed) return
        closed = true
        queue.cancel()
        SurfaceControl.Transaction().use { it.reparent(layer, null).setBuffer(layer, null).apply() }
        layer.release()
        buffers.forEach { it?.close() }
        if (queue.busy == 0) worker.shutdown()
    }
}
