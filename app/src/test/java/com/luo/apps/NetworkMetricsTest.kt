package com.luo.apps

import org.junit.Assert.assertEquals
import org.junit.Test

class NetworkMetricsTest {
    @Test
    fun reportsUnavailableWhenPlatformCounterIsMissing() {
        assertEquals(-1L, calculateTrafficRate(-1L, 100L, 1000L))
    }

    @Test
    fun reportsUnavailableForFirstSampleOrInvalidElapsedTime() {
        assertEquals(-1L, calculateTrafficRate(100L, -1L, 1000L))
        assertEquals(-1L, calculateTrafficRate(100L, 50L, 0L))
    }

    @Test
    fun convertsByteDeltaToBytesPerSecond() {
        assertEquals(500L, calculateTrafficRate(1500L, 1000L, 1000L))
        assertEquals(2000L, calculateTrafficRate(3000L, 1000L, 1000L))
    }

    @Test
    fun treatsCounterResetAsNewSamplingWindow() {
        assertEquals(0L, calculateTrafficRate(10L, 900L, 2000L))
    }

    @Test
    fun safelyClampsVeryLargeRates() {
        assertEquals(Long.MAX_VALUE, calculateTrafficRate(Long.MAX_VALUE, 0L, 1L))
    }
}
