package com.luo.apps

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LuoVideoFrameSafetyTest {
    @Test
    fun scaledDecodeFitsLargeLandscapeVideoWithinBothBudgets() {
        val plan = calculateLuoVideoFrameDecodePlan(
            sourceWidth = 3840,
            sourceHeight = 2160,
            supportsScaledDecode = true
        )

        assertEquals(1920, plan?.width)
        assertEquals(1080, plan?.height)
        assertTrue(plan!!.requiresScaledDecode)
        assertTrue(plan.outputPixels <= 3_686_400L)
        assertTrue(maxOf(plan.width, plan.height) <= 1920)
    }

    @Test
    fun scaledDecodePreservesAspectRatioWithinRoundingTolerance() {
        val plan = calculateLuoVideoFrameDecodePlan(4096, 2160, supportsScaledDecode = true)!!

        val sourceRatio = 4096.0 / 2160.0
        val outputRatio = plan.width.toDouble() / plan.height.toDouble()
        assertTrue(kotlin.math.abs(sourceRatio - outputRatio) < 0.002)
    }

    @Test
    fun api26StyleUnscaledDecodeRejectsOversizedSourceBeforeAllocation() {
        assertNull(
            calculateLuoVideoFrameDecodePlan(
                sourceWidth = 3840,
                sourceHeight = 2160,
                supportsScaledDecode = false
            )
        )
    }

    @Test
    fun unscaledDecodeAllowsSmallSourceWithoutExtraResampling() {
        val plan = calculateLuoVideoFrameDecodePlan(1280, 720, supportsScaledDecode = false)!!

        assertEquals(1280, plan.width)
        assertEquals(720, plan.height)
        assertFalse(plan.requiresScaledDecode)
        assertEquals(plan.sourcePixels, plan.outputPixels)
    }

    @Test
    fun scaledDecodeRejectsInvalidDimensionsAndBudgets() {
        assertNull(calculateLuoVideoFrameDecodePlan(0, 1080, true))
        assertNull(calculateLuoVideoFrameDecodePlan(1920, -1, true))
        assertNull(calculateLuoVideoFrameDecodePlan(1920, 1080, true, maxEdge = 0))
        assertNull(calculateLuoVideoFrameDecodePlan(1920, 1080, true, maxPixels = 0L))
    }

    @Test
    fun timestampUsesEarlyFrameForLongClipsAndMidpointForShortClips() {
        assertEquals(1_000_000L, chooseLuoVideoFrameTimeUs(90_000L))
        assertEquals(250_000L, chooseLuoVideoFrameTimeUs(500L))
        assertEquals(1_000_000L, chooseLuoVideoFrameTimeUs(null))
        assertEquals(1_000_000L, chooseLuoVideoFrameTimeUs(0L))
    }

    @Test
    fun timestampBoundsUntrustedDurationMetadata() {
        assertEquals(1_000_000L, chooseLuoVideoFrameTimeUs(Long.MAX_VALUE))
    }
}
