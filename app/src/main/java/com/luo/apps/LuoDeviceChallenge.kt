package com.luo.apps

import android.util.Base64
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.nio.charset.StandardCharsets
import java.security.SecureRandom

/**
 * Stateless challenge/response primitives for proving current possession of a device key.
 *
 * The verifier MUST issue unpredictable nonces, track them as single-use, and bind the
 * exchange to an authenticated transport/session. This helper does not provide replay
 * storage, peer discovery, account authentication, or transport security.
 */
internal object LuoDeviceChallenge {
    private const val DOMAIN = "LUO-DEVICE-POSSESSION"
    private const val NONCE_BYTES = 32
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
        val nonce = ByteArray(NONCE_BYTES).also(SecureRandom()::nextBytes)
        val id = ByteArray(16).also(SecureRandom()::nextBytes)
        return Challenge(
            challengeId = Base64.encodeToString(id, Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING),
            nonceBase64 = Base64.encodeToString(nonce, Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING),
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
            signatureBase64 = Base64.encodeToString(signature, Base64.NO_WRAP)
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
            val signature = Base64.decode(response.signatureBase64, Base64.DEFAULT)
            if (signature.isEmpty() || signature.size > 256) return false
            val publicBytes = Base64.decode(identityRecord.publicKeyBase64, Base64.DEFAULT)
            val publicKey = java.security.KeyFactory.getInstance("EC")
                .generatePublic(java.security.spec.X509EncodedKeySpec(publicBytes))
            LuoDeviceIdentityStore.verifyChallenge(canonicalBytes(challenge), signature, publicKey)
        } catch (_: Exception) {
            false
        }
    }

    internal fun isValidChallenge(challenge: Challenge, nowEpochMs: Long): Boolean {
        if (!isIdentityIdShape(challenge.requesterIdentityId) ||
            !isIdentityIdShape(challenge.expectedResponderIdentityId)) return false
        if (challenge.challengeId.length !in 16..64 || challenge.nonceBase64.length !in 32..64) return false
        if (nowEpochMs <= 0L || challenge.issuedAtEpochMs <= 0L ||
            challenge.expiresAtEpochMs <= challenge.issuedAtEpochMs) return false
        if (challenge.expiresAtEpochMs - challenge.issuedAtEpochMs > MAX_CHALLENGE_LIFETIME_MS) return false
        if (challenge.expiresAtEpochMs <= nowEpochMs) return false
        return challenge.issuedAtEpochMs <= nowEpochMs ||
            challenge.issuedAtEpochMs - nowEpochMs <= CLOCK_SKEW_MS
    }

    internal fun canonicalBytes(challenge: Challenge): ByteArray {
        require(isIdentityIdShape(challenge.requesterIdentityId))
        require(isIdentityIdShape(challenge.expectedResponderIdentityId))
        val nonce = Base64.decode(challenge.nonceBase64, Base64.URL_SAFE or Base64.NO_WRAP)
        require(nonce.size == NONCE_BYTES)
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
