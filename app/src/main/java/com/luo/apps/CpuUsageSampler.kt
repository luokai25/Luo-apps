package com.luo.apps

/** Snapshot of aggregate Linux CPU ticks from /proc/stat. Guest ticks are excluded because Linux includes them in user/nice. */
internal data class CpuTicks(val total: Long, val idle: Long)

internal object CpuUsageSampler {
    fun parse(line: String): CpuTicks? {
        val fields = line.trim().split(Regex("\\s+"))
        if (fields.firstOrNull() != "cpu" || fields.size < 5) return null
        val counters = fields.drop(1).take(8).map { it.toLongOrNull() ?: return null }
        if (counters.any { it < 0L }) return null
        val total = counters.fold(0L) { sum, value -> if (Long.MAX_VALUE - sum < value) return null else sum + value }
        val idle = counters[3] + counters[4]
        if (idle < 0L || idle > total) return null
        return CpuTicks(total, idle)
    }

    fun usagePercent(previous: CpuTicks, current: CpuTicks): Float? {
        val totalDelta = current.total - previous.total
        val idleDelta = current.idle - previous.idle
        if (totalDelta <= 0L || idleDelta < 0L || idleDelta > totalDelta) return null
        return ((totalDelta - idleDelta).toDouble() * 100.0 / totalDelta.toDouble()).toFloat().coerceIn(0f, 100f)
    }
}
