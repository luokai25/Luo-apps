package com.luo.apps

/**
 * Validates a complete top-level redirect chain before a host commits its final URL.
 * This is policy-only: it performs no DNS lookup and no network I/O.
 */
internal data class RedirectChainDecision(
    val allowed: Boolean,
    val finalUrl: String?,
    val reason: String
)

internal class RedirectChainPolicy(
    private val originPolicy: OriginSecurityPolicy = OriginSecurityPolicy(),
    private val maxRedirects: Int = DEFAULT_MAX_REDIRECTS
) {
    init {
        require(maxRedirects in 0..MAX_ALLOWED_REDIRECTS) { "Invalid redirect limit." }
    }

    fun validate(initialUrl: String, redirects: List<String>): RedirectChainDecision {
        if (redirects.size > maxRedirects) {
            return denied("Redirect limit exceeded.")
        }
        var currentUrl = canonicalHttpUrl(initialUrl)
            ?: return denied("Initial navigation URL is not canonical HTTP(S).")
        val visited = HashSet<String>()
        visited.add(currentUrl)

        for (nextRaw in redirects) {
            val nextUrl = canonicalHttpUrl(nextRaw)
                ?: return denied("Redirect target is not canonical HTTP(S).")
            if (!visited.add(nextUrl)) return denied("Redirect loop detected.")
            val currentOrigin = WebOrigin.fromHttpUrl(currentUrl)
                ?: return denied("Current redirect origin is invalid.")
            val decision = originPolicy.evaluate(
                targetUrl = nextUrl,
                initiatorOrigin = currentOrigin,
                resourceKind = NavigationResourceKind.DOCUMENT,
                isRedirect = true
            )
            if (!decision.allowed) return denied(decision.reason)
            currentUrl = nextUrl
        }
        return RedirectChainDecision(true, currentUrl, "Redirect chain validated.")
    }

    private fun canonicalHttpUrl(url: String): String? {
        if (url.length !in 1..NavigationEntry.MAX_URL_LENGTH) return null
        val parsed = parseBrowserAddress(url) as? BrowserAddressResult.Open ?: return null
        if (parsed.url != url || WebOrigin.fromHttpUrl(url) == null) return null
        return url
    }

    private fun denied(reason: String) = RedirectChainDecision(false, null, reason)

    companion object {
        const val DEFAULT_MAX_REDIRECTS = 10
        const val MAX_ALLOWED_REDIRECTS = 20
    }
}
