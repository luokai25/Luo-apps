package com.luo.apps

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AppLockRateLimitPolicyTest {
    @Test fun firstFourFailuresDoNotLockTheUserOut() {
        var state = AppLockRateState()
        repeat(4) { state = AppLockRateLimitPolicy.recordFailure(state, 10_000L) }
        assertEquals(4, state.failedAttempts)
        assertEquals(0L, state.lockedUntilMillis)
    }

    @Test fun fifthFailureStartsThirtySecondLockout() {
        var state = AppLockRateState()
        repeat(5) { state = AppLockRateLimitPolicy.recordFailure(state, 10_000L) }
        assertEquals(5, state.failedAttempts)
        assertEquals(40_000L, state.lockedUntilMillis)
        assertEquals(30_000L, AppLockRateLimitPolicy.remainingMillis(state, 10_000L))
        assertEquals(0L, AppLockRateLimitPolicy.remainingMillis(state, 40_000L))
    }

    @Test fun repeatedFailuresEscalateTheLockout() {
        var state = AppLockRateState()
        repeat(5) { state = AppLockRateLimitPolicy.recordFailure(state, 1_000L) }
        state = AppLockRateLimitPolicy.recordFailure(state, state.lockedUntilMillis)
        assertEquals(60_000L, state.lockedUntilMillis - 31_000L)
    }

    @Test fun lockoutIsCappedAtFifteenMinutes() {
        val state = AppLockRateLimitPolicy.recordFailure(AppLockRateState(30, 1_000L), 1_000L)
        assertTrue(state.lockedUntilMillis - 1_000L <= AppLockRateLimitPolicy.MAX_LOCKOUT_MILLIS)
    }
    @Test fun clampsCorruptedAttemptCountsBeforeIncrementing() {
        val state = AppLockRateLimitPolicy.recordFailure(AppLockRateState(Int.MAX_VALUE, 0L), 1_000L)
        assertEquals(30, state.failedAttempts)
        assertEquals(1_000L + AppLockRateLimitPolicy.MAX_LOCKOUT_MILLIS, state.lockedUntilMillis)
    }

    @Test fun saturatesLockoutDeadlineInsteadOfOverflowing() {
        val state = AppLockRateLimitPolicy.recordFailure(
            AppLockRateState(4, 0L), Long.MAX_VALUE - 5L
        )
        assertEquals(Long.MAX_VALUE, state.lockedUntilMillis)
    }

    @Test fun remainingTimeSaturatesForExtremeCorruptState() {
        assertEquals(
            Long.MAX_VALUE,
            AppLockRateLimitPolicy.remainingMillis(AppLockRateState(5, Long.MAX_VALUE), Long.MIN_VALUE)
        )
    }
    @Test fun remainingSecondsRoundsUpWithoutLongOverflow() {
        assertEquals(0, AppLockRateLimitPolicy.remainingSeconds(0L))
        assertEquals(1, AppLockRateLimitPolicy.remainingSeconds(1L))
        assertEquals(1, AppLockRateLimitPolicy.remainingSeconds(1_000L))
        assertEquals(2, AppLockRateLimitPolicy.remainingSeconds(1_001L))
        assertEquals(Int.MAX_VALUE, AppLockRateLimitPolicy.remainingSeconds(Long.MAX_VALUE))
    }
}
