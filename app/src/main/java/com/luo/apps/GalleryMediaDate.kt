package com.luo.apps

/** MediaStore DATE_TAKEN is milliseconds; DATE_ADDED and DATE_MODIFIED are seconds. */
internal fun galleryPreferredTimestampSeconds(dateTakenMillis: Long?, dateAddedSeconds: Long, dateModifiedSeconds: Long): Long {
    val takenSeconds = dateTakenMillis?.takeIf { it > 0L }?.div(1_000L) ?: 0L
    if (takenSeconds > 0L) return takenSeconds
    return maxOf(dateAddedSeconds, dateModifiedSeconds).coerceAtLeast(0L)
}
