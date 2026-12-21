package com.luo.apps

internal data class AppLockRateState(
    val failedAttempts: Int = 0,
    val lockedUntilMillis: Long = 0L
)

internal object AppLockRateLimitPolicy {
    const val MAX_FAILURES_BEFORE_LOCK = 5
    const val BASE_LOCKOUT_MILLIS = 30_000L
    const val MAX_LOCKOUT_MILLIS = 15 * 60_000L

    fun remainingMillis(state: AppLockRateState, nowMillis: Long): Long {
        val deadline = state.lockedUntilMillis
        if (deadline <= nowMillis) return 0L
        // Saturate subtraction for corrupt/extreme persisted values.
        if (nowMillis < 0L && deadline > Long.MAX_VALUE + nowMillis) return Long.MAX_VALUE
        return deadline - nowMillis
    }

    fun remainingSeconds(remainingMillis: Long): Int {
        if (remainingMillis <= 0L) return 0
        val seconds = remainingMillis / 1_000L + if (remainingMillis % 1_000L == 0L) 0L else 1L
        return seconds.coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
    }

    fun recordFailure(state: AppLockRateState, nowMillis: Long): AppLockRateState {
        // Normalize untrusted persisted counters before incrementing to avoid Int overflow.
        val attempts = state.failedAttempts.coerceIn(0, 29) + 1
        if (attempts < MAX_FAILURES_BEFORE_LOCK) {
            return AppLockRateState(attempts, 0L)
        }
        val exponent = (attempts - MAX_FAILURES_BEFORE_LOCK).coerceAtMost(5)
        val duration = (BASE_LOCKOUT_MILLIS * (1L shl exponent)).coerceAtMost(MAX_LOCKOUT_MILLIS)
        val safeNow = nowMillis.coerceAtLeast(0L)
        val deadline = if (safeNow > Long.MAX_VALUE - duration) Long.MAX_VALUE else safeNow + duration
        return AppLockRateState(attempts, deadline)
    }
}
