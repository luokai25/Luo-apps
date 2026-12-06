package com.luo.apps

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey

object VaultKeyStore {
    private const val ALIAS = "luo_vault_aes"

    @Synchronized
    fun getOrCreate(): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        val aliasExists = store.containsAlias(ALIAS)
        val existing = runCatching { store.getKey(ALIAS, null) as? SecretKey }.getOrNull()
        if (existing != null) {
            if (isUsable(existing)) return existing
            // Never replace an invalidated key during normal Vault access: doing so would
            // silently strand every file encrypted with the original key.
            throw IllegalStateException(
                "The Vault security key is unavailable. Restore an encrypted Vault backup to recover your files."
            )
        }
        if (aliasExists) {
            throw IllegalStateException(
                "The Vault security key exists but cannot be accessed. Restore an encrypted Vault backup to continue."
            )
        }
        return generateKey()
    }

    /** True only when the current device key can still decrypt existing Vault records. */
    @Synchronized
    fun hasUsableKeyForRecoveryRestore(): Boolean {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        val existing = runCatching { store.getKey(ALIAS, null) as? SecretKey }.getOrNull()
        return existing != null && isUsable(existing)
    }

    /**
     * Called only after a recovery archive has been fully decrypted and validated.
     * Keep a working key; replace an unusable one only as part of explicit recovery.
     */
    @Synchronized
    fun getOrCreateForRecoveryRestore(): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        val existing = runCatching { store.getKey(ALIAS, null) as? SecretKey }.getOrNull()
        if (existing != null && isUsable(existing)) return existing
        if (store.containsAlias(ALIAS)) {
            store.deleteEntry(ALIAS)
            check(!store.containsAlias(ALIAS)) { "Couldn't replace the unavailable Vault key during recovery." }
        }
        return generateKey()
    }

    private fun isUsable(key: SecretKey): Boolean = runCatching {
        Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.ENCRYPT_MODE, key) }
    }.isSuccess

    private fun generateKey(): SecretKey {
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        generator.init(
            KeyGenParameterSpec.Builder(
                ALIAS,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
            ).setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build()
        )
        return generator.generateKey()
    }
}
