package com.luo.apps

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LuoConversionOutputVerificationTest {
    @Test
    fun recognizesJpegPngWebpAndPdfSignatures() {
        assertTrue(hasLuoExpectedFileSignature("jpg", bytes(0xFF, 0xD8, 0xFF, 0xE0)))
        assertTrue(hasLuoExpectedFileSignature("png", bytes(0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A)))
        assertTrue(hasLuoExpectedFileSignature("webp", bytes(0x52, 0x49, 0x46, 0x46, 0x10, 0, 0, 0, 0x57, 0x45, 0x42, 0x50)))
        assertTrue(hasLuoExpectedFileSignature("pdf", bytes(0x25, 0x50, 0x44, 0x46, 0x2D, 0x31)))
    }

    @Test
    fun rejectsMismatchedAndTruncatedSignatures() {
        assertFalse(hasLuoExpectedFileSignature("png", bytes(0xFF, 0xD8, 0xFF)))
        assertFalse(hasLuoExpectedFileSignature("jpg", bytes(0xFF, 0xD8)))
        assertFalse(hasLuoExpectedFileSignature("webp", bytes(0x52, 0x49, 0x46, 0x46, 0, 0, 0, 0)))
        assertFalse(hasLuoExpectedFileSignature("pdf", bytes(0x25, 0x50, 0x44)))
    }

    @Test
    fun formatMatchingIsCaseInsensitiveAndUnknownFormatsFailClosed() {
        assertTrue(hasLuoExpectedFileSignature("JPEG", bytes(0xFF, 0xD8, 0xFF)))
        assertFalse(hasLuoExpectedFileSignature("exe", bytes(0x4D, 0x5A, 0, 0)))
    }

    private fun bytes(vararg values: Int) = ByteArray(values.size) { values[it].toByte() }
}
