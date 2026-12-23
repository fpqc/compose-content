package io.github.fpqc.composecontent

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PageWorkTest {
    @Test fun preparedRequiresCleanCompletedPixels() {
        val work = PageWork(1)
        assertFalse(work.current(0))
        work.begin(0)
        assertFalse(work.current(0))
        work.finish(0)
        assertTrue(work.current(0))
        work.invalidate(0)
        assertFalse(work.current(0))
        work.begin(0)
        work.invalidate(0)
        work.finish(0)
        assertFalse(work.current(0))
    }

    @Test fun publicationWaitsForEveryPageEvenWithRepeatedWrites() {
        val work = PageWork(2)
        assertTrue(work.begin(1))
        assertFalse(work.finish(1))
        work.invalidate(1)
        assertTrue(work.begin(1))
        work.finish(1)
        assertFalse(work.ready)
        assertTrue(work.begin(0))
        work.finish(0)
        assertTrue(work.ready)
    }

    @Test fun changesDuringRenderCollapseIntoOnePendingWrite() {
        val work = PageWork(1)
        assertTrue(work.begin(0))
        repeat(8) { work.invalidate(0) }
        assertFalse(work.begin(0))
        assertTrue(work.finish(0))
        assertTrue(work.begin(0))
        assertFalse(work.finish(0))
        assertFalse(work.begin(0))
    }

    @Test fun cleanPagesDoNoWorkDuringMotion() {
        val work = PageWork(4)
        repeat(4) { assertTrue(work.begin(it)); work.finish(it) }
        repeat(48) { repeat(4) { assertFalse(work.begin(it)) } }
        work.invalidate(2)
        repeat(4) { if (it == 2) assertTrue(work.begin(it)) else assertFalse(work.begin(it)) }
    }

    @Test fun workerCanStopOnlyAfterLastCompletion() {
        val work = PageWork(3)
        repeat(3) { assertTrue(work.begin(it)) }
        work.finish(2)
        work.finish(0)
        assertFalse(work.idle)
        work.finish(1)
        assertTrue(work.idle)
    }

    @Test(expected = IllegalStateException::class)
    fun duplicateCompletionIsRejected() {
        val work = PageWork(1)
        work.begin(0)
        work.finish(0)
        work.finish(0)
    }
}
