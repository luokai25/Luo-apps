package com.luo.apps

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class LuoPdfBitmapSizeTest {
    @Test
    fun appliesNormalScaleWithoutExceedingConfiguredEdge() {
        val size = calculateLuoPdfBitmapSize(850, 1100)
        assertEquals(1275, size.width)
        assertEquals(1650, size.height)
        assertTrue(maxOf(size.width, size.height) <= 1800)
        assertTrue(size.pixels <= 3_000_000L)
    }

    @Test
    fun capsExtremelyLargePagesByTotalPixelBudget() {
        val size = calculateLuoPdfBitmapSize(12000, 18000)
        assertTrue(maxOf(size.width, size.height) <= 1800)
        assertTrue(size.pixels <= 3_000_000L)
    }

    @Test
    fun capsLongAndNarrowPagesByLongestEdge() {
        val size = calculateLuoPdfBitmapSize(10000, 500)
        assertEquals(1800, size.width)
        assertEquals(90, size.height)
        assertTrue(size.pixels <= 3_000_000L)
    }

    @Test
    fun rejectsInvalidDimensionsAndLimits() {
        assertThrows(IllegalArgumentException::class.java) { calculateLuoPdfBitmapSize(0, 100) }
        assertThrows(IllegalArgumentException::class.java) { calculateLuoPdfBitmapSize(100, -1) }
        assertThrows(IllegalArgumentException::class.java) { calculateLuoPdfBitmapSize(100, 100, maxPixels = 0) }
    }
}
