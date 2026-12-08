package com.luo.apps

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.AtomicFile
import android.util.Base64
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.IOException
import java.security.GeneralSecurityException
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Device-local, authenticated replay ledger for completed possession challenges.
 *
 * A challenge is recorded only after its response verifies. Calls are serialized so
 * two concurrent verifications cannot both consume the same challenge. Corruption or
 * key invalidation fails closed; callers must not treat storage errors as "unused".
 */
internal object LuoDeviceChallengeReplayStore {
    private const val KEY_ALIAS = "luo.mail.challenge.replay.aes256.v1"
    private const val FILE_NAME = "challenge-replay.enc"
    private const val MAGIC = 0x4C435231 // LCR1
    private const val VERSION = 1
    private const val MAX_ENTRIES = 10_000
    private const val MAX_FILE_BYTES = 512 * 1024
    private val aad = "luo-mail-challenge-replay:v1".toByteArray(Charsets.UTF_8)

    @Synchronized
    @Throws(IOException::class, GeneralSecurityException::class)
    fun consumeOnce(context: Context, challengeId: String, expiresAtEpochMs: Long, nowEpochMs: Long): Boolean {
        require(challengeId.length in 16..64)
        require(expiresAtEpochMs > nowEpochMs && nowEpochMs > 0L)

        val file = ledgerFile(context)
        val entries = if (file.exists()) readEntries(file) else mutableMapOf()
        entries.entries.removeAll { it.value <= nowEpochMs }
        if (entries.containsKey(challengeId)) return false
        if (entries.size >= MAX_ENTRIES) {
            // Never evict a still-live challenge: doing so would re-open replay.
            throw IOException("Challenge replay ledger is full")
        }
        entries[challengeId] = expiresAtEpochMs
        writeEntries(file, entries)
        return true
    }

    private fun ledgerFile(context: Context): File =
        File(File(context.noBackupFilesDir, "luo_mail"), FILE_NAME)

    private fun readEntries(file: File): MutableMap<String, Long> {
        if (file.length() !in 30..MAX_FILE_BYTES.toLong()) {
            throw IOException("Invalid challenge replay ledger size")
        }
        val envelope = file.readBytes()
        val input = DataInputStream(ByteArrayInputStream(envelope))
        val magic = input.readInt()
        val version = input.readUnsignedByte()
        val ivLength = input.readUnsignedByte()
        if (magic != MAGIC || version != VERSION || ivLength != 12) {
            throw IOException("Unsupported challenge replay ledger format")
        }
        val iv = ByteArray(ivLength)
        input.readFully(iv)
        val ciphertext = input.readBytes()
        if (ciphertext.size < 16) throw IOException("Truncated challenge replay ledger")
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, getOrCreateKey(), GCMParameterSpec(128, iv))
        cipher.updateAAD(aad)
        val plaintext = cipher.doFinal(ciphertext)
        val data = DataInputStream(ByteArrayInputStream(plaintext))
        val count = data.readInt()
        if (count !in 0..MAX_ENTRIES) throw IOException("Invalid replay ledger entry count")
        val entries = LinkedHashMap<String, Long>(count)
        repeat(count) {
            val length = data.readUnsignedShort()
            if (length !in 16..64) throw IOException("Invalid replay challenge ID length")
            val idBytes = ByteArray(length)
            data.readFully(idBytes)
            val id = String(idBytes, Charsets.US_ASCII)
            val expiry = data.readLong()
            if (id.any { it.code !in 0x21..0x7e } || expiry <= 0L || entries.put(id, expiry) != null) {
                throw IOException("Invalid replay ledger entry")
            }
        }
        if (data.available() != 0) throw IOException("Unexpected replay ledger trailing data")
        return entries
    }

    private fun writeEntries(file: File, entries: Map<String, Long>) {
        val plaintext = ByteArrayOutputStream().use { bytes ->
            DataOutputStream(bytes).use { output ->
                output.writeInt(entries.size)
                entries.forEach { (id, expiry) ->
                    val idBytes = id.toByteArray(Charsets.US_ASCII)
                    require(idBytes.size in 16..64)
                    output.writeShort(idBytes.size)
                    output.write(idBytes)
                    output.writeLong(expiry)
                }
            }
            bytes.toByteArray()
        }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, getOrCreateKey())
        cipher.updateAAD(aad)
        val encrypted = cipher.doFinal(plaintext)
        val envelope = ByteArrayOutputStream().use { bytes ->
            DataOutputStream(bytes).use { output ->
                output.writeInt(MAGIC)
                output.writeByte(VERSION)
                output.writeByte(cipher.iv.size)
                output.write(cipher.iv)
                output.write(encrypted)
            }
            bytes.toByteArray()
        }
        if (envelope.size > MAX_FILE_BYTES) throw IOException("Challenge replay ledger exceeds storage limit")
        val parent = file.parentFile ?: throw IOException("Replay ledger directory unavailable")
        if (!parent.exists() && !parent.mkdirs()) throw IOException("Cannot create replay ledger directory")
        val atomic = AtomicFile(file)
        var stream: java.io.FileOutputStream? = null
        try {
            stream = atomic.startWrite()
            stream.write(envelope)
            stream.flush()
            atomic.finishWrite(stream)
            stream = null
        } catch (error: Exception) {
            if (stream != null) atomic.failWrite(stream)
            throw error
        }
    }

    private fun getOrCreateKey(): SecretKey {
        val keyStore = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (keyStore.getKey(KEY_ALIAS, null) as? SecretKey)?.let { return it }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        generator.init(
            KeyGenParameterSpec.Builder(
                KEY_ALIAS,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
            )
                .setKeySize(256)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setRandomizedEncryptionRequired(true)
                .setUserAuthenticationRequired(false)
                .build()
        )
        return generator.generateKey()
    }
}
