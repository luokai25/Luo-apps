package com.luo.apps

internal data class AppLockRateState(
    val failedAttempts: Int = 0,
    val lockedUntilMillis: Long = 0L
)

internal object AppLockRateLimitPolicy {
    const val MAX_FAILURES_BEFORE_LOCK = 5
    const val BASE_LOCKOUT_MILLIS = 30_000L
    const val MAX_LOCKOUT_MILLIS = 15 * 60_000L

    fun remainingMillis(state: AppLockRateState, nowMillis: Long): Long =
        (state.lockedUntilMillis - nowMillis).coerceAtLeast(0L)

    fun recordFailure(state: AppLockRateState, nowMillis: Long): AppLockRateState {
        val attempts = (state.failedAttempts + 1).coerceAtMost(30)
        if (attempts < MAX_FAILURES_BEFORE_LOCK) {
            return AppLockRateState(attempts, 0L)
        }
        val exponent = (attempts - MAX_FAILURES_BEFORE_LOCK).coerceAtMost(5)
        val duration = (BASE_LOCKOUT_MILLIS * (1L shl exponent)).coerceAtMost(MAX_LOCKOUT_MILLIS)
        return AppLockRateState(attempts, nowMillis + duration)
    }
}
