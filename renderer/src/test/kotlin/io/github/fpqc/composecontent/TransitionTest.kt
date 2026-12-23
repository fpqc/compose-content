package io.github.fpqc.composecontent

import org.junit.Assert.*
import org.junit.Test

class TransitionTest {
    @Test fun declaredKindSelectsRoute() {
        assertEquals(Route.STRIP, Transition.Slide.route)
        assertEquals(Route.ALPHA, Transition.Fade.route)
        assertEquals(Route.RENDER, Transition.Shader { _, _, _, _ -> }.route)
    }

    @Test fun capacityIncludesPresentedBuffersUntilReleased() {
        val queue = FrameQueue { fail(it) }
        val first = queue.begin(5)!!
        assertTrue(queue.publish(first, 5))
        repeat(2) { assertNotNull(queue.begin(10)) }
        assertNull(queue.begin(10))
        queue.release(first)
        assertEquals(first.slot, queue.begin(10)!!.slot)
        queue.release(first)
        assertEquals(3, queue.busy)
    }

    @Test fun reversalAndOutOfOrderCompletionCannotOverwriteNewerPixels() {
        val queue = FrameQueue { fail(it) }
        val old = queue.begin(10)!!
        val latest = queue.begin(10)!!
        assertTrue(queue.publish(latest, 5))
        assertFalse(queue.publish(old, 6))
        val pending = queue.begin(10)!!
        queue.cancel()
        assertFalse(queue.publish(pending, 7))
    }

    @Test fun threeConsecutiveMissesFallBackOnce() {
        var count = 0
        val queue = FrameQueue { count++ }
        for (time in listOf(6L, 7L, 4L, 8L, 9L, 10L)) {
            val ticket = queue.begin(5)!!
            assertEquals(time <= 5, queue.publish(ticket, time))
            queue.release(ticket)
        }
        assertNull(queue.begin(5))
        assertEquals(1, count)
    }

    @Test fun releaseUsesSignedVelocity() {
        assertEquals(0, settleDelta(.25f, 0f))
        assertEquals(1, settleDelta(.25f, 2f))
        assertEquals(-1, settleDelta(-.25f, -2f))
        assertEquals(0, settleDelta(.8f, -3f))
    }
}
