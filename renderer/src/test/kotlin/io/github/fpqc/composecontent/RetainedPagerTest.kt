package io.github.fpqc.composecontent

import org.junit.Assert.*
import org.junit.Test

class RetainedPagerTest {
    @Test fun existingCallersAndExplicitSelection() {
        assertEquals(Backend.Retained, ResidentMotion().backend)
        assertEquals(Backend.Retained, ResidentMotion(Transition.Fade) {}.backend)
        assertEquals(Backend.Retained, ResidentMotion(Transition.Stack).backend)
        val shader = Transition.Shader { _, _, _, _ -> }
        assertEquals(Backend.ExperimentalCompositor, ResidentMotion(shader).backend)
        assertEquals(Backend.ExperimentalCompositor, ResidentMotion(Backend.ExperimentalCompositor).backend)
        assertThrows(IllegalArgumentException::class.java) { ResidentMotion(Backend.Retained, shader) }
        assertThrows(IllegalArgumentException::class.java) {
            ResidentMotion(Backend.ExperimentalCompositor, Transition.Stack)
        }
    }

    @Test fun stackKeepsLowerPageOnTopInBothDirections() {
        for (step in 1..9) {
            val progress = step / 10f
            val forward = StackFrame(50000, progress, false)
            val reverse = StackFrame(50001, progress - 1, true)
            for (index in 50000..50001) {
                assertEquals(forward.offset(index), reverse.offset(index), .00001f)
            }
            assertEquals(-progress, forward.offset(50000), .00001f)
            assertEquals(1f - progress, forward.offset(50001), .00001f)
        }
    }

    @Test fun stackAndFadeShowOnlyThePairAndOnePageAtEndpoints() {
        val slots = -1..1
        for (sign in listOf(-1, 1)) {
            assertEquals(setOf(0), slots.filter { visiblePair(it, 0f) }.toSet())
            assertEquals(setOf(0, sign), slots.filter { visiblePair(it, sign * .5f) }.toSet())
            assertEquals(setOf(sign), slots.filter { visiblePair(it, sign.toFloat()) }.toSet())
        }
    }

    @Test fun overviewPreparesAheadAndReversesWithinTheBook() {
        assertEquals(6, overviewCandidate(3, 4, 10))
        assertEquals(1, overviewCandidate(4, 3, 10))
        for ((previous, center) in listOf(4 to 4, 2 to 6, 6 to 2, 7 to 8, 2 to 1, -1 to 0)) {
            assertNull(overviewCandidate(previous, center, 10))
        }
        assertNull(overviewCandidate(2, 3, 3))
    }

    @Test fun crossingAdoptsTheSpareAndIgnoresObsoletePredictions() {
        assertEquals(3..5, residentRange(4, 10, null))
        assertEquals(3..6, residentRange(4, 10, 6))
        assertEquals(4..6, residentRange(5, 10, 6))
        assertEquals(2..4, residentRange(3, 10, 6))
        assertEquals(1..4, residentRange(3, 10, 1))
        assertEquals(0..0, residentRange(0, 1, 2))
        assertEquals(8..9, residentRange(9, 10, -1))
    }
}
