package com.luo.apps

import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.security.Signature
import java.util.Base64

/**
 * Narrow shared device-identity boundary for Luo-to-Luo protocols.
 *
 * Luo Mail and Luo Share use the same non-exportable Android Keystore device key.
 * This adapter does not enroll or trust peers; callers must verify the account/device
 * trust state and bind the supplied transcript to a fresh authenticated session.
 */
internal object LuoPeerIdentity {
    private const val SHARE_PROOF_DOMAIN = "LUO-SHARE-DEVICE-PROOF-V1"
    private const val MAX_TRANSCRIPT_BYTES = 4000
    private const val MAX_SIGNATURE_BYTES = 72

    data class Snapshot(
        val deviceId: String,
        val publicKeySpkiBase64: String,
        val fingerprintHex: String,
        val hardwareBacked: Boolean?
    )

    fun loadOrCreate(): Snapshot {
        val identity = LuoDeviceIdentityStore.getOrCreate()
        return Snapshot(
            deviceId = identity.identityId,
            publicKeySpkiBase64 = identity.publicKeyBase64,
            fingerprintHex = identity.identityId.removePrefix("luo1:"),
            hardwareBacked = identity.hardwareBacked
        )
    }

    /**
     * Signs a domain-separated Luo Share transcript with the existing Luo Mail
     * device key. The private key never leaves Android Keystore.
     */
    fun signShareSessionTranscript(transcript: ByteArray): ByteArray {
        require(transcript.isNotEmpty() && transcript.size <= MAX_TRANSCRIPT_BYTES) {
            "Share transcript is outside the supported bounds"
        }
        return LuoDeviceIdentityStore.signChallenge(canonicalShareTranscript(transcript))
    }

    /**
     * Verifies a Share proof against a strictly bound P-256 device identity.
     * This proves key possession only; it does not prove account enrollment.
     */
    fun verifyShareSessionTranscript(
        deviceId: String,
        publicKeySpkiBase64: String,
        transcript: ByteArray,
        signature: ByteArray
    ): Boolean {
        if (transcript.isEmpty() || transcript.size > MAX_TRANSCRIPT_BYTES) return false
        if (signature.size !in 8..MAX_SIGNATURE_BYTES) return false
        return try {
            val encodedKey = Base64.getDecoder().decode(publicKeySpkiBase64)
            if (Base64.getEncoder().encodeToString(encodedKey) != publicKeySpkiBase64) return false
            val validated = LuoDevicePublicKeyBinding.parseP256Spki(encodedKey)
            val expectedId = "luo1:" + validated.spkiSha256.joinToString("") { "%02x".format(it) }
            if (deviceId != expectedId) return false
            Signature.getInstance("SHA256withECDSA").run {
                initVerify(validated.publicKey)
                update(canonicalShareTranscript(transcript))
                verify(signature)
            }
        } catch (_: Exception) {
            false
        }
    }

    private fun canonicalShareTranscript(transcript: ByteArray): ByteArray {
        val domain = SHARE_PROOF_DOMAIN.toByteArray(StandardCharsets.US_ASCII)
        return ByteArrayOutputStream(domain.size + transcript.size + 8).use { bytes ->
            DataOutputStream(bytes).use { output ->
                output.writeInt(domain.size)
                output.write(domain)
                output.writeInt(transcript.size)
                output.write(transcript)
            }
            bytes.toByteArray()
        }
    }
}
