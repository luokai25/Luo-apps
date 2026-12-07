package com.luo.apps

/**
 * Converts address-bar input into an explicit navigation decision.
 * This layer never performs I/O; the host commits only after a successful load.
 */
internal sealed class NavigationIntent {
    data class OpenUrl(val url: String) : NavigationIntent()
    data class Search(val query: String) : NavigationIntent()
    data class Reject(val reason: String) : NavigationIntent()
}

internal class NavigationController {
    fun prepare(rawInput: String): NavigationIntent {
        if (rawInput.length > MAX_INPUT_LENGTH) {
            return NavigationIntent.Reject("Address or search text is too long.")
        }
        return when (val parsed = parseBrowserAddress(rawInput)) {
            is BrowserAddressResult.Open -> NavigationIntent.OpenUrl(parsed.url)
            is BrowserAddressResult.Search -> {
                if (parsed.query.length > MAX_SEARCH_LENGTH) {
                    NavigationIntent.Reject("Search text is too long.")
                } else NavigationIntent.Search(parsed.query)
            }
            is BrowserAddressResult.Invalid -> NavigationIntent.Reject(parsed.reason)
        }
    }

    /** Records a page only after the host confirms a successful HTTP(S) load. */
    fun commit(
        history: NavigationHistory,
        intent: NavigationIntent,
        committedUrl: String,
        title: String = committedUrl
    ): NavigationHistory? {
        if (intent is NavigationIntent.Reject) return null
        if (committedUrl.length !in 1..NavigationEntry.MAX_URL_LENGTH) return null
        if (title.length > NavigationEntry.MAX_TITLE_LENGTH) return null
        val parsed = parseBrowserAddress(committedUrl)
        if (parsed !is BrowserAddressResult.Open || parsed.url != committedUrl) return null
        return try {
            history.navigate(NavigationEntry(committedUrl, title))
        } catch (_: IllegalArgumentException) {
            null
        }
    }

    companion object {
        const val MAX_INPUT_LENGTH = 8_192
        const val MAX_SEARCH_LENGTH = 2_048
    }
}
