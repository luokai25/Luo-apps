package com.luo.apps

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.assertThrows
import org.junit.Test

class LuoScanMemoryPolicyTest {
    @Test fun keepsNormalA4PageWithinEdgeAndPixelBudgets() {
        val size = calculateLuoScanOutputSize(2480, 3508)
        assertTrue(maxOf(size.width, size.height) <= 2200)
        assertTrue(size.pixels <= 4_000_000L)
        assertTrue(size.width < size.height)
    }

    @Test fun reducesHugePhotoToFourMillionPixelsOrLess() {
        val size = calculateLuoScanOutputSize(8000, 6000)
        assertTrue(size.pixels <= 4_000_000L)
        assertTrue(maxOf(size.width, size.height) <= 2200)
    }

    @Test fun preservesSmallPageDimensions() {
        val size = calculateLuoScanOutputSize(800, 1000)
        assertEquals(800, size.width)
        assertEquals(1000, size.height)
    }

    @Test fun rejectsInvalidDimensions() {
        assertThrows(IllegalArgumentException::class.java) {
            calculateLuoScanOutputSize(0, 100)
        }
        assertThrows(IllegalArgumentException::class.java) {
            calculateLuoScanOutputSize(100, -1)
        }
    }
}
