package com.luo.apps

import org.junit.Assert.assertEquals
import org.junit.Test

class RecorderClockTest {
    @Test fun elapsedTimeExcludesCompletedPauses() {
        assertEquals(8_000L, recorderElapsedMillis(1_000L, 11_000L, 2_000L))
    }

    @Test fun elapsedTimeExcludesCurrentPauseWhilePaused() {
        assertEquals(5_000L, recorderElapsedMillis(1_000L, 9_000L, 1_000L, 4_000L))
    }

    @Test fun elapsedTimeNeverBecomesNegative() {
        assertEquals(0L, recorderElapsedMillis(5_000L, 6_000L, 10_000L))
    }

    @Test fun invalidOrReversedClockValuesAreSafe() {
        assertEquals(0L, recorderElapsedMillis(0L, 1_000L, 0L))
        assertEquals(0L, recorderElapsedMillis(2_000L, 1_000L, 0L))
    }
}
