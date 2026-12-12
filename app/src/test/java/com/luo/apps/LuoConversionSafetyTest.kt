package com.luo.apps

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LuoConversionSafetyTest {
    @Test
    fun decodePlanUsesPowerOfTwoSamplingToStayWithinPixelAndEdgeBudgets() {
        val plan = calculateLuoConversionBitmapDecodePlan(8000, 6000)

        assertEquals(4, plan?.sampleSize)
        assertEquals(2000, plan?.width)
        assertEquals(1500, plan?.height)
        assertTrue(plan!!.pixels <= 8_000_000L)
        assertTrue(maxOf(plan.width, plan.height) <= 2600)
    }

    @Test
    fun decodePlanRejectsDimensionsThatCannotFitMaximumSampleSize() {
        assertNull(calculateLuoConversionBitmapDecodePlan(200_000, 200_000))
    }

    @Test
    fun decodePlanRejectsInvalidDimensionsAndBudgets() {
        assertNull(calculateLuoConversionBitmapDecodePlan(0, 100))
        assertNull(calculateLuoConversionBitmapDecodePlan(100, -1))
        assertNull(calculateLuoConversionBitmapDecodePlan(100, 100, maxPixels = 0))
        assertNull(calculateLuoConversionBitmapDecodePlan(100, 100, maxEdge = 0))
    }

    @Test
    fun decodePlanNeverExceedsConfiguredMaximumSampleSize() {
        assertNull(
            calculateLuoConversionBitmapDecodePlan(
                8000,
                6000,
                maxSampleSize = 3
            )
        )
    }

    @Test
    fun decodePlanKeepsSmallImagesAtFullResolution() {
        val plan = calculateLuoConversionBitmapDecodePlan(1200, 800)

        assertEquals(1, plan?.sampleSize)
        assertEquals(1200, plan?.width)
        assertEquals(800, plan?.height)
    }
}
