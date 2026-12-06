package com.luo.apps

/**
 * Converts cumulative Android traffic counters into bytes per second.
 * A negative result means the platform has no reliable counter yet.
 * Counter resets (for example after reboot) start a fresh sampling window.
 */
internal fun calculateTrafficRate(currentBytes: Long, previousBytes: Long, elapsedMillis: Long): Long {
    if (currentBytes < 0L || previousBytes < 0L || elapsedMillis <= 0L) return -1L
    if (currentBytes < previousBytes) return 0L
    val bytesPerSecond = (currentBytes - previousBytes).toDouble() * 1000.0 / elapsedMillis.toDouble()
    return bytesPerSecond.coerceIn(0.0, Long.MAX_VALUE.toDouble()).toLong()
}
