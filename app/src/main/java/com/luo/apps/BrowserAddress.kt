package com.luo.apps

import java.net.URI
import java.util.Locale

internal sealed class BrowserAddressResult {
    data class Open(val url: String) : BrowserAddressResult()
    data class Search(val query: String) : BrowserAddressResult()
    data class Invalid(val reason: String) : BrowserAddressResult()
}

/**
 * Parses address-bar text without performing navigation or network access.
 * Only absolute HTTP(S) URLs and ordinary search text are accepted.
 */
internal fun parseBrowserAddress(raw: String): BrowserAddressResult {
    val value = raw.trim()
    if (value.isEmpty()) return BrowserAddressResult.Invalid("Enter a website or search term.")
    if (value.any { it.isISOControl() }) {
        return BrowserAddressResult.Invalid("This address contains unsupported control characters.")
    }
    if (value.startsWith("//") || value.contains('\\')) {
        return BrowserAddressResult.Invalid("That address format is not supported.")
    }

    val schemeMatch = Regex("^([A-Za-z][A-Za-z0-9+.-]*):").find(value)
    val prefix = schemeMatch?.groupValues?.get(1).orEmpty()
    val suffix = schemeMatch?.let { value.substring(it.range.last + 1) }.orEmpty()
    // A colon followed by a numeric port is part of a host authority, not a URI scheme.
    // Keep this narrow so arbitrary schemes (javascript:, file:, data:, etc.) stay rejected.
    val isHostPort = suffix.matches(Regex("^:\\d+(?:[/?#].*)?$")) &&
        (prefix.contains(".") || prefix.equals("localhost", true))
    val scheme = if (isHostPort) null else schemeMatch?.groupValues?.get(1)
    if (scheme != null && !scheme.equals("http", true) && !scheme.equals("https", true)) {
        return BrowserAddressResult.Invalid("Only HTTP and HTTPS addresses are allowed.")
    }

    val hasScheme = scheme != null
    val candidate = if (hasScheme) value else if (looksLikeWebHost(value)) "https://$value" else null
    if (candidate == null) return BrowserAddressResult.Search(value)

    return try {
        val uri = URI(candidate)
        val host = uri.host
        val normalizedScheme = uri.scheme?.lowercase(Locale.ROOT)
        if (normalizedScheme != "http" && normalizedScheme != "https") {
            return BrowserAddressResult.Invalid("Only HTTP and HTTPS addresses are allowed.")
        }
        if (host.isNullOrBlank() || uri.rawUserInfo != null || uri.port > 65535 || uri.port == 0) {
            return BrowserAddressResult.Invalid("That website address is not valid.")
        }
        if (host.any { it.isWhitespace() || it.isISOControl() }) {
            return BrowserAddressResult.Invalid("That website address is not valid.")
        }
        BrowserAddressResult.Open(uri.toASCIIString())
    } catch (_: Exception) {
        if (hasScheme) BrowserAddressResult.Invalid("That website address is not valid.")
        else BrowserAddressResult.Search(value)
    }
}

private fun looksLikeWebHost(value: String): Boolean {
    if (value.any { it.isWhitespace() }) return false
    val authorityCandidate = value.substringBefore('/').substringBefore('?').substringBefore('#')
    if (authorityCandidate.isBlank() || authorityCandidate.startsWith('.')) return false
    val uri = try { URI("https://$value") } catch (_: Exception) { return false }
    val host = uri.host ?: return false
    if (host.equals("localhost", true) || host == "127.0.0.1" || host == "[::1]") return true
    if (host.startsWith("[") && host.endsWith("]")) return true
    val labels = host.removeSuffix(".").split('.')
    return labels.size >= 2 && labels.all { label ->
        label.isNotEmpty() && label.length <= 63 &&
            label.first().isLetterOrDigit() && label.last().isLetterOrDigit() &&
            label.all { it.isLetterOrDigit() || it == '-' }
    }
}
