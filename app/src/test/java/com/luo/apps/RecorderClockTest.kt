package com.luo.apps

import org.junit.Assert.assertEquals
import org.junit.Test

class RecorderClockTest {
    @Test fun elapsedTimeExcludesCompletedPauses() {
        assertEquals(8_000L, recorderElapsedMillis(1_000L, 11_000L, 2_000L))
    }

    @Test fun elapsedTimeExcludesCurrentPauseWhilePaused() {
        assertEquals(2_000L, recorderElapsedMillis(1_000L, 9_000L, 1_000L, 4_000L))
    }

    @Test fun elapsedTimeNeverBecomesNegative() {
        assertEquals(0L, recorderElapsedMillis(5_000L, 6_000L, 10_000L))
    }

    @Test fun invalidOrReversedClockValuesAreSafe() {
        assertEquals(0L, recorderElapsedMillis(0L, 1_000L, 0L))
        assertEquals(0L, recorderElapsedMillis(2_000L, 1_000L, 0L))
    }

    @Test fun extremePauseStateCannotOverflowElapsedCalculation() {
        assertEquals(0L, recorderElapsedMillis(1L, 2L, Long.MAX_VALUE, 1L))
        assertEquals(0L, recorderElapsedMillis(1L, 2L, Long.MAX_VALUE, Long.MIN_VALUE))
    }

    @Test fun activePauseCannotBeginBeforeRecordingStart() {
        assertEquals(0L, recorderElapsedMillis(5_000L, 9_000L, 0L, 1_000L))
        // The one-second completed pause and two-second active pause are both excluded.
        assertEquals(1_000L, recorderElapsedMillis(5_000L, 9_000L, 1_000L, 7_000L))
    }
}
