package com.luo.apps

import android.content.Context
import android.net.Uri
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import org.json.JSONObject
import java.nio.charset.StandardCharsets
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey

internal data class LuoAgentConfig(
    val baseUrl: String,
    val hostToken: String,
    val apiKey: String
)

internal object LuoAgentSecrets {
    private const val PREFS = "luo_agent_secure_settings"
    private const val PAYLOAD = "encrypted_config_v1"
    private const val ALIAS = "com.luo.apps.agent.config.aes.v1"

    @Synchronized
    fun save(context: Context, baseUrl: String, hostToken: String, apiKey: String): Boolean = runCatching {
        val cleanUrl = baseUrl.trim().trimEnd('/')
        val uri = Uri.parse(cleanUrl)
        require(uri.scheme == "https" && !uri.host.isNullOrBlank() && uri.userInfo == null) {
            "Agent Host must use a valid HTTPS URL."
        }
        require(hostToken.length >= 32) { "Host token must contain at least 32 characters." }
        require(apiKey.length in 16..512 && !apiKey.any(Char::isWhitespace)) { "Anthropic API key is invalid." }

        val plain = JSONObject()
            .put("baseUrl", cleanUrl)
            .put("hostToken", hostToken)
            .put("apiKey", apiKey)
            .toString()
            .toByteArray(StandardCharsets.UTF_8)

        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, getKey())
        val iv = cipher.iv
        val encrypted = cipher.doFinal(plain)
        val packed = byteArrayOf(iv.size.toByte()) + iv + encrypted
        val encoded = Base64.encodeToString(packed, Base64.NO_WRAP)
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putString(PAYLOAD, encoded).commit()
    }.getOrDefault(false)

    @Synchronized
    fun load(context: Context): LuoAgentConfig? = runCatching {
        val encoded = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(PAYLOAD, null)
            ?: return null
        val packed = Base64.decode(encoded, Base64.NO_WRAP)
        require(packed.size > 13)
        val ivSize = packed[0].toInt() and 0xff
        require(ivSize in 12..16 && packed.size > 1 + ivSize)
        val iv = packed.copyOfRange(1, 1 + ivSize)
        val encrypted = packed.copyOfRange(1 + ivSize, packed.size)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, getKey(), javax.crypto.spec.GCMParameterSpec(128, iv))
        val json = JSONObject(String(cipher.doFinal(encrypted), StandardCharsets.UTF_8))
        LuoAgentConfig(
            baseUrl = json.getString("baseUrl"),
            hostToken = json.getString("hostToken"),
            apiKey = json.getString("apiKey")
        )
    }.getOrNull()

    @Synchronized
    fun clear(context: Context) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().remove(PAYLOAD).apply()
    }

    private fun getKey(): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        val existing = store.getKey(ALIAS, null) as? SecretKey
        if (existing != null) return existing

        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        generator.init(
            KeyGenParameterSpec.Builder(
                ALIAS,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
            )
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setRandomizedEncryptionRequired(true)
                .build()
        )
        return generator.generateKey()
    }
}
