package com.luo.apps

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class LuoScannerSecureExportTest {
    @Test
    fun passwordProtectedExportRoundTrips() {
        val original = "Luo Scanner secure document\nمرحبا".toByteArray(Charsets.UTF_8)
        val encrypted = LuoScannerSecureExport.encrypt(original, "Correct-Horse-123".toCharArray())
        assertNotEquals(String(original, Charsets.UTF_8), String(encrypted, Charsets.UTF_8))
        assertArrayEquals(original, LuoScannerSecureExport.decrypt(encrypted, "Correct-Horse-123".toCharArray()))
    }

    @Test
    fun wrongPasswordIsRejected() {
        val encrypted = LuoScannerSecureExport.encrypt("private".toByteArray(), "Correct-Horse-123".toCharArray())
        assertThrows(SecurityException::class.java) {
            LuoScannerSecureExport.decrypt(encrypted, "Wrong-Password-123".toCharArray())
        }
    }

    @Test
    fun modifiedCiphertextIsRejected() {
        val encrypted = LuoScannerSecureExport.encrypt("private".toByteArray(), "Correct-Horse-123".toCharArray())
        encrypted[encrypted.lastIndex] = (encrypted.last().toInt() xor 1).toByte()
        assertThrows(SecurityException::class.java) {
            LuoScannerSecureExport.decrypt(encrypted, "Correct-Horse-123".toCharArray())
        }
    }
}

