package io.github.fpqc.composecontent

import org.junit.Assert.*
import org.junit.Test

class ResidentPagesTest {
    @Test fun stableSlotsAcrossTurnsAndJumps() {
        for (count in listOf(1, 2, 3, 10000)) {
            for (page in 0 until count) {
                val slots = residentPages(page, count)
                assertEquals(3, slots.size)
                assertEquals(page, slots[page % 3])
                assertEquals((page-1..page+1).filter { it in 0 until count },
                    slots.filter { it >= 0 }.sorted())
                if (page > 0) assertEquals(page-1, slots[(page-1)%3])
            }
        }
    }
}
