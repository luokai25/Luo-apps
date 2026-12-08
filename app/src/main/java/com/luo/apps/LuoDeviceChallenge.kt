package com.luo.apps

import android.content.Context
import java.util.Base64
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.nio.charset.StandardCharsets
import java.security.SecureRandom

/**
 * Challenge/response primitives for proving current possession of a device key.
 *
 * Use verifyAndConsume on the requesting device. The requester identity must itself
 * be authenticated and the exchange bound to an authenticated session. This is not
 * account authentication, peer discovery, transport security, or an E2EE protocol.
 */
internal object LuoDeviceChallenge {
    private const val DOMAIN = "LUO-DEVICE-POSSESSION"
    private const val NONCE_BYTES = 32
    private const val CHALLENGE_ID_BYTES = 16
    private const val MAX_CHALLENGE_LIFETIME_MS = 2L * 60 * 1000
    private const val CLOCK_SKEW_MS = 30L * 1000
    private const val MAX_ID_LENGTH = 128

    data class Challenge(
        val challengeId: String,
        val nonceBase64: String,
        val requesterIdentityId: String,
        val expectedResponderIdentityId: String,
        val issuedAtEpochMs: Long,
        val expiresAtEpochMs: Long
    )

    data class Response(
        val challengeId: String,
        val responderIdentityId: String,
        val signatureBase64: String
    )

    fun createChallenge(
        requesterIdentityId: String,
        expectedResponderIdentityId: String,
        nowEpochMs: Long = System.currentTimeMillis()
    ): Challenge {
        require(isIdentityIdShape(requesterIdentityId))
        require(isIdentityIdShape(expectedResponderIdentityId))
        require(nowEpochMs > 0L)
        val random = SecureRandom()
        val nonce = ByteArray(NONCE_BYTES).also(random::nextBytes)
        val id = ByteArray(CHALLENGE_ID_BYTES).also(random::nextBytes)
        return Challenge(
            challengeId = Base64.getUrlEncoder().withoutPadding().encodeToString(id),
            nonceBase64 = Base64.getUrlEncoder().withoutPadding().encodeToString(nonce),
            requesterIdentityId = requesterIdentityId,
            expectedResponderIdentityId = expectedResponderIdentityId,
            issuedAtEpochMs = nowEpochMs,
            expiresAtEpochMs = Math.addExact(nowEpochMs, MAX_CHALLENGE_LIFETIME_MS)
        )
    }

    fun answer(challenge: Challenge, nowEpochMs: Long = System.currentTimeMillis()): Response {
        require(isValidChallenge(challenge, nowEpochMs)) { "Challenge is invalid or expired" }
        val identity = LuoDeviceIdentityStore.getOrCreate()
        require(identity.identityId == challenge.expectedResponderIdentityId) {
            "Challenge targets a different device identity"
        }
        val signature = LuoDeviceIdentityStore.signChallenge(canonicalBytes(challenge))
        return Response(
            challengeId = challenge.challengeId,
            responderIdentityId = identity.identityId,
            signatureBase64 = Base64.getEncoder().encodeToString(signature)
        )
    }

    fun verify(
        challenge: Challenge,
        response: Response,
        identityRecord: LuoSignedDeviceIdentityRecord.Record,
        nowEpochMs: Long = System.currentTimeMillis()
    ): Boolean {
        if (!isValidChallenge(challenge, nowEpochMs)) return false
        if (response.challengeId != challenge.challengeId) return false
        if (response.responderIdentityId != challenge.expectedResponderIdentityId) return false
        if (identityRecord.identityId != challenge.expectedResponderIdentityId) return false
        if (!LuoSignedDeviceIdentityRecord.verify(identityRecord, nowEpochMs)) return false
        if (response.signatureBase64.isEmpty() || response.signatureBase64.length > 512) return false
        return try {
            val signature = decodeCanonicalStandardBase64(response.signatureBase64) ?: return false
            if (signature.isEmpty() || signature.size > 256) return false
            val publicBytes = Base64.getDecoder().decode(identityRecord.publicKeyBase64)
            val publicKey = java.security.KeyFactory.getInstance("EC")
                .generatePublic(java.security.spec.X509EncodedKeySpec(publicBytes))
            LuoDeviceIdentityStore.verifyChallenge(canonicalBytes(challenge), signature, publicKey)
        } catch (_: Exception) {
            false
        }
    }

    /**
     * Verifies the response and durably consumes its challenge ID exactly once.
     * Storage corruption, key invalidation or I/O failure returns false (fail closed).
     */
    fun verifyAndConsume(
        context: Context,
        challenge: Challenge,
        response: Response,
        identityRecord: LuoSignedDeviceIdentityRecord.Record,
        nowEpochMs: Long = System.currentTimeMillis()
    ): Boolean {
        if (!verify(challenge, response, identityRecord, nowEpochMs)) return false
        return try {
            LuoDeviceChallengeReplayStore.consumeOnce(
                context.applicationContext,
                challenge.challengeId,
                challenge.expiresAtEpochMs,
                nowEpochMs
            )
        } catch (_: Exception) {
            false
        }
    }

    internal fun isValidChallenge(challenge: Challenge, nowEpochMs: Long): Boolean {
        if (!isIdentityIdShape(challenge.requesterIdentityId) ||
            !isIdentityIdShape(challenge.expectedResponderIdentityId)) return false
        if (nowEpochMs <= 0L || challenge.issuedAtEpochMs <= 0L ||
            challenge.expiresAtEpochMs <= challenge.issuedAtEpochMs) return false
        // Ordering is checked first so these subtractions cannot overflow.
        if (challenge.expiresAtEpochMs - challenge.issuedAtEpochMs > MAX_CHALLENGE_LIFETIME_MS) return false
        if (challenge.expiresAtEpochMs <= nowEpochMs) return false
        if (challenge.issuedAtEpochMs > nowEpochMs &&
            challenge.issuedAtEpochMs - nowEpochMs > CLOCK_SKEW_MS) return false
        return try {
            decodeCanonicalUrlBase64(challenge.challengeId, CHALLENGE_ID_BYTES) != null &&
                decodeCanonicalUrlBase64(challenge.nonceBase64, NONCE_BYTES) != null
        } catch (_: IllegalArgumentException) {
            false
        }
    }

    internal fun canonicalBytes(challenge: Challenge): ByteArray {
        require(isIdentityIdShape(challenge.requesterIdentityId))
        require(isIdentityIdShape(challenge.expectedResponderIdentityId))
        requireNotNull(decodeCanonicalUrlBase64(challenge.challengeId, CHALLENGE_ID_BYTES))
        val nonce = requireNotNull(decodeCanonicalUrlBase64(challenge.nonceBase64, NONCE_BYTES))
        return ByteArrayOutputStream().use { buffer ->
            DataOutputStream(buffer).use { out ->
                writeField(out, DOMAIN)
                writeField(out, challenge.challengeId)
                writeField(out, challenge.requesterIdentityId)
                writeField(out, challenge.expectedResponderIdentityId)
                out.writeLong(challenge.issuedAtEpochMs)
                out.writeLong(challenge.expiresAtEpochMs)
                out.writeInt(nonce.size)
                out.write(nonce)
            }
            buffer.toByteArray()
        }
    }

    private fun decodeCanonicalStandardBase64(value: String): ByteArray? {
        if (value.isEmpty() || value.length > 512) return null
        return try {
            val decoded = Base64.getDecoder().decode(value)
            if (Base64.getEncoder().encodeToString(decoded) == value) decoded else null
        } catch (_: IllegalArgumentException) {
            null
        }
    }

    private fun decodeCanonicalUrlBase64(value: String, expectedBytes: Int): ByteArray? {
        if (value.isEmpty() || value.length > 128) return null
        return try {
            val decoded = Base64.getUrlDecoder().decode(value)
            if (decoded.size != expectedBytes) return null
            val canonical = Base64.getUrlEncoder().withoutPadding().encodeToString(decoded)
            if (canonical == value) decoded else null
        } catch (_: IllegalArgumentException) {
            null
        }
    }

    private fun writeField(out: DataOutputStream, value: String) {
        val bytes = value.toByteArray(StandardCharsets.UTF_8)
        require(bytes.size in 1..MAX_ID_LENGTH)
        out.writeInt(bytes.size)
        out.write(bytes)
    }

    private fun isIdentityIdShape(value: String): Boolean =
        value.length == 69 && value.startsWith("luo1:") &&
            value.substring(5).all { it in '0'..'9' || it in 'a'..'f' }
}
