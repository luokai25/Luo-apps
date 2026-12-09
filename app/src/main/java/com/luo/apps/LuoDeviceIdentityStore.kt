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
import java.math.BigInteger
import java.nio.ByteBuffer
import java.nio.ByteOrder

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
    private const val ACCOUNT_ID_PREFIX = "luo-account:v1:"
    private const val TRUST_SNAPSHOT_DOMAIN = "LUO-TRUST-SNAPSHOT-v1"
    private const val MAX_TRUST_SNAPSHOT_BYTES = 16 * 1024
    private val P256_ORDER = BigInteger("FFFFFFFF00000000FFFFFFFFFFFFFFFFBCE6FAADA7179E84F3B9CAC2FC632551", 16)
    private val P256_HALF_ORDER = P256_ORDER.shiftRight(1)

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
        return describeIdentity(entry)
    }

    /** Loads an enrolled identity without creating or replacing a missing key. */
    @Synchronized
    fun loadExisting(): DeviceIdentity? {
        val keyStore = loadKeyStore()
        if (!keyStore.containsAlias(KEY_ALIAS)) return null
        val entry = keyStore.getEntry(KEY_ALIAS, null) as? KeyStore.PrivateKeyEntry
            ?: throw IllegalStateException("Device identity entry is unavailable; refusing regeneration")
        return describeIdentity(entry)
    }

    private fun describeIdentity(entry: KeyStore.PrivateKeyEntry): DeviceIdentity {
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

    /**
     * Signs exact deterministic-CBOR trust snapshot bytes using this device's
     * non-exportable identity key. The transcript matches the Rust verifier.
     */
    @Synchronized
    fun signTrustSnapshot(accountDigest: ByteArray, exactSnapshot: ByteArray): ByteArray {
        require(accountDigest.size == 32) { "Account digest must contain exactly 32 bytes" }
        require(exactSnapshot.isNotEmpty() && exactSnapshot.size <= MAX_TRUST_SNAPSHOT_BYTES) {
            "Trust snapshot is outside the supported bounds"
        }
        val entry = loadKeyStore().getEntry(KEY_ALIAS, null) as? KeyStore.PrivateKeyEntry
            ?: throw IllegalStateException("Luo device identity has not been created")
        val transcript = canonicalTrustSnapshotMessage(accountDigest, exactSnapshot)
        val der = Signature.getInstance("SHA256withECDSA").run {
            initSign(entry.privateKey)
            update(transcript)
            sign()
        }
        return normalizeP256LowSDer(der)
    }

    private fun canonicalTrustSnapshotMessage(accountDigest: ByteArray, exactSnapshot: ByteArray): ByteArray {
        val domain = TRUST_SNAPSHOT_DOMAIN.toByteArray(Charsets.US_ASCII)
        val account = (ACCOUNT_ID_PREFIX + accountDigest.toHex()).toByteArray(Charsets.US_ASCII)
        return ByteBuffer.allocate(domain.size + 1 + 4 + account.size + 4 + exactSnapshot.size)
            .order(ByteOrder.BIG_ENDIAN)
            .put(domain)
            .put(0)
            .putInt(account.size)
            .put(account)
            .putInt(exactSnapshot.size)
            .put(exactSnapshot)
            .array()
    }

    /** Strict DER parse + low-S normalization; malformed provider output fails closed. */
    private fun normalizeP256LowSDer(encoded: ByteArray): ByteArray {
        require(encoded.size in 8..72 && encoded[0] == 0x30.toByte()) {
            "Android Keystore returned an invalid ECDSA DER sequence"
        }
        var offset = 1
        val sequenceLength = encoded[offset++].toInt() and 0xff
        require(sequenceLength < 0x80 && sequenceLength == encoded.size - offset) {
            "ECDSA DER sequence length is not canonical"
        }
        fun readInteger(): BigInteger {
            require(offset + 2 <= encoded.size && encoded[offset++].toInt() == 0x02) {
                "ECDSA DER integer tag is invalid"
            }
            val length = encoded[offset++].toInt() and 0xff
            require(length in 1..33 && offset + length <= encoded.size) {
                "ECDSA DER integer length is invalid"
            }
            val bytes = encoded.copyOfRange(offset, offset + length)
            offset += length
            require((bytes[0].toInt() and 0x80) == 0) { "ECDSA DER integer must be positive" }
            require(!(bytes.size > 1 && bytes[0] == 0.toByte() && (bytes[1].toInt() and 0x80) == 0)) {
                "ECDSA DER integer has redundant leading zero"
            }
            return BigInteger(1, bytes)
        }
        val r = readInteger()
        val parsedS = readInteger()
        require(offset == encoded.size) { "ECDSA DER signature has trailing bytes" }
        require(r.signum() > 0 && r < P256_ORDER && parsedS.signum() > 0 && parsedS < P256_ORDER) {
            "ECDSA signature scalar is outside the P-256 range"
        }
        val s = if (parsedS > P256_HALF_ORDER) P256_ORDER.subtract(parsedS) else parsedS
        fun derInteger(value: BigInteger): ByteArray {
            val raw = value.toByteArray()
            return byteArrayOf(0x02, raw.size.toByte()) + raw
        }
        val body = derInteger(r) + derInteger(s)
        require(body.size < 0x80) { "ECDSA DER signature length is unsupported" }
        return byteArrayOf(0x30, body.size.toByte()) + body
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
