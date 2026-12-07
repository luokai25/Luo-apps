package com.luo.apps

/**
 * Immutable, per-tab navigation history.
 *
 * This model deliberately has no network or WebView dependency. A browser host may
 * consume its current entry only after the navigation and origin-security layers
 * are ready.
 */
internal data class NavigationEntry(
    val url: String,
    val title: String = url
)

internal data class NavigationHistory(
    val entries: List<NavigationEntry> = emptyList(),
    val currentIndex: Int = -1,
    val maxEntries: Int = DEFAULT_MAX_ENTRIES
) {
    init {
        require(maxEntries > 0) { "maxEntries must be positive." }
        require(entries.size <= maxEntries) { "History exceeds its configured limit." }
        require(
            (entries.isEmpty() && currentIndex == -1) ||
                (entries.isNotEmpty() && currentIndex in entries.indices)
        ) { "Current index must point to an entry, or be -1 for empty history." }
    }

    val current: NavigationEntry?
        get() = entries.getOrNull(currentIndex)

    val canGoBack: Boolean
        get() = currentIndex > 0

    val canGoForward: Boolean
        get() = currentIndex >= 0 && currentIndex < entries.lastIndex

    /** Adds a committed navigation, dropping any forward branch. */
    fun navigate(entry: NavigationEntry): NavigationHistory {
        val currentEntry = current
        if (currentEntry?.url == entry.url) {
            if (currentEntry.title == entry.title) return this
            val updated = entries.toMutableList().also { it[currentIndex] = entry }
            return copy(entries = updated)
        }

        val retained = if (currentIndex < 0) {
            emptyList()
        } else {
            entries.take(currentIndex + 1)
        }
        val appended = retained + entry
        val bounded = if (appended.size > maxEntries) appended.takeLast(maxEntries) else appended
        return copy(entries = bounded, currentIndex = bounded.lastIndex)
    }

    fun back(): NavigationHistory =
        if (canGoBack) copy(currentIndex = currentIndex - 1) else this

    fun forward(): NavigationHistory =
        if (canGoForward) copy(currentIndex = currentIndex + 1) else this

    companion object {
        const val DEFAULT_MAX_ENTRIES = 100
    }
}
