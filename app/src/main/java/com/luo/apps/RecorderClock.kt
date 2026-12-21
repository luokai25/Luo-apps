package com.luo.apps

/** Computes elapsed recording time without counting an active pause interval. */
internal fun recorderElapsedMillis(
    startedAtElapsedMs: Long,
    nowElapsedMs: Long,
    totalPausedMs: Long,
    pauseStartedAtElapsedMs: Long? = null
): Long {
    if (startedAtElapsedMs <= 0L || nowElapsedMs < startedAtElapsedMs) return 0L
    val elapsed = nowElapsedMs - startedAtElapsedMs
    val currentPause = pauseStartedAtElapsedMs?.let {
        val boundedPauseStart = it.coerceAtLeast(startedAtElapsedMs)
        (nowElapsedMs - boundedPauseStart).coerceAtLeast(0L)
    } ?: 0L
    val completedPause = totalPausedMs.coerceAtLeast(0L)
    // Saturate the excluded duration before subtraction to avoid Long underflow
    // when corrupt or stale pause state contains extreme values.
    val excluded = if (Long.MAX_VALUE - completedPause < currentPause) {
        Long.MAX_VALUE
    } else {
        completedPause + currentPause
    }
    return (elapsed - excluded).coerceAtLeast(0L)
}
