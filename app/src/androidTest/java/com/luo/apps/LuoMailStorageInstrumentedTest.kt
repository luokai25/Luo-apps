package com.luo.apps

import android.content.Context
import android.net.Uri
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import java.io.IOException
import java.util.UUID
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class LuoMailStorageInstrumentedTest {
    private val context: Context
        get() = InstrumentationRegistry.getInstrumentation().targetContext

    private val mailDirectory: File
        get() = File(context.noBackupFilesDir, "luo_mail")

    @Before
    fun setUp() = clearDraftAndAttachmentFixtures()

    @After
    fun tearDown() = clearDraftAndAttachmentFixtures()

    private fun clearDraftAndAttachmentFixtures() {
        File(mailDirectory, "drafts.enc").delete()
        File(mailDirectory, "attachments").deleteRecursively()
        context.getSharedPreferences("luo_mail_local", Context.MODE_PRIVATE)
            .edit().clear().commit()
    }

    @Test
    fun encryptedDraftRoundTripsAndTamperingFailsClosed() {
        val draft = LuoMailDraft(
            id = "draft-round-trip",
            recipient = "private-recipient@luo.local",
            subject = "Private subject",
            body = "Private body must never be stored as plaintext",
            updatedAt = System.currentTimeMillis()
        )
        LuoMailDraftStore.save(context, listOf(draft))

        val file = File(mailDirectory, "drafts.enc")
        assertTrue("Encrypted draft envelope must exist", file.isFile)
        val encrypted = file.readBytes()
        assertFalse(
            "Encrypted draft file must not contain the plaintext body",
            String(encrypted, Charsets.ISO_8859_1).contains(draft.body)
        )
        assertEquals(listOf(draft), LuoMailDraftStore.load(context))

        val tampered = encrypted.clone()
        tampered[tampered.lastIndex] = (tampered.last().toInt() xor 0x01).toByte()
        file.writeBytes(tampered)
        var rejected = false
        try {
            LuoMailDraftStore.load(context)
        } catch (_: Exception) {
            rejected = true
        }
        assertTrue("Modified AES-GCM ciphertext must be rejected", rejected)
        assertTrue("Corrupt ciphertext must be preserved for recovery", file.isFile)
    }

    @Test
    fun legacyPlaintextDraftsMigrateToEncryptedNoBackupStorage() {
        val legacyBody = "legacy private body"
        val legacy = JSONArray().put(
            JSONObject()
                .put("id", "legacy-draft-1")
                .put("recipient", "legacy@luo.local")
                .put("subject", "Legacy subject")
                .put("body", legacyBody)
                .put("updatedAt", System.currentTimeMillis())
                .put("attachments", JSONArray())
        ).toString()
        val preferences = context.getSharedPreferences("luo_mail_local", Context.MODE_PRIVATE)
        assertTrue(preferences.edit().putString("drafts", legacy).commit())

        val migrated = LuoMailDraftStore.load(context)
        assertEquals(1, migrated.size)
        assertEquals("legacy-draft-1", migrated.single().id)
        assertEquals(legacyBody, migrated.single().body)
        assertFalse("Plaintext preference must be removed after encrypted save", preferences.contains("drafts"))

        val encryptedFile = File(mailDirectory, "drafts.enc")
        assertTrue(encryptedFile.isFile)
        assertFalse(
            "Migrated storage must not contain the legacy plaintext body",
            String(encryptedFile.readBytes(), Charsets.ISO_8859_1).contains(legacyBody)
        )
    }

    @Test
    fun attachmentImportRoundTripsAndTamperingFailsAuthentication() {
        val source = File(context.cacheDir, "luo-mail-attachment-${UUID.randomUUID()}.bin")
        val payload = "Luo Mail private attachment payload".toByteArray(Charsets.UTF_8)
        try {
            source.writeBytes(payload)
            val attachment = LuoMailAttachmentStore.import(
                context,
                Uri.fromFile(source),
                "../private.txt",
                "text/plain"
            )
            assertEquals("../private.txt", attachment.fileName)
            assertEquals(payload.size.toLong(), attachment.sizeBytes)

            val attachmentDirectory = File(mailDirectory, "attachments")
            val encryptedFile = File(attachmentDirectory, "${attachment.id}.lma")
            assertEquals("${attachment.id}.lma", encryptedFile.name)
            assertEquals(attachmentDirectory.canonicalFile, encryptedFile.parentFile?.canonicalFile)
            assertTrue(encryptedFile.isFile)
            var invalidIdRejected = false
            try {
                LuoMailAttachmentStore.delete(context, "../private")
            } catch (_: IOException) {
                invalidIdRejected = true
            }
            assertTrue("Untrusted IDs must not escape the attachment directory", invalidIdRejected)
            assertFalse(
                "Attachment blob must not contain plaintext source bytes",
                String(encryptedFile.readBytes(), Charsets.ISO_8859_1).contains(String(payload, Charsets.ISO_8859_1))
            )
            val decrypted = LuoMailAttachmentStore.openDecrypted(context, attachment).use { it.readBytes() }
            assertArrayEquals(payload, decrypted)

            var sizeMismatchRejected = false
            try {
                LuoMailAttachmentStore.openDecrypted(context, attachment.copy(sizeBytes = attachment.sizeBytes + 1)).use { it.readBytes() }
            } catch (_: IOException) {
                sizeMismatchRejected = true
            }
            assertTrue("Attachment size metadata must match authenticated plaintext", sizeMismatchRejected)

            val tampered = encryptedFile.readBytes()
            tampered[tampered.lastIndex] = (tampered.last().toInt() xor 0x01).toByte()
            encryptedFile.writeBytes(tampered)
            var rejected = false
            try {
                LuoMailAttachmentStore.openDecrypted(context, attachment).use { it.readBytes() }
            } catch (_: Exception) {
                rejected = true
            }
            assertTrue("Modified attachment ciphertext must fail AES-GCM authentication", rejected)
        } finally {
            source.delete()
        }
    }

    @Test
    fun emptyAttachmentImportFailsAndLeavesNoTemporaryBlob() {
        val source = File(context.cacheDir, "luo-mail-empty-${UUID.randomUUID()}.bin")
        try {
            source.writeBytes(byteArrayOf())
            var rejected = false
            try {
                LuoMailAttachmentStore.import(
                    context,
                    Uri.fromFile(source),
                    "empty.bin",
                    "application/octet-stream"
                )
            } catch (_: IOException) {
                rejected = true
            }
            assertTrue("Empty attachments must be rejected", rejected)
            val directory = File(mailDirectory, "attachments")
            assertTrue("Failed import must clean up all temporary and final blobs", directory.listFiles().orEmpty().isEmpty())
        } finally {
            source.delete()
        }
    }
}
