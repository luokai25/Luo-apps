package com.luo.apps

/**
 * Produces a stable playback order from user-requested URIs.
 * Missing library entries and duplicates are discarded; the active track is
 * retained even when the user clears or edits the upcoming portion of a queue.
 */
internal fun normalizeMusicQueue(
    requestedUris: List<String>,
    availableUris: Set<String>,
    currentUri: String?
): List<String> {
    val ordered = requestedUris.asSequence()
        .filter { it in availableUris }
        .distinct()
        .toMutableList()
    if (currentUri != null && currentUri in availableUris && currentUri !in ordered) {
        ordered.add(0, currentUri)
    }
    return ordered
}

internal fun musicQueueSelectedIndex(queue: List<String>, currentUri: String?): Int =
    queue.indexOfFirst { it == currentUri }.coerceAtLeast(0)
