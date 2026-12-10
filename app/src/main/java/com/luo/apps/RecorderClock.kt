package com.luo.apps

/** Computes elapsed recording time without counting an active pause interval. */
internal fun recorderElapsedMillis(
    startedAtElapsedMs: Long,
    nowElapsedMs: Long,
    totalPausedMs: Long,
    pauseStartedAtElapsedMs: Long? = null
): Long {
    if (startedAtElapsedMs <= 0L || nowElapsedMs < startedAtElapsedMs) return 0L
    val currentPause = pauseStartedAtElapsedMs?.let { (nowElapsedMs - it).coerceAtLeast(0L) } ?: 0L
    return (nowElapsedMs - startedAtElapsedMs - totalPausedMs.coerceAtLeast(0L) - currentPause).coerceAtLeast(0L)
}
