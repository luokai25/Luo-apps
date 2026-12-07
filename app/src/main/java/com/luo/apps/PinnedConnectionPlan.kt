package com.luo.apps

import java.net.IDN
import java.util.Locale

/**
 * Immutable hand-off from policy to a future socket connector.
 * A connector must dial only pinnedAddresses, use hostname for TLS SNI/hostname
 * verification, and reject a connected peer not in the pinned set.
 */
internal data class PinnedConnectionPlan private constructor(
    val scheme: String,
    val hostname: String,
    val port: Int,
    val pinnedAddresses: Set<String>,
    val tlsServerName: String?
) {
    fun verifiesPeer(peerAddress: String): Boolean {
        val snapshot = ResolvedDestination(hostname, pinnedAddresses)
        return snapshot.permitsPeerAddress(peerAddress)
    }

    companion object {
        fun create(url: String, destination: ResolvedDestination): PinnedConnectionPlan? {
            val origin = WebOrigin.fromHttpUrl(url) ?: return null
            val normalizedHost = normalizeHost(destination.hostname) ?: return null
            val originHost = origin.host.removePrefix("[").removeSuffix("]")
            if (!originHost.equals(normalizedHost, ignoreCase = true)) return null
            if (destination.validateForEmbeddedRequest() != null) return null
            val addresses = destination.addresses.toSortedSet()
            return PinnedConnectionPlan(
                scheme = origin.scheme,
                hostname = normalizedHost,
                port = origin.port,
                pinnedAddresses = addresses,
                tlsServerName = if (origin.scheme == "https" && !isIpLiteral(normalizedHost)) normalizedHost else null
            )
        }

        private fun normalizeHost(raw: String): String? {
            val host = raw.removePrefix("[").removeSuffix("]").trimEnd('.')
            if (host.isBlank() || host.length > 253 || host.contains('%')) return null
            if (host.contains(':')) {
                val result = IpAddressPolicy.classifyLiteral(host)
                return host.lowercase(Locale.ROOT).takeIf { result.scope != AddressScope.INVALID }
            }
            if (host.matches(Regex("[0-9.]+"))) {
                val result = IpAddressPolicy.classifyLiteral(host)
                return host.takeIf { result.scope != AddressScope.INVALID }
            }
            return try {
                IDN.toASCII(host, IDN.USE_STD3_ASCII_RULES).lowercase(Locale.ROOT)
                    .takeIf { it.isNotBlank() && it.length <= 253 }
            } catch (_: Exception) { null }
        }

        private fun isIpLiteral(host: String): Boolean =
            host.contains(':') || host.matches(Regex("[0-9.]+"))
    }
}
