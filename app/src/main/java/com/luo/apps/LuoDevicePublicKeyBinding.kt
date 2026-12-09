package com.luo.apps

import java.security.AlgorithmParameters
import java.security.KeyFactory
import java.security.MessageDigest
import java.security.interfaces.ECPublicKey
import java.security.spec.ECGenParameterSpec
import java.security.spec.ECParameterSpec
import java.security.spec.X509EncodedKeySpec

/**
 * Validates the DER SubjectPublicKeyInfo used by Luo Mail device identities.
 *
 * Device IDs are SHA-256 over the exact canonical X.509 SubjectPublicKeyInfo
 * bytes. This helper validates that the SPKI decodes as a P-256 EC public key
 * and that the provider's canonical re-encoding is byte-for-byte identical.
 */
internal object LuoDevicePublicKeyBinding {
    private const val MAX_SPKI_BYTES = 512

    data class ValidatedKey(
        val publicKey: ECPublicKey,
        val spkiSha256: ByteArray
    )

    fun parseP256Spki(encodedSpki: ByteArray): ValidatedKey {
        require(encodedSpki.isNotEmpty() && encodedSpki.size <= MAX_SPKI_BYTES) {
            "Device SPKI length is outside the supported bounds"
        }

        val publicKey = try {
            KeyFactory.getInstance("EC")
                .generatePublic(X509EncodedKeySpec(encodedSpki)) as? ECPublicKey
                ?: throw IllegalArgumentException("Device SPKI is not an EC public key")
        } catch (error: IllegalArgumentException) {
            throw error
        } catch (error: Exception) {
            throw IllegalArgumentException("Device SPKI is malformed or unsupported", error)
        }

        val expectedParameters = AlgorithmParameters.getInstance("EC").run {
            init(ECGenParameterSpec("secp256r1"))
            getParameterSpec(ECParameterSpec::class.java)
        }
        require(publicKey.params.matchesP256(expectedParameters)) {
            "Device public key must use NIST P-256"
        }
        require(publicKey.encoded.contentEquals(encodedSpki)) {
            "Device SPKI must use canonical DER encoding"
        }

        return ValidatedKey(
            publicKey = publicKey,
            spkiSha256 = MessageDigest.getInstance("SHA-256").digest(encodedSpki)
        )
    }

    fun validateDeviceId(expectedDeviceId: ByteArray, encodedSpki: ByteArray): ValidatedKey {
        require(expectedDeviceId.size == 32) { "Device ID must contain exactly 32 bytes" }
        val validated = parseP256Spki(encodedSpki)
        require(MessageDigest.isEqual(expectedDeviceId, validated.spkiSha256)) {
            "Device ID does not match the SHA-256 digest of its SPKI"
        }
        return validated
    }

    private fun java.security.spec.ECParameterSpec.matchesP256(expected: ECParameterSpec): Boolean {
        val actualField = curve.field as? java.security.spec.ECFieldFp ?: return false
        val expectedField = expected.curve.field as? java.security.spec.ECFieldFp ?: return false
        return actualField.p == expectedField.p &&
            curve.a == expected.curve.a &&
            curve.b == expected.curve.b &&
            generator == expected.generator &&
            order == expected.order &&
            cofactor == expected.cofactor
    }
}
