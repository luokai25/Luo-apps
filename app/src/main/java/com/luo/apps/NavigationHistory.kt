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
) {
    init {
        require(url.length in 1..MAX_URL_LENGTH) { "Navigation URL length is outside the allowed range." }
        require(title.length <= MAX_TITLE_LENGTH) { "Navigation title is too long." }
        val parsed = parseBrowserAddress(url)
        require(parsed is BrowserAddressResult.Open && parsed.url == url) {
            "Navigation history accepts only validated, canonical HTTP(S) URLs."
        }
    }

    companion object {
        const val MAX_URL_LENGTH = 8_192
        const val MAX_TITLE_LENGTH = 512
    }
}

internal class NavigationHistory(
    entries: List<NavigationEntry> = emptyList(),
    val currentIndex: Int = -1,
    val maxEntries: Int = DEFAULT_MAX_ENTRIES
) {
    val entries: List<NavigationEntry> = entries.toList()

    init {
        require(maxEntries in 1..MAX_ALLOWED_ENTRIES) {
            "maxEntries must be between 1 and $MAX_ALLOWED_ENTRIES."
        }
        require(this.entries.size <= maxEntries) { "History exceeds its configured limit." }
        require(
            (this.entries.isEmpty() && currentIndex == -1) ||
                (this.entries.isNotEmpty() && currentIndex in this.entries.indices)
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
            return NavigationHistory(updated, currentIndex, maxEntries)
        }

        val retained = if (currentIndex < 0) {
            emptyList()
        } else {
            entries.take(currentIndex + 1)
        }
        val appended = retained + entry
        val bounded = if (appended.size > maxEntries) appended.takeLast(maxEntries) else appended
        return NavigationHistory(bounded, bounded.lastIndex, maxEntries)
    }

    fun back(): NavigationHistory =
        if (canGoBack) NavigationHistory(entries, currentIndex - 1, maxEntries) else this

    fun forward(): NavigationHistory =
        if (canGoForward) NavigationHistory(entries, currentIndex + 1, maxEntries) else this

    companion object {
        const val DEFAULT_MAX_ENTRIES = 100
        const val MAX_ALLOWED_ENTRIES = 500
    }
}
