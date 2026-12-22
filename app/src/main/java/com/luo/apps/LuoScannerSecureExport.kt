package com.luo.apps

import java.nio.ByteBuffer
import java.security.SecureRandom
import javax.crypto.AEADBadTagException
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/**
 * Portable password-protected Luo export container.
 * Format: 8-byte magic, 16-byte salt, 12-byte nonce, AES-256-GCM ciphertext + tag.
 */
internal object LuoScannerSecureExport {
    private val magic = "LUOSECU1".toByteArray(Charsets.US_ASCII)
    private const val SALT_BYTES = 16
    private const val NONCE_BYTES = 12
    private const val KEY_BITS = 256
    private const val ITERATIONS = 240_000

    fun encrypt(plain: ByteArray, password: CharArray, random: SecureRandom = SecureRandom()): ByteArray {
        require(password.size >= 10) { "Use a password with at least 10 characters." }
        val salt = ByteArray(SALT_BYTES).also(random::nextBytes)
        val nonce = ByteArray(NONCE_BYTES).also(random::nextBytes)
        val key = derive(password, salt)
        return try {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.ENCRYPT_MODE, key, GCMParameterSpec(128, nonce))
            cipher.updateAAD(magic)
            val encrypted = cipher.doFinal(plain)
            ByteBuffer.allocate(magic.size + salt.size + nonce.size + encrypted.size)
                .put(magic).put(salt).put(nonce).put(encrypted).array()
        } finally {
            key.encoded?.fill(0)
            password.fill('\u0000')
        }
    }

    fun decrypt(container: ByteArray, password: CharArray): ByteArray {
        require(container.size >= magic.size + SALT_BYTES + NONCE_BYTES + 16) { "Invalid or incomplete Luo secure export." }
        val buffer = ByteBuffer.wrap(container)
        val header = ByteArray(magic.size).also(buffer::get)
        require(header.contentEquals(magic)) { "This is not a supported Luo secure export." }
        val salt = ByteArray(SALT_BYTES).also(buffer::get)
        val nonce = ByteArray(NONCE_BYTES).also(buffer::get)
        val encrypted = ByteArray(buffer.remaining()).also(buffer::get)
        val key = derive(password, salt)
        return try {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, nonce))
            cipher.updateAAD(magic)
            cipher.doFinal(encrypted)
        } catch (error: AEADBadTagException) {
            throw SecurityException("Incorrect password or the secure export was modified.", error)
        } finally {
            key.encoded?.fill(0)
            password.fill('\u0000')
        }
    }

    private fun derive(password: CharArray, salt: ByteArray): SecretKeySpec {
        val spec = PBEKeySpec(password, salt, ITERATIONS, KEY_BITS)
        return try {
            val encoded = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
            try { SecretKeySpec(encoded, "AES") } finally { encoded.fill(0) }
        } finally {
            spec.clearPassword()
        }
    }
}

