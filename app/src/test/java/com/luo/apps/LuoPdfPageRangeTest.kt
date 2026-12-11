package com.luo.apps

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class LuoPdfPageRangeTest {
    @Test fun parsesSinglePagesAndRangesInUserOrder() {
        assertEquals(listOf(0, 1, 2, 4, 7, 8, 9), parseLuoPdfPageRange("1-3, 5, 8-10", 10))
    }

    @Test fun removesDuplicatesWithoutReordering() {
        assertEquals(listOf(2, 3, 4, 0), parseLuoPdfPageRange("3-5, 4, 1", 5))
    }

    @Test fun rejectsOutOfBoundsAndDescendingRanges() {
        assertThrows(IllegalArgumentException::class.java) { parseLuoPdfPageRange("1-6", 5) }
        assertThrows(IllegalArgumentException::class.java) { parseLuoPdfPageRange("4-2", 5) }
    }

    @Test fun rejectsMalformedRanges() {
        assertThrows(IllegalArgumentException::class.java) { parseLuoPdfPageRange("1,,3", 5) }
        assertThrows(IllegalArgumentException::class.java) { parseLuoPdfPageRange("one", 5) }
    }
}

    @Test fun pageOrderPreservesRequestedOrderAndDuplicates() {
        assertEquals(listOf(2, 0, 0, 3), parseLuoPdfPageOrder("3, 1, 1, 4", 4))
    }

    @Test fun pageOrderRejectsInvalidAndOutOfBoundsNumbers() {
        assertThrows(IllegalArgumentException::class.java) { parseLuoPdfPageOrder("1, x", 4) }
        assertThrows(IllegalArgumentException::class.java) { parseLuoPdfPageOrder("1, 5", 4) }
        assertThrows(IllegalArgumentException::class.java) { parseLuoPdfPageOrder("1,,2", 4) }
    }
