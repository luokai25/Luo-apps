package com.luo.apps

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyInfo
import android.security.keystore.KeyProperties
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.KeyFactory
import java.security.KeyStore
import java.security.Signature
import java.security.spec.ECGenParameterSpec
import java.security.MessageDigest

/**
 * First Luo Mail device-identity milestone.
 *
 * The private signing key is generated and retained by Android Keystore. Only the
 * public key and its derived fingerprint/ID are exposed to the application.
 *
 * This is deliberately a device identity primitive, not yet a multi-device Luo
 * account identity, encryption key agreement, or a complete authentication protocol.
 */
internal object LuoDeviceIdentityStore {
    private const val KEY_ALIAS = "luo.mail.device-signing.p256.v1"
    private const val KEYSTORE_PROVIDER = "AndroidKeyStore"
    private const val ID_PREFIX = "luo1:"

    data class DeviceIdentity(
        val identityId: String,
        val fingerprint: String,
        val publicKeyBase64: String,
        val hardwareBacked: Boolean?
    )

    @Synchronized
    fun getOrCreate(): DeviceIdentity {
        val keyStore = loadKeyStore()
        val existing = keyStore.getEntry(KEY_ALIAS, null) as? KeyStore.PrivateKeyEntry
        val entry = existing ?: createKeyPair().let {
            loadKeyStore().getEntry(KEY_ALIAS, null) as? KeyStore.PrivateKeyEntry
                ?: throw IllegalStateException("Android Keystore did not retain the generated identity key")
        }
        val encodedPublicKey = entry.certificate.publicKey.encoded
            ?: throw IllegalStateException("Device identity public key is unavailable")
        val fingerprintBytes = MessageDigest.getInstance("SHA-256").digest(encodedPublicKey)
        val fingerprint = fingerprintBytes.toHex()
        return DeviceIdentity(
            identityId = ID_PREFIX + fingerprint,
            fingerprint = fingerprint.chunked(4).joinToString(" "),
            publicKeyBase64 = android.util.Base64.encodeToString(encodedPublicKey, android.util.Base64.NO_WRAP),
            hardwareBacked = try {
                KeyFactory.getInstance("EC", KEYSTORE_PROVIDER)
                    .getKeySpec(entry.privateKey, KeyInfo::class.java)
                    .isInsideSecureHardware
            } catch (_: Exception) {
                null
            }
        )
    }

    @Synchronized
    fun signChallenge(challenge: ByteArray): ByteArray {
        require(challenge.isNotEmpty()) { "Challenge must not be empty" }
        require(challenge.size <= 4096) { "Challenge exceeds the supported size" }
        val keyStore = loadKeyStore()
        val entry = keyStore.getEntry(KEY_ALIAS, null) as? KeyStore.PrivateKeyEntry
            ?: throw IllegalStateException("Luo device identity has not been created")
        return Signature.getInstance("SHA256withECDSA").run {
            initSign(entry.privateKey)
            update(challenge)
            sign()
        }
    }

    fun verifyChallenge(challenge: ByteArray, signatureBytes: ByteArray, publicKey: java.security.PublicKey): Boolean {
        if (challenge.isEmpty() || challenge.size > 4096 || signatureBytes.isEmpty()) return false
        return try {
            Signature.getInstance("SHA256withECDSA").run {
                initVerify(publicKey)
                update(challenge)
                verify(signatureBytes)
            }
        } catch (_: Exception) {
            false
        }
    }

    private fun loadKeyStore(): KeyStore =
        KeyStore.getInstance(KEYSTORE_PROVIDER).apply { load(null) }

    private fun createKeyPair(): KeyPair {
        val generator = KeyPairGenerator.getInstance(KeyProperties.KEY_ALGORITHM_EC, KEYSTORE_PROVIDER)
        generator.initialize(
            KeyGenParameterSpec.Builder(
                KEY_ALIAS,
                KeyProperties.PURPOSE_SIGN or KeyProperties.PURPOSE_VERIFY
            )
                .setAlgorithmParameterSpec(ECGenParameterSpec("secp256r1"))
                .setDigests(KeyProperties.DIGEST_SHA256)
                .setUserAuthenticationRequired(false)
                .build()
        )
        return generator.generateKeyPair()
    }

    private fun ByteArray.toHex(): String = joinToString("") { byte ->
        "%02x".format(byte.toInt() and 0xff)
    }
}
