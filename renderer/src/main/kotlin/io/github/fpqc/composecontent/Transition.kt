package io.github.fpqc.composecontent

import android.graphics.Bitmap
import android.graphics.Canvas
import kotlin.math.roundToInt

/** Retained layer effects or experimental compositor transitions. Bitmaps and canvas are borrowed only during draw. */
sealed interface Transition {
    data object Slide : Transition
    /** Overlap the turning pair with the lower page on top. Supply effects on Compose layers. */
    data object Stack : Transition
    data object Fade : Transition
    fun interface Shader : Transition {
        fun draw(canvas: Canvas, outgoing: Bitmap, incoming: Bitmap, frame: TurnFrame)
        /** End the current pair, including reversal, cancellation, resize and host disposal. */
        fun reset() {}
    }
}

data class TurnFrame(
    val progress: Float,
    val backward: Boolean,
    val reversedLayout: Boolean,
    val dragging: Boolean,
) {
    init { require(progress in 0f..1f) }
}

internal enum class Route { STRIP, ALPHA, RENDER }
internal val Transition.route: Route get() = when (this) {
    Transition.Stack -> error("Stack requires retained Compose layers")
    Transition.Slide -> Route.STRIP
    Transition.Fade -> Route.ALPHA
    is Transition.Shader -> Route.RENDER
}

internal fun settleDelta(progress: Float, pagesPerSecond: Float) =
    (progress + pagesPerSecond * .18f).coerceIn(-1f, 1f).roundToInt()

/** Only main-thread code owns tickets. A slot stays leased until its consumer release fence. */
internal class FrameQueue(private val fallback: (String) -> Unit) {
    class Ticket(val slot: Int, val epoch: Long, val order: Long, val deadline: Long)
    private val leases = arrayOfNulls<Ticket>(3)
    private var epoch = 0L
    private var order = 0L
    private var shown = 0L
    private var missed = 0
    private var failed = false
    val busy get() = leases.count { it != null }

    fun begin(deadline: Long): Ticket? {
        if (failed) return null
        val i = leases.indexOfFirst { it == null }
        if (i < 0) {
            miss()
            return null
        }
        return Ticket(i, epoch, ++order, deadline).also { leases[i] = it }
    }

    fun publish(ticket: Ticket, now: Long): Boolean {
        if (failed || leases[ticket.slot] !== ticket || ticket.epoch != epoch || ticket.order <= shown) return false
        if (now > ticket.deadline) {
            miss()
            return false
        }
        shown = ticket.order
        missed = 0
        return true
    }

    fun release(ticket: Ticket) {
        if (leases[ticket.slot] === ticket) leases[ticket.slot] = null
    }

    fun cancel() {
        epoch++
        missed = 0
    }

    private fun miss() {
        if (++missed == 3) {
            failed = true
            fallback("Three consecutive shader deadlines missed or buffers unavailable")
        }
    }
}
