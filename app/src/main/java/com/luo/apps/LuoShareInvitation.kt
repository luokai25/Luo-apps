package com.luo.apps

import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener
import java.net.Inet4Address
import java.net.Inet6Address
import java.net.InetAddress
import java.nio.charset.StandardCharsets
import java.util.Base64

/**
 * Strict, short-lived QR invitation envelope for the first Luo Share LAN protocol.
 *
 * This is only a schema/validation layer. It does not create sockets, authenticate
 * a peer, or make an invitation trustworthy. Callers must additionally bind every
 * endpoint to the active Android Network before connecting or listening.
 */
internal data class LuoShareEndpoint(val address: String, val port: Int)

internal data class LuoShareInvitation(
    val sessionId: String,
    val secret: String,
    val endpoints: List<LuoShareEndpoint>,
    val certificateSha256: String,
    val expiresAtEpochSeconds: Long,
    val capabilities: List<String>,
    val version: Int = PROTOCOL_VERSION
) {
    fun validate(nowEpochSeconds: Long, isOnActiveNetwork: (InetAddress) -> Boolean) {
        require(version == PROTOCOL_VERSION) { "Unsupported Luo Share protocol version" }
        require(decodeBase64Url(sessionId, SESSION_ID_BYTES).size == SESSION_ID_BYTES) { "Invalid session id" }
        require(decodeBase64Url(secret, SECRET_BYTES).size == SECRET_BYTES) { "Invalid invitation secret" }
        require(certificateSha256.matches(Regex("^[0-9a-f]{64}$"))) { "Invalid certificate fingerprint" }
        require(expiresAtEpochSeconds > nowEpochSeconds) { "Invitation expired" }
        val latestAllowedExpiry = if (nowEpochSeconds > Long.MAX_VALUE - MAX_INVITATION_LIFETIME_SECONDS) {
            Long.MAX_VALUE
        } else {
            nowEpochSeconds + MAX_INVITATION_LIFETIME_SECONDS
        }
        require(expiresAtEpochSeconds <= latestAllowedExpiry) { "Invitation lifetime too long" }
        require(endpoints.isNotEmpty() && endpoints.size <= MAX_ENDPOINTS) { "Invalid endpoint count" }
        val endpointKeys = mutableSetOf<String>()
        endpoints.forEach { endpoint ->
            require(endpoint.port in 1..65535) { "Invalid endpoint port" }
            val parsed = parseNumericAddress(endpoint.address)
            require(isPrivateLanAddress(parsed)) { "Endpoint is not a private LAN address" }
            require(isOnActiveNetwork(parsed)) { "Endpoint is not on the active network" }

            // Compare parsed address bytes rather than text so equivalent IPv6 spellings
            // cannot create duplicate connection candidates.
            val addressKey = parsed.address.joinToString("") { byte ->
                "%02x".format(byte.toInt() and 0xff)
            }
            require(endpointKeys.add("$addressKey:${endpoint.port}")) {
                "Duplicate invitation endpoint"
            }
        }
        require(capabilities.size <= MAX_CAPABILITIES) { "Too many capabilities" }
        require(capabilities.all { it.matches(Regex("^[a-z0-9][a-z0-9._-]{0,31}$")) }) { "Invalid capability" }
        require(capabilities.distinct().size == capabilities.size) { "Duplicate capability" }
    }

    fun encode(
        nowEpochSeconds: Long,
        isOnActiveNetwork: (InetAddress) -> Boolean
    ): String {
        // Do not let callers render a QR invitation that the strict decoder would reject.
        validate(nowEpochSeconds, isOnActiveNetwork)
        val root = JSONObject()
            .put("v", version)
            .put("sid", sessionId)
            .put("secret", secret)
            .put("cert_sha256", certificateSha256)
            .put("expires_at", expiresAtEpochSeconds)
        val endpointArray = JSONArray()
        endpoints.forEach { endpoint ->
            endpointArray.put(JSONObject().put("address", endpoint.address).put("port", endpoint.port))
        }
        val capsArray = JSONArray()
        capabilities.forEach(capsArray::put)
        root.put("endpoints", endpointArray).put("caps", capsArray)
        return root.toString().also {
            require(it.toByteArray(StandardCharsets.UTF_8).size <= MAX_PAYLOAD_BYTES) { "Invitation payload too large" }
        }
    }

    companion object {
        const val PROTOCOL_VERSION = 1
        const val MAX_PAYLOAD_BYTES = 2048
        const val MAX_INVITATION_LIFETIME_SECONDS = 120L
        const val MAX_ENDPOINTS = 4
        const val MAX_CAPABILITIES = 8
        private const val SESSION_ID_BYTES = 16
        private const val SECRET_BYTES = 32
        private val ROOT_KEYS = setOf("v", "sid", "secret", "endpoints", "cert_sha256", "expires_at", "caps")

        fun decode(
            payload: String,
            nowEpochSeconds: Long,
            isOnActiveNetwork: (InetAddress) -> Boolean
        ): LuoShareInvitation {
            require(payload.toByteArray(StandardCharsets.UTF_8).size <= MAX_PAYLOAD_BYTES) { "Invitation payload too large" }
            require(hasUniqueTopLevelKeys(payload)) { "Duplicate invitation field" }
            val root = JSONObject(payload)
            require(root.keys().asSequence().toSet() == ROOT_KEYS) { "Unexpected or missing invitation fields" }
            val versionValue = root.get("v")
            val sessionIdValue = root.get("sid")
            val secretValue = root.get("secret")
            val fingerprintValue = root.get("cert_sha256")
            val expiryValue = root.get("expires_at")
            require(versionValue is Int) { "Invalid protocol version type" }
            require(sessionIdValue is String && secretValue is String && fingerprintValue is String) {
                "Invalid invitation field type"
            }
            require(expiryValue is Int || expiryValue is Long) { "Invalid invitation expiry type" }
            val endpointArray = root.getJSONArray("endpoints")
            require(endpointArray.length() in 1..MAX_ENDPOINTS) { "Invalid endpoint count" }
            val endpoints = (0 until endpointArray.length()).map { index ->
                val item = endpointArray.getJSONObject(index)
                require(item.keys().asSequence().toSet() == setOf("address", "port")) { "Unexpected endpoint fields" }
                val addressValue = item.get("address")
                val portValue = item.get("port")
                require(addressValue is String && portValue is Int) { "Invalid endpoint field type" }
                LuoShareEndpoint(addressValue, portValue)
            }
            val capsArray = root.getJSONArray("caps")
            require(capsArray.length() <= MAX_CAPABILITIES) { "Too many capabilities" }
            val caps = (0 until capsArray.length()).map { index ->
                capsArray.get(index).also { require(it is String) { "Invalid capability type" } } as String
            }
            val invitation = LuoShareInvitation(
                sessionId = sessionIdValue,
                secret = secretValue,
                endpoints = endpoints,
                certificateSha256 = fingerprintValue,
                expiresAtEpochSeconds = (expiryValue as Number).toLong(),
                capabilities = caps,
                version = versionValue
            )
            invitation.validate(nowEpochSeconds, isOnActiveNetwork)
            return invitation
        }

        private fun decodeBase64Url(value: String, expectedBytes: Int): ByteArray {
            require(value.matches(Regex("^[A-Za-z0-9_-]+$"))) { "Invalid base64url value" }
            val decoded = Base64.getUrlDecoder().decode(value)
            require(decoded.size == expectedBytes) { "Invalid encoded value length" }
            require(Base64.getUrlEncoder().withoutPadding().encodeToString(decoded) == value) { "Non-canonical base64url value" }
            return decoded
        }

        private fun parseNumericAddress(value: String): InetAddress {
            require(value.isNotBlank() && !value.contains('%') && !value.contains('/') && !value.contains(' ')) {
                "Invalid numeric endpoint address"
            }
            if (value.contains(':')) {
                require(value.matches(Regex("^[0-9A-Fa-f:.]+$"))) { "Endpoint must be a numeric IPv6 address" }
                return InetAddress.getByName(value).also {
                    require(it is Inet6Address) { "Invalid IPv6 endpoint" }
                }
            }
            val parts = value.split('.')
            require(parts.size == 4 && parts.all { part ->
                part.isNotEmpty() && part.length <= 3 && part.all { it in '0'..'9' } &&
                    (part.length == 1 || part[0] != '0') && part.toIntOrNull()?.let { it in 0..255 } == true
            }) { "Endpoint must be a numeric IPv4 address" }
            return InetAddress.getByAddress(parts.map { it.toInt().toByte() }.toByteArray())
        }

        private fun isPrivateLanAddress(address: InetAddress): Boolean = when (address) {
            is Inet4Address -> {
                val bytes = address.address.map { it.toInt() and 0xff }
                val a = bytes[0]
                val b = bytes[1]
                !address.isAnyLocalAddress && !address.isLoopbackAddress && !address.isMulticastAddress &&
                    (a == 10 || (a == 172 && b in 16..31) || (a == 192 && b == 168))
            }
            is Inet6Address -> {
                val first = address.address[0].toInt() and 0xff
                !address.isAnyLocalAddress && !address.isLoopbackAddress && !address.isMulticastAddress &&
                    !address.isLinkLocalAddress && (first and 0xfe) == 0xfc
            }
            else -> false
        }

        /**
         * Detect duplicate decoded keys in every JSON object before JSONObject can
         * collapse them. Object scopes are tracked independently; braces and colons
         * inside quoted strings are ignored, and escaped key spellings are decoded.
         */
        private fun hasUniqueTopLevelKeys(json: String): Boolean {
            val objectKeys = mutableListOf<MutableSet<String>>()
            var index = 0
            while (index < json.length) {
                when (json[index]) {
                    '"' -> {
                        val start = index
                        index++
                        var escaped = false
                        var closed = false
                        while (index < json.length) {
                            val current = json[index++]
                            if (escaped) escaped = false
                            else if (current == '\\') escaped = true
                            else if (current == '"') {
                                closed = true
                                break
                            }
                        }
                        if (!closed) return false
                        var lookahead = index
                        while (lookahead < json.length && json[lookahead].isWhitespace()) lookahead++
                        if (lookahead < json.length && json[lookahead] == ':') {
                            val token = json.substring(start, index)
                            val key = JSONTokener(token).nextValue() as? String ?: return false
                            val currentObject = objectKeys.lastOrNull() ?: return false
                            if (!currentObject.add(key)) return false
                        }
                        // The loop increment below must advance past the closing quote only.
                        // Do not skip the following delimiter: it may be the object's closing brace.
                        index--
                    }
                    '{' -> objectKeys.add(mutableSetOf())
                    '}' -> if (objectKeys.isEmpty()) return false else objectKeys.removeAt(objectKeys.lastIndex)
                }
                index++
            }
            return objectKeys.isEmpty()
        }
    }
}
