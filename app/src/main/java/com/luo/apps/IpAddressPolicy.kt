package com.luo.apps

import java.net.Inet6Address
import java.net.InetAddress
import java.util.Locale

internal enum class AddressScope { PUBLIC, LOOPBACK, PRIVATE, LINK_LOCAL, SHARED, MULTICAST, UNSPECIFIED, RESERVED, INVALID }
internal data class AddressClassification(val address: String, val scope: AddressScope, val reason: String) {
    val isPubliclyRoutable: Boolean get() = scope == AddressScope.PUBLIC
}

/** Numeric-only classification. Hostnames are never resolved by this class. */
internal object IpAddressPolicy {
    fun classifyLiteral(raw: String): AddressClassification {
        if (raw.isBlank() || raw != raw.trim() || raw.contains('%')) return result(raw, AddressScope.INVALID, "Invalid IP literal.")
        val v4 = parseIpv4(raw)
        if (v4 != null) return classifyIpv4(raw, v4)
        if (!raw.contains(':')) return result(raw, AddressScope.INVALID, "Invalid IP literal.")
        val mappedPrefix = raw.lowercase(Locale.ROOT).startsWith("::ffff:")
        if (mappedPrefix) {
            val embedded = parseIpv4(raw.substringAfterLast(':'))
                ?: return result(raw, AddressScope.INVALID, "Invalid IPv4-mapped IPv6 literal.")
            return classifyIpv4(raw, embedded)
        }
        val bytes = try {
            val parsed = InetAddress.getByName(raw)
            if (parsed !is Inet6Address) return result(raw, AddressScope.INVALID, "Invalid IPv6 literal.")
            parsed.address
        } catch (_: Exception) { return result(raw, AddressScope.INVALID, "Invalid IPv6 literal.") }
        if (bytes.size != 16) return result(raw, AddressScope.INVALID, "Invalid IPv6 literal.")
        val a = bytes[0].toInt() and 255
        val b = bytes[1].toInt() and 255
        if (bytes.all { it.toInt() == 0 }) return result(raw, AddressScope.UNSPECIFIED, "IPv6 unspecified.")
        if (bytes.dropLast(1).all { it.toInt() == 0 } && bytes.last().toInt() == 1) return result(raw, AddressScope.LOOPBACK, "IPv6 loopback.")
        if ((a and 0xfe) == 0xfc) return result(raw, AddressScope.PRIVATE, "IPv6 unique-local.")
        if (a == 0xfe && (b and 0xc0) == 0x80) return result(raw, AddressScope.LINK_LOCAL, "IPv6 link-local.")
        if (a == 0xff) return result(raw, AddressScope.MULTICAST, "IPv6 multicast.")
        if (a == 0x20 && b == 0x01 && bytes[2].toInt() == 0x0d && bytes[3].toInt() == 0xb8)
            return result(raw, AddressScope.RESERVED, "IPv6 documentation range.")
        if (a == 0x20 && b == 0x01 && (bytes[2].toInt() and 0xff) == 0 && (bytes[3].toInt() and 0xff) <= 0xff)
            return result(raw, AddressScope.RESERVED, "IPv6 protocol-assignment range.")
        if ((a and 0xe0) != 0x20) return result(raw, AddressScope.RESERVED, "IPv6 outside global-unicast space.")
        return result(raw, AddressScope.PUBLIC, "IPv6 global-unicast candidate.")
    }

    /** Returns known-local/numeric classification; null means hostname DNS resolution is required. */
    fun classifyHost(host: String): AddressClassification? {
        val normalized = host.lowercase(Locale.ROOT).removeSuffix(".")
        if (normalized == "localhost" || normalized.endsWith(".localhost"))
            return result(host, AddressScope.LOOPBACK, "Localhost name.")
        if (normalized.endsWith(".local")) return result(host, AddressScope.PRIVATE, "mDNS local name.")
        if (normalized.contains(':') || normalized.matches(Regex("[0-9.]+"))) return classifyLiteral(normalized)
        if (normalized.isBlank() || normalized.length > 253 ||
            normalized.split('.').any { it.isEmpty() || it.length > 63 })
            return result(host, AddressScope.INVALID, "Malformed hostname.")
        return null
    }

    private fun parseIpv4(raw: String): List<Int>? {
        val parts = raw.split('.')
        if (parts.size != 4) return null
        return parts.map { part ->
            if (part.isEmpty() || part.length > 3 || (part.length > 1 && part[0] == '0') || part.any { !it.isDigit() }) return null
            part.toIntOrNull()?.takeIf { it in 0..255 } ?: return null
        }
    }

    private fun classifyIpv4(raw: String, o: List<Int>): AddressClassification {
        val a=o[0]; val b=o[1]; val c=o[2]; val d=o[3]
        val scope = when {
            a == 0 -> AddressScope.UNSPECIFIED
            a == 10 || (a == 172 && b in 16..31) || (a == 192 && b == 168) -> AddressScope.PRIVATE
            a == 127 -> AddressScope.LOOPBACK
            a == 169 && b == 254 -> AddressScope.LINK_LOCAL
            a == 100 && b in 64..127 -> AddressScope.SHARED
            a == 224 || a >= 240 -> AddressScope.MULTICAST
            a == 192 && (b == 0 || b == 2) -> AddressScope.RESERVED
            a == 198 && (b == 18 || b == 19 || b == 51) -> AddressScope.RESERVED
            a == 203 && b == 0 && c == 113 -> AddressScope.RESERVED
            a == 255 && b == 255 && c == 255 && d == 255 -> AddressScope.RESERVED
            else -> AddressScope.PUBLIC
        }
        return result(raw, scope, "IPv4 address classified as " + scope.name.lowercase(Locale.ROOT) + ".")
    }
    private fun result(raw: String, scope: AddressScope, reason: String) = AddressClassification(raw, scope, reason)
}

/**
 * Immutable DNS result snapshot. Connector MUST use one of these exact numeric
 * addresses and verify the connected peer; it must not perform a second DNS lookup.
 */
internal data class ResolvedDestination(val hostname: String, val addresses: Set<String>) {
    init {
        require(hostname.isNotBlank() && hostname.length <= 253)
        require(addresses.isNotEmpty() && addresses.size <= MAX_ADDRESSES)
        require(addresses.all { it.length <= 64 })
    }
    fun validateForEmbeddedRequest(): AddressClassification? {
        val hostClass = IpAddressPolicy.classifyHost(hostname)
        if (hostClass != null && !hostClass.isPubliclyRoutable) return hostClass
        for (address in addresses) {
            val classification = IpAddressPolicy.classifyLiteral(address)
            if (!classification.isPubliclyRoutable) return classification
        }
        return null
    }
    fun permitsPeerAddress(peerAddress: String): Boolean {
        val peer = normalizeNumeric(peerAddress) ?: return false
        return addresses.any { normalizeNumeric(it) == peer }
    }
    private fun normalizeNumeric(raw: String): String? {
        if (IpAddressPolicy.classifyLiteral(raw).scope == AddressScope.INVALID) return null
        return try { InetAddress.getByName(raw).hostAddress.substringBefore('%').lowercase(Locale.ROOT) }
        catch (_: Exception) { null }
    }
    companion object { const val MAX_ADDRESSES = 16 }
}

internal data class PrivateNetworkDecision(val allowed: Boolean, val reason: String)
/** Policy only: no DNS lookup, socket creation, or network access occurs here. */
internal class PrivateNetworkPolicy {
    fun evaluateEmbedded(destination: ResolvedDestination): PrivateNetworkDecision {
        val blocked = destination.validateForEmbeddedRequest()
        return if (blocked == null)
            PrivateNetworkDecision(true, "All DNS answers are public candidates; pin and verify the peer at connect time.")
        else
            PrivateNetworkDecision(false, "Blocked " + blocked.scope.name.lowercase(Locale.ROOT) + " destination: " + blocked.reason)
    }
    fun evaluateTopLevel(destination: ResolvedDestination, userExplicitlyAllowedLocalAccess: Boolean): PrivateNetworkDecision {
        val blocked = destination.validateForEmbeddedRequest()
        if (blocked == null) return PrivateNetworkDecision(true, "Public destination.")
        if (userExplicitlyAllowedLocalAccess) return PrivateNetworkDecision(true, "Local destination allowed by explicit top-level user permission.")
        return PrivateNetworkDecision(false, "Local or special destination requires explicit user permission.")
    }
}
