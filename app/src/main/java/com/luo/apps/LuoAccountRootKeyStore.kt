package com.luo.apps

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyInfo
import android.security.keystore.KeyProperties
import android.util.Base64
import java.nio.ByteBuffer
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
