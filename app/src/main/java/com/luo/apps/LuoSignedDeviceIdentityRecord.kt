package com.luo.apps

import java.util.Base64
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.nio.charset.StandardCharsets
import java.security.KeyFactory
import java.security.MessageDigest
import java.security.PublicKey
import java.security.AlgorithmParameters
import java.security.interfaces.ECPublicKey
import java.security.spec.ECGenParameterSpec
import java.security.spec.ECFieldFp
import java.security.spec.X509EncodedKeySpec

/**
 * Versioned, self-signed device identity statement.
 *
 * A valid signature proves possession of the corresponding private key only.
 * Callers must still establish trust by fingerprint verification or an
 * authenticated account/device-enrollment chain.
 */
internal object LuoSignedDeviceIdentityRecord {
    private const val VERSION = 1
    private const val DOMAIN = "LUO-DEVICE-IDENTITY"
    private const val MAX_LIFETIME_MS = 7L * 24 * 60 * 60 * 1000
    private const val FUTURE_SKEW_MS = 5L * 60 * 1000
    private const val MAX_PUBLIC_KEY_BYTES = 1024
    private const val MAX_SIGNATURE_BYTES = 256

    data class Record(
        val version: Int,
        val identityId: String,
        val publicKeyBase64: String,
        val issuedAtEpochMs: Long,
        val expiresAtEpochMs: Long,
        val signatureBase64: String
    )

    fun create(nowEpochMs: Long = System.currentTimeMillis()): Record {
        require(nowEpochMs > 0L)
        val identity = LuoDeviceIdentityStore.getOrCreate()
        val unsigned = Record(
            version = VERSION,
            identityId = identity.identityId,
            publicKeyBase64 = identity.publicKeyBase64,
            issuedAtEpochMs = nowEpochMs,
            expiresAtEpochMs = Math.addExact(nowEpochMs, MAX_LIFETIME_MS),
            signatureBase64 = ""
        )
        val signature = LuoDeviceIdentityStore.signChallenge(canonicalBytes(unsigned))
        return unsigned.copy(signatureBase64 = Base64.getEncoder().encodeToString(signature))
    }

    fun verify(record: Record, nowEpochMs: Long = System.currentTimeMillis()): Boolean {
        if (record.version != VERSION || nowEpochMs <= 0L) return false
        if (!hasValidIdentityIdShape(record.identityId)) return false
        if (!hasBoundedEncodedFields(record.publicKeyBase64, record.signatureBase64)) return false
        if (!isTimeValid(record.issuedAtEpochMs, record.expiresAtEpochMs, nowEpochMs)) return false

        return try {
            val publicBytes = decodeCanonicalBase64(record.publicKeyBase64) ?: return false
            val signatureBytes = decodeCanonicalBase64(record.signatureBase64) ?: return false
            if (publicBytes.isEmpty() || publicBytes.size > MAX_PUBLIC_KEY_BYTES) return false
            if (signatureBytes.isEmpty() || signatureBytes.size > MAX_SIGNATURE_BYTES) return false
            val expectedId = "luo1:" + MessageDigest.getInstance("SHA-256")
                .digest(publicBytes).joinToString("") { "%02x".format(it.toInt() and 0xff) }
            if (record.identityId != expectedId) return false

            val publicKey: PublicKey = KeyFactory.getInstance("EC")
                .generatePublic(X509EncodedKeySpec(publicBytes))
            if (!isP256PublicKey(publicKey)) return false
            LuoDeviceIdentityStore.verifyChallenge(canonicalBytes(record), signatureBytes, publicKey)
        } catch (_: Exception) {
            false
        }
    }

    /**
     * Device identity v1 is specifically P-256. Accepting arbitrary EC curves here
     * would silently widen the protocol profile beyond the curve used by Android Keystore.
     */
    private fun isP256PublicKey(publicKey: PublicKey): Boolean {
        val actual = (publicKey as? ECPublicKey)?.params ?: return false
        return try {
            val parameters = AlgorithmParameters.getInstance("EC").apply {
                init(ECGenParameterSpec("secp256r1"))
            }.getParameterSpec(java.security.spec.ECParameterSpec::class.java)
            val actualField = actual.curve.field as? ECFieldFp ?: return false
            val expectedField = parameters.curve.field as? ECFieldFp ?: return false
            actualField.p == expectedField.p &&
                actual.curve.a == parameters.curve.a &&
                actual.curve.b == parameters.curve.b &&
                actual.generator == parameters.generator &&
                actual.order == parameters.order &&
                actual.cofactor == parameters.cofactor
        } catch (_: Exception) {
            false
        }
    }

    private fun decodeCanonicalBase64(value: String): ByteArray? {
        if (value.isEmpty() || value.length > 4096) return null
        return try {
            val decoded = Base64.getDecoder().decode(value)
            if (Base64.getEncoder().encodeToString(decoded) == value) decoded else null
        } catch (_: IllegalArgumentException) {
            null
        }
    }

    internal fun isTimeValid(issuedAt: Long, expiresAt: Long, now: Long): Boolean {
        if (now <= 0L || issuedAt <= 0L || expiresAt <= issuedAt) return false
        if (expiresAt - issuedAt > MAX_LIFETIME_MS || expiresAt <= now) return false
        // Subtract only after ordering is established; avoids now + skew overflow.
        return issuedAt <= now || issuedAt - now <= FUTURE_SKEW_MS
    }

    internal fun hasBoundedEncodedFields(publicKeyBase64: String, signatureBase64: String): Boolean =
        publicKeyBase64.length in 1..2048 && signatureBase64.length in 1..512

    private fun hasValidIdentityIdShape(identityId: String): Boolean =
        identityId.length == 69 &&
            identityId.startsWith("luo1:") &&
            identityId.substring(5).all { it in '0'..'9' || it in 'a'..'f' }

    /** Stable binary encoding: domain separator + fixed-width integers + length-prefixed UTF-8. */
    internal fun canonicalBytes(record: Record): ByteArray {
        val domain = DOMAIN.toByteArray(StandardCharsets.UTF_8)
        val identity = record.identityId.toByteArray(StandardCharsets.UTF_8)
        val publicKey = record.publicKeyBase64.toByteArray(StandardCharsets.UTF_8)
        require(identity.size in 1..128)
        require(publicKey.size in 1..2048)
        return ByteArrayOutputStream().use { buffer ->
            DataOutputStream(buffer).use { out ->
                out.writeInt(domain.size)
                out.write(domain)
                out.writeInt(record.version)
                out.writeInt(identity.size)
                out.write(identity)
                out.writeInt(publicKey.size)
                out.write(publicKey)
                out.writeLong(record.issuedAtEpochMs)
                out.writeLong(record.expiresAtEpochMs)
            }
            buffer.toByteArray()
        }
    }
}
