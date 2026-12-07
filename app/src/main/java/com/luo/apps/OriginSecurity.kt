package com.luo.apps

import java.net.IDN
import java.net.URI
import java.util.Locale

/**
 * A web origin is the normalized (scheme, host, effective port) tuple.
 * Paths, queries, fragments, and credentials are never part of an origin.
 */
internal data class WebOrigin private constructor(
    val scheme: String,
    val host: String,
    val port: Int
) {
    fun isSameOrigin(other: WebOrigin): Boolean =
        scheme == other.scheme && host == other.host && port == other.port

    companion object {
        fun fromHttpUrl(url: String): WebOrigin? {
            if (url.length !in 1..NavigationEntry.MAX_URL_LENGTH) return null
            val parsed = parseBrowserAddress(url) as? BrowserAddressResult.Open ?: return null
            if (parsed.url != url) return null
            return try {
                val uri = URI(url)
                val scheme = uri.scheme?.lowercase(Locale.ROOT) ?: return null
                if (scheme != "http" && scheme != "https") return null
                val rawHost = uri.host ?: return null
                if (rawHost.contains('%')) return null // Reject IPv6 zone identifiers.
                val host = if (rawHost.startsWith("[") && rawHost.endsWith("]")) {
                    rawHost.lowercase(Locale.ROOT)
                } else {
                    IDN.toASCII(rawHost, IDN.USE_STD3_ASCII_RULES).lowercase(Locale.ROOT)
                }
                if (host.isBlank()) return null
                val explicitPort = uri.port
                if (explicitPort == 0 || explicitPort > 65535) return null
                val effectivePort = when {
                    explicitPort == -1 && scheme == "https" -> 443
                    explicitPort == -1 && scheme == "http" -> 80
                    else -> explicitPort
                }
                WebOrigin(scheme, host, effectivePort)
            } catch (_: Exception) {
                null
            }
        }
    }
}

internal enum class NavigationResourceKind {
    DOCUMENT,
    FRAME,
    SCRIPT,
    STYLE,
    IMAGE,
    MEDIA,
    FONT,
    WORKER,
    OTHER
}

internal data class OriginPolicyDecision(
    val allowed: Boolean,
    val reason: String
)

/**
 * Conservative pre-render policy.
 *
 * Cross-origin top-level navigation is allowed (subject to redirect downgrade
 * checks). Cross-origin embedded/resource requests are denied until dedicated
 * CORS, CSP, cookie, and process-isolation implementations exist.
 */
internal class OriginSecurityPolicy {
    fun evaluate(
        targetUrl: String,
        initiatorOrigin: WebOrigin?,
        resourceKind: NavigationResourceKind,
        isRedirect: Boolean = false
    ): OriginPolicyDecision {
        val targetOrigin = WebOrigin.fromHttpUrl(targetUrl)
            ?: return OriginPolicyDecision(false, "Target is not a validated HTTP(S) origin.")

        if (resourceKind == NavigationResourceKind.DOCUMENT) {
            if (isRedirect && initiatorOrigin == null) {
                return OriginPolicyDecision(false, "Redirects require a trusted previous-hop origin.")
            }
            if (isRedirect && initiatorOrigin!!.scheme == "https" && targetOrigin.scheme == "http") {
                return OriginPolicyDecision(false, "HTTPS-to-HTTP navigation downgrade is blocked.")
            }
            return OriginPolicyDecision(true, "Top-level HTTP(S) navigation is permitted by origin policy.")
        }

        if (initiatorOrigin == null) {
            return OriginPolicyDecision(false, "Embedded requests require a trusted document origin.")
        }
        if (initiatorOrigin.scheme == "https" && targetOrigin.scheme == "http") {
            return OriginPolicyDecision(false, "Mixed active or passive content is blocked.")
        }
        if (!initiatorOrigin.isSameOrigin(targetOrigin)) {
            return OriginPolicyDecision(false, "Cross-origin resource access is disabled until isolation and CORS are implemented.")
        }
        return OriginPolicyDecision(true, "Same-origin resource request.")
    }
}
