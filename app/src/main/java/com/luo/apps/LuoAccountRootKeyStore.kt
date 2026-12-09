package com.luo.apps

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyInfo
import android.security.keystore.KeyProperties
import android.util.Base64
import java.nio.ByteBuffer
import java.math.BigInteger
import java.security.KeyFactory
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.Signature
import java.security.spec.ECGenParameterSpec

/**
 * Local genesis Account Root signing-key prototype.
 *
 * The root private key is generated and retained by Android Keystore. It is
 * deliberately separate from the per-device signing key. This store does not
 * implement backup, recovery, root rotation, device enrollment, or wire trust.
 */
internal object LuoAccountRootKeyStore {
    const val SIGNATURE_PROFILE = "ECDSA_SECP256R1_SHA256"

    private const val KEY_ALIAS = "luo.mail.account-root.p256.v1"
    private const val KEYSTORE_PROVIDER = "AndroidKeyStore"
    private const val SIGNING_DOMAIN = "LUO-ACCOUNT-ROOT-SIGNATURE-v1"
    private const val MAX_STATEMENT_BYTES = 16 * 1024
    private const val MIN_SIGNATURE_BYTES = 8
    private const val MAX_SIGNATURE_BYTES = 72
    private val P256_ORDER = BigInteger("FFFFFFFF00000000FFFFFFFFFFFFFFFFBCE6FAADA7179E84F3B9CAC2FC632551", 16)
    private val P256_HALF_ORDER = P256_ORDER.shiftRight(1)

    data class AccountRootIdentity(
        val accountId: String,
        val fingerprint: String,
        val publicKeyBase64: String,
        val hardwareBacked: Boolean?
    )

    /** Explicit first-account action. It never replaces an existing root key. */
    @Synchronized
    fun createGenesisRoot(): AccountRootIdentity {
        val keyStore = loadKeyStore()
        check(!keyStore.containsAlias(KEY_ALIAS)) {
            "A genesis Account Root already exists; load it instead of replacing it"
        }

        val generator = KeyPairGenerator.getInstance(
            KeyProperties.KEY_ALGORITHM_EC,
            KEYSTORE_PROVIDER
        )
        generator.initialize(
            KeyGenParameterSpec.Builder(
                KEY_ALIAS,
                KeyProperties.PURPOSE_SIGN or KeyProperties.PURPOSE_VERIFY
            )
                .setAlgorithmParameterSpec(ECGenParameterSpec("secp256r1"))
                .setKeySize(256)
                .setDigests(KeyProperties.DIGEST_SHA256)
                .setUserAuthenticationRequired(false)
                .build()
        )
        generator.generateKeyPair()

        return loadGenesisRoot()
            ?: throw IllegalStateException("Android Keystore did not retain the genesis Account Root")
    }

    /** Returns null only when no root has ever been created under this alias. */
    @Synchronized
    fun loadGenesisRoot(): AccountRootIdentity? {
        val keyStore = loadKeyStore()
        if (!keyStore.containsAlias(KEY_ALIAS)) return null
        val entry = keyStore.getEntry(KEY_ALIAS, null) as? KeyStore.PrivateKeyEntry
            ?: throw IllegalStateException("Genesis Account Root entry is unavailable; refusing regeneration")
        val encodedPublicKey = entry.certificate.publicKey.encoded
            ?: throw IllegalStateException("Genesis Account Root public key is unavailable")
        val validated = LuoDevicePublicKeyBinding.parseP256Spki(encodedPublicKey)
        check(validated.publicKey.algorithm == KeyProperties.KEY_ALGORITHM_EC)
        return AccountRootIdentity(
            accountId = LuoAccountIdentity.deriveAccountId(encodedPublicKey),
            fingerprint = LuoAccountIdentity.fingerprint(encodedPublicKey),
            publicKeyBase64 = Base64.encodeToString(encodedPublicKey, Base64.NO_WRAP),
            hardwareBacked = try {
                KeyFactory.getInstance(KeyProperties.KEY_ALGORITHM_EC, KEYSTORE_PROVIDER)
                    .getKeySpec(entry.privateKey, KeyInfo::class.java)
                    .isInsideSecureHardware
            } catch (_: Exception) {
                null
            }
        )
    }

    /** Signs only when the caller's expected account ID matches the stored root. */
    @Synchronized
    fun signRootStatement(expectedAccountId: String, statement: ByteArray): ByteArray {
        require(statement.isNotEmpty() && statement.size <= MAX_STATEMENT_BYTES) {
            "Account Root statement is outside the supported bounds"
        }
        val identity = loadGenesisRoot()
            ?: throw IllegalStateException("Genesis Account Root has not been created")
        require(identity.accountId == expectedAccountId) {
            "Expected account ID does not match the stored genesis Account Root"
        }
        val entry = loadKeyStore().getEntry(KEY_ALIAS, null) as? KeyStore.PrivateKeyEntry
            ?: throw IllegalStateException("Genesis Account Root private key is unavailable")
        return Signature.getInstance("SHA256withECDSA").run {
            initSign(entry.privateKey)
            update(canonicalSignedMessage(identity.accountId, statement))
            sign()
        }
    }

    /**
     * Authorizes exact trust-snapshot bytes with the local genesis root.
     *
     * This is valid only while the genesis root is still the active account root.
     * After a root rotation, callers must obtain authorization from the separately
     * authenticated active-root history; this method intentionally does not guess.
     */
    @Synchronized
    fun signGenesisRootTrustSnapshotAuthorization(
        expectedAccountId: String,
        exactSnapshot: ByteArray
    ): ByteArray {
        require(exactSnapshot.isNotEmpty() && exactSnapshot.size <= MAX_STATEMENT_BYTES) {
            "Trust snapshot is outside the supported bounds"
        }
        val identity = loadGenesisRoot()
            ?: throw IllegalStateException("Genesis Account Root has not been created")
        require(identity.accountId == expectedAccountId) {
            "Expected account ID does not match the stored genesis Account Root"
        }
        val entry = loadKeyStore().getEntry(KEY_ALIAS, null) as? KeyStore.PrivateKeyEntry
            ?: throw IllegalStateException("Genesis Account Root private key is unavailable")
        val transcript = canonicalTrustSnapshotAuthorizationMessage(identity.accountId, exactSnapshot)
        val signature = Signature.getInstance("SHA256withECDSA").run {
            initSign(entry.privateKey)
            update(transcript)
            sign()
        }
        return normalizeP256LowSDer(signature)
    }

    private fun canonicalTrustSnapshotAuthorizationMessage(
        accountId: String,
        exactSnapshot: ByteArray
    ): ByteArray {
        val domain = "LUO-TRUST-SNAPSHOT-ROOT-AUTH-v1".toByteArray(Charsets.US_ASCII)
        val account = accountId.toByteArray(Charsets.US_ASCII)
        return ByteBuffer.allocate(domain.size + 1 + 4 + account.size + 4 + exactSnapshot.size)
            .put(domain)
            .put(0)
            .putInt(account.size)
            .put(account)
            .putInt(exactSnapshot.size)
            .put(exactSnapshot)
            .array()
    }

    private fun normalizeP256LowSDer(encoded: ByteArray): ByteArray {
        require(encoded.size in MIN_SIGNATURE_BYTES..MAX_SIGNATURE_BYTES && encoded[0] == 0x30.toByte()) {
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

    fun verifyRootStatement(
        genesisRootPublicKeySpki: ByteArray,
        statement: ByteArray,
        signatureBytes: ByteArray
    ): Boolean {
        if (statement.isEmpty() || statement.size > MAX_STATEMENT_BYTES ||
            signatureBytes.size !in MIN_SIGNATURE_BYTES..MAX_SIGNATURE_BYTES
        ) return false
        return try {
            val publicKey = LuoDevicePublicKeyBinding.parseP256Spki(genesisRootPublicKeySpki).publicKey
            val accountId = LuoAccountIdentity.deriveAccountId(genesisRootPublicKeySpki)
            Signature.getInstance("SHA256withECDSA").run {
                initVerify(publicKey)
                update(canonicalSignedMessage(accountId, statement))
                verify(signatureBytes)
            }
        } catch (_: Exception) {
            false
        }
    }

    private fun canonicalSignedMessage(accountId: String, statement: ByteArray): ByteArray {
        val domain = SIGNING_DOMAIN.toByteArray(Charsets.UTF_8)
        val account = accountId.toByteArray(Charsets.UTF_8)
        return ByteBuffer.allocate(domain.size + 1 + 4 + account.size + 4 + statement.size)
            .put(domain)
            .put(0)
            .putInt(account.size)
            .put(account)
            .putInt(statement.size)
            .put(statement)
            .array()
    }

    private fun loadKeyStore(): KeyStore =
        KeyStore.getInstance(KEYSTORE_PROVIDER).apply { load(null) }
}
