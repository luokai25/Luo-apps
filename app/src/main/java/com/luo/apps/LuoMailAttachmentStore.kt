package com.luo.apps

import android.content.Context
import android.net.Uri
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.io.BufferedInputStream
import java.io.ByteArrayInputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.IOException
import java.security.KeyStore
import java.util.UUID
import javax.crypto.Cipher
import javax.crypto.CipherOutputStream
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

internal data class LuoMailAttachment(
    val id: String,
    val fileName: String,
    val mimeType: String,
    val sizeBytes: Long
)

/**
 * Device-local encrypted attachment blobs for Luo Mail drafts.
 *
 * Only generated IDs are used as storage paths. Source content URIs are never
 * persisted because their grants may expire. Each blob uses AES-256-GCM with
 * an attachment-specific AAD value and a fresh random IV.
 */
internal object LuoMailAttachmentStore {
    const val MAX_ATTACHMENT_BYTES = 10L * 1024 * 1024
    const val MAX_ATTACHMENTS_PER_DRAFT = 10
    const val MAX_TOTAL_BYTES_PER_DRAFT = 25L * 1024 * 1024

    private const val KEY_ALIAS = "luo.mail.attachments.aes256.v1"
    private const val MAGIC = 0x4C4D4131 // LMA1
    private const val VERSION = 1
    private const val IV_BYTES = 12
    private const val TAG_BITS = 128
    private const val BUFFER_BYTES = 16 * 1024

    @Synchronized
    fun import(context: Context, source: Uri, displayName: String, mimeType: String): LuoMailAttachment {
        val safeName = displayName.trim().take(255).ifBlank { "attachment" }
        val safeMime = mimeType.trim().take(255).ifBlank { "application/octet-stream" }
        val id = UUID.randomUUID().toString()
        val directory = attachmentDirectory(context)
        if (!directory.exists() && !directory.mkdirs()) throw IOException("Cannot create attachment storage")
        val target = File(directory, "$id.lma")
        val temporary = File(directory, "$id.tmp")
        var total = 0L
        try {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.ENCRYPT_MODE, getOrCreateKey())
            cipher.updateAAD(aad(id))
            val iv = cipher.iv
            if (iv.size != IV_BYTES) throw IOException("Unexpected attachment IV")
            val input = context.contentResolver.openInputStream(source)
                ?: throw IOException("Cannot open selected attachment")
            input.use { raw ->
                DataInputStream(BufferedInputStream(raw)).use { sourceStream ->
                    temporary.outputStream().buffered().use { fileRaw ->
                        DataOutputStream(fileRaw).use { header ->
                            header.writeInt(MAGIC)
                            header.writeByte(VERSION)
                            header.writeByte(iv.size)
                            header.write(iv)
                            val encrypted = CipherOutputStream(header, cipher)
                            val buffer = ByteArray(BUFFER_BYTES)
                            while (true) {
                                val count = readStreamChunkSafely(sourceStream, buffer)
                                if (count < 0) break
                                total += count
                                if (total > MAX_ATTACHMENT_BYTES) throw IOException("Attachment exceeds 10 MB")
                                encrypted.write(buffer, 0, count)
                            }
                            encrypted.close()
                        }
                    }
                }
            }
            if (total == 0L) throw IOException("Attachment is empty")
            if (!temporary.renameTo(target)) throw IOException("Could not finalize encrypted attachment")
            return LuoMailAttachment(id, safeName, safeMime, total)
        } catch (error: Exception) {
            temporary.delete()
            target.delete()
            throw error
        }
    }

    @Synchronized
    fun openDecrypted(context: Context, attachment: LuoMailAttachment): java.io.InputStream {
        validateId(attachment.id)
        if (attachment.sizeBytes !in 1L..MAX_ATTACHMENT_BYTES) {
            throw IOException("Invalid attachment size metadata")
        }
        val file = File(attachmentDirectory(context), "${attachment.id}.lma")
        if (!file.isFile || file.length() !in 30..(MAX_ATTACHMENT_BYTES + 64)) {
            throw IOException("Attachment file is missing or invalid")
        }
        val plaintext = DataInputStream(file.inputStream().buffered()).use { input ->
            if (input.readInt() != MAGIC || input.readUnsignedByte() != VERSION) {
                throw IOException("Unsupported encrypted attachment")
            }
            val ivLength = input.readUnsignedByte()
            if (ivLength != IV_BYTES) throw IOException("Invalid attachment IV")
            val iv = ByteArray(ivLength)
            input.readFully(iv)
            val ciphertext = input.readBytes()
            if (ciphertext.size < TAG_BITS / 8) throw IOException("Encrypted attachment is truncated")
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, getOrCreateKey(), GCMParameterSpec(TAG_BITS, iv))
            cipher.updateAAD(aad(attachment.id))
            try {
                // Authenticate the complete bounded envelope before exposing any plaintext.
                cipher.doFinal(ciphertext)
            } catch (error: java.security.GeneralSecurityException) {
                throw IOException("Attachment authentication failed", error)
            }
        }
        if (plaintext.size.toLong() != attachment.sizeBytes) {
            throw IOException("Decrypted attachment size does not match its metadata")
        }
        return ByteArrayInputStream(plaintext)
    }

    @Synchronized
    fun delete(context: Context, attachmentId: String) {
        validateId(attachmentId)
        val file = File(attachmentDirectory(context), "$attachmentId.lma")
        if (file.exists() && !file.delete()) throw IOException("Could not delete encrypted attachment")
    }

    @Synchronized
    fun deleteOrphans(context: Context, referencedIds: Set<String>) {
        val directory = attachmentDirectory(context)
        if (!directory.exists()) return
        directory.listFiles()?.forEach { file ->
            if (file.extension == "lma") {
                val id = file.nameWithoutExtension
                if (id !in referencedIds && !file.delete()) {
                    throw IOException("Could not clean up an orphaned attachment")
                }
            } else if (file.extension == "tmp") {
                // A temporary file is never a committed attachment.
                if (!file.delete()) throw IOException("Could not clean up a temporary attachment")
            }
        }
    }

    private fun attachmentDirectory(context: Context): File =
        File(File(context.noBackupFilesDir, "luo_mail"), "attachments")

    private fun aad(id: String): ByteArray = "luo-mail-attachment:v1:$id".toByteArray(Charsets.UTF_8)

    private fun validateId(id: String) {
        if (!id.matches(Regex("[0-9a-fA-F-]{36}"))) throw IOException("Invalid attachment identifier")
    }

    private fun getOrCreateKey(): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (store.getKey(KEY_ALIAS, null) as? SecretKey)?.let { return it }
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
