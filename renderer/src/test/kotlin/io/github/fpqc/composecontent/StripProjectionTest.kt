package io.github.fpqc.composecontent

import org.junit.Assert.*
import org.junit.Test

class StripProjectionTest {
    @Test fun centerAndEdgesAgreeWithLayerPositions() {
        val p = StripProjection(1000, 2000, .7f, 20f)
        assertEquals(150f, p.left(0, 0f), .001f)
        assertEquals(0, p.hit(500f, 350f, 0f))
        assertNull(p.hit(500f, 299f, 0f))
        assertNull(p.hit(855f, 500f, 0f))
        assertEquals(-1, p.hit(30f, 500f, 0f))
        assertEquals(1, p.hit(990f, 500f, 0f))
    }

    @Test fun rebaseDoesNotMoveSurvivingPages() {
        val p = StripProjection(1008, 2244, .7f, 24f)
        for (delta in listOf(-1, 1)) {
            for (phase in 0..100) {
                val position = phase * delta / 100f
                assertEquals(p.left(delta, position), p.left(0, position - delta), .001f)
                assertEquals(delta, p.hit(p.left(delta, position) + 9f, 530f, position))
            }
        }
    }
}
