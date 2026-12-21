package com.luo.apps

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.AtomicFile
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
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

internal data class LuoMailDraft(
    val id: String,
    val recipient: String,
    val subject: String,
    val body: String,
    val updatedAt: Long,
    val attachments: List<LuoMailAttachment> = emptyList()
)

/**
 * Device-local encrypted draft persistence.
 *
 * The AES key is non-exportable in Android Keystore. The encrypted payload lives in
 * noBackupFilesDir, so Android cloud backup/device transfer cannot copy ciphertext
 * without its device-bound key. Corruption or key invalidation is surfaced rather
 * than silently replacing a user's drafts with an empty list.
 */
internal object LuoMailDraftStore {
    private const val KEY_ALIAS = "luo.mail.drafts.aes256.v1"
    private const val PREFS_NAME = "luo_mail_local"
    private const val LEGACY_DRAFTS_KEY = "drafts"
    private const val FILE_NAME = "drafts.enc"
    private const val MAGIC = 0x4C4D4431 // LMD1
    private const val FORMAT_VERSION = 1
    private const val MAX_PLAINTEXT_BYTES = 8 * 1024 * 1024
    private const val MAX_FILE_BYTES = MAX_PLAINTEXT_BYTES + 64
    private val aad = "luo-mail-drafts:v1".toByteArray(Charsets.UTF_8)

    @Synchronized
    fun load(context: Context): List<LuoMailDraft> {
        val file = draftFile(context)
        if (file.exists()) {
            if (file.length() !in 30..MAX_FILE_BYTES.toLong()) {
                throw IOException("Invalid encrypted draft file size")
            }
            val drafts = decryptAndParse(file.readBytes())
            removeLegacyPlaintext(context)
            return drafts
        }

        val preferences = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val legacy = preferences.getString(LEGACY_DRAFTS_KEY, null) ?: return emptyList()
        val migrated = parseDrafts(legacy)
        // Persist ciphertext first. Only remove the plaintext copy after durable success.
        save(context, migrated)
        removeLegacyPlaintext(context)
        return migrated
    }

    @Synchronized
    fun save(context: Context, drafts: List<LuoMailDraft>) {
        try {
            LuoMailDraftPolicy.validate(drafts)
        } catch (error: IllegalArgumentException) {
            throw IOException(error.message ?: "Draft validation failed", error)
        }
        val json = JSONArray()
        drafts.forEach { draft ->
            json.put(
                JSONObject()
                    .put("id", draft.id)
                    .put("recipient", draft.recipient)
                    .put("subject", draft.subject)
                    .put("body", draft.body)
                    .put("updatedAt", draft.updatedAt)
                    .put("attachments", JSONArray().apply {
                        draft.attachments.forEach { attachment ->
                            put(
                                JSONObject()
                                    .put("id", attachment.id)
                                    .put("fileName", attachment.fileName)
                                    .put("mimeType", attachment.mimeType)
                                    .put("sizeBytes", attachment.sizeBytes)
                            )
                        }
                    })
            )
        }
        val plaintext = json.toString().toByteArray(Charsets.UTF_8)
        if (plaintext.size > MAX_PLAINTEXT_BYTES) throw IOException("Draft collection exceeds the local storage limit")
        val encrypted = encrypt(plaintext)
        val target = draftFile(context)
        val parent = target.parentFile ?: throw IOException("Draft storage directory is unavailable")
        if (!parent.exists() && !parent.mkdirs()) throw IOException("Cannot create draft storage directory")
        val atomic = AtomicFile(target)
        var stream: java.io.FileOutputStream? = null
        try {
            stream = atomic.startWrite()
            stream.write(encrypted)
            stream.flush()
            atomic.finishWrite(stream)
            stream = null
        } catch (error: Exception) {
            if (stream != null) atomic.failWrite(stream)
            throw error
        }
    }

    private fun draftFile(context: Context): File =
        File(File(context.noBackupFilesDir, "luo_mail"), FILE_NAME)

    private fun encrypt(plaintext: ByteArray): ByteArray {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, getOrCreateKey())
        cipher.updateAAD(aad)
        val ciphertext = cipher.doFinal(plaintext)
        val iv = cipher.iv
        if (iv.size != 12) throw GeneralSecurityException("Unexpected AES-GCM IV size")
        return ByteArrayOutputStream().use { bytes ->
            DataOutputStream(bytes).use { output ->
                output.writeInt(MAGIC)
                output.writeByte(FORMAT_VERSION)
                output.writeByte(iv.size)
                output.write(iv)
                output.write(ciphertext)
            }
            bytes.toByteArray()
        }
    }

    private fun decryptAndParse(envelope: ByteArray): List<LuoMailDraft> {
        if (envelope.size !in 30..MAX_FILE_BYTES) throw IOException("Invalid encrypted draft file size")
        val input = DataInputStream(ByteArrayInputStream(envelope))
        val magic = input.readInt()
        val version = input.readUnsignedByte()
        val ivLength = input.readUnsignedByte()
        if (magic != MAGIC || version != FORMAT_VERSION || ivLength != 12) {
            throw IOException("Unsupported or malformed encrypted draft format")
        }
        val iv = ByteArray(ivLength)
        input.readFully(iv)
        val ciphertext = input.readBytes()
        if (ciphertext.size < 16) throw IOException("Encrypted draft payload is truncated")
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, getOrCreateKey(), GCMParameterSpec(128, iv))
        cipher.updateAAD(aad)
        val plaintext = cipher.doFinal(ciphertext)
        return parseDrafts(String(plaintext, Charsets.UTF_8))
    }

    private fun getOrCreateKey(): SecretKey {
        val keyStore = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        val existing = keyStore.getKey(KEY_ALIAS, null) as? SecretKey
        if (existing != null) return existing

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

    private fun parseDrafts(raw: String): List<LuoMailDraft> {
        try {
            val array = JSONArray(raw)
            return (0 until array.length()).map { index ->
                val item = array.optJSONObject(index)
                    ?: throw IOException("Invalid draft record at index $index")
                val id = item.optString("id")
                val recipient = item.optString("recipient")
                val subject = item.optString("subject")
                val body = item.optString("body")
                val updatedAt = item.optLong("updatedAt", -1L)
                if (id.isBlank() || id.length > 128 || recipient.length > 4096 ||
                    subject.length > 16_384 || body.length > 1_000_000 || updatedAt < 0L
                ) {
                    throw IOException("Draft record validation failed")
                }
                val attachmentArray = item.optJSONArray("attachments") ?: JSONArray()
                if (attachmentArray.length() > LuoMailAttachmentStore.MAX_ATTACHMENTS_PER_DRAFT) {
                    throw IOException("Draft has too many attachments")
                }
                val attachments = (0 until attachmentArray.length()).map { attachmentIndex ->
                    val entry = attachmentArray.optJSONObject(attachmentIndex)
                        ?: throw IOException("Invalid attachment metadata")
                    val attachmentId = entry.optString("id")
                    val fileName = entry.optString("fileName")
                    val mimeType = entry.optString("mimeType")
                    val sizeBytes = entry.optLong("sizeBytes", -1L)
                    if (!attachmentId.matches(Regex("[0-9a-fA-F-]{36}")) ||
                        fileName.isBlank() || fileName.length > 255 ||
                        mimeType.isBlank() || mimeType.length > 255 ||
                        mimeType.any { it.isISOControl() } ||
                        sizeBytes !in 1L..LuoMailAttachmentStore.MAX_ATTACHMENT_BYTES
                    ) {
                        throw IOException("Attachment metadata validation failed")
                    }
                    LuoMailAttachment(attachmentId, fileName, mimeType, sizeBytes)
                }
                if (attachments.map { it.id }.toSet().size != attachments.size ||
                    attachments.sumOf { it.sizeBytes } > LuoMailAttachmentStore.MAX_TOTAL_BYTES_PER_DRAFT
                ) {
                    throw IOException("Draft attachment limits were exceeded")
                }
                LuoMailDraft(id, recipient, subject, body, updatedAt, attachments)
            }
        } catch (error: JSONException) {
            throw IOException("Draft data is malformed", error)
        }
    }

    private fun removeLegacyPlaintext(context: Context) {
        val preferences = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        if (preferences.contains(LEGACY_DRAFTS_KEY) &&
            !preferences.edit().remove(LEGACY_DRAFTS_KEY).commit()
        ) {
            throw IOException("Could not remove the migrated plaintext draft copy")
        }
    }
}
