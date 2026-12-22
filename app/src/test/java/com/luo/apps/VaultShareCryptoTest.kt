package com.luo.apps

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File

class VaultShareCryptoTest {
    @Test fun passwordProtectedShareRoundTripsPayloadAndEncryptedFilename() {
        val payload = ByteArray(128 * 1024) { (it * 31).toByte() }
        val encrypted = ByteArrayOutputStream()
        VaultShareCrypto.encrypt(ByteArrayInputStream(payload), encrypted, "correct horse battery", "family photo.jpg")
        val encoded = encrypted.toByteArray()
        assertFalse(String(encoded, Charsets.ISO_8859_1).contains("family photo.jpg"))
        assertFalse(String(encoded, Charsets.ISO_8859_1).contains("correct horse battery"))

        val restored = File.createTempFile("luo-share-test-", ".bin")
        try {
            val name = VaultShareCrypto.decryptToFile(ByteArrayInputStream(encoded), restored, "correct horse battery")
            assertEquals("family photo.jpg", name)
            assertArrayEquals(payload, restored.readBytes())
        } finally {
            restored.delete()
        }
    }

    @Test fun wrongPassphraseDoesNotLeavePlaintextBehind() {
        val encrypted = ByteArrayOutputStream()
        VaultShareCrypto.encrypt(ByteArrayInputStream("private bytes".toByteArray()), encrypted, "first secret phrase", "secret.txt")
        val restored = File.createTempFile("luo-share-wrong-", ".bin")
        var rejected = false
        try {
            VaultShareCrypto.decryptToFile(ByteArrayInputStream(encrypted.toByteArray()), restored, "wrong secret phrase")
        } catch (_: Throwable) {
            rejected = true
        }
        assertTrue(rejected)
        assertFalse(restored.exists() && restored.length() > 0L)
        restored.delete()
    }

    @Test fun malformedHeaderDoesNotLeaveStagingFile() {
        val restored = File.createTempFile("luo-share-malformed-", ".bin")
        var rejected = false
        try {
            VaultShareCrypto.decryptToFile(ByteArrayInputStream("not a share".toByteArray()), restored, "another secure phrase")
        } catch (_: Throwable) {
            rejected = true
        }
        assertTrue(rejected)
        assertFalse(restored.exists())
    }

    @Test fun modifiedCiphertextFailsAuthentication() {
        val encrypted = ByteArrayOutputStream()
        VaultShareCrypto.encrypt(ByteArrayInputStream("authenticated payload".toByteArray()), encrypted, "another secure phrase", "data.bin")
        val bytes = encrypted.toByteArray()
        bytes[bytes.lastIndex] = (bytes.last().toInt() xor 0x01).toByte()
        val restored = File.createTempFile("luo-share-tamper-", ".bin")
        var rejected = false
        try {
            VaultShareCrypto.decryptToFile(ByteArrayInputStream(bytes), restored, "another secure phrase")
        } catch (_: Throwable) {
            rejected = true
        }
        assertTrue(rejected)
        assertFalse(restored.exists() && restored.length() > 0L)
        restored.delete()
    }
}
