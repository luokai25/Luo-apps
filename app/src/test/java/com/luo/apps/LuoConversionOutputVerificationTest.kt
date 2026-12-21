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

    @Test
    fun completeStructuresRequireFormatSpecificEndMarkers() {
        val pngPrefix = bytes(0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A)
        val pngTail = bytes(0, 0, 0, 0, 0x49, 0x45, 0x4E, 0x44, 0, 0, 0, 0)
        assertTrue(hasLuoCompleteFileStructure("png", pngPrefix, pngTail, 20L))
        assertFalse(hasLuoCompleteFileStructure("png", pngPrefix, bytes(0, 0, 0, 0, 0x49, 0x45, 0x4E, 0x44), 16L))

        assertTrue(hasLuoCompleteFileStructure("jpeg", bytes(0xFF, 0xD8, 0xFF), bytes(0xFF, 0xD9), 5L))
        assertFalse(hasLuoCompleteFileStructure("jpeg", bytes(0xFF, 0xD8, 0xFF), bytes(0, 0), 5L))

        val webpPrefix = bytes(0x52, 0x49, 0x46, 0x46, 12, 0, 0, 0, 0x57, 0x45, 0x42, 0x50)
        assertTrue(hasLuoCompleteFileStructure("webp", webpPrefix, bytes(0, 0, 0, 0), 20L))
        assertFalse(hasLuoCompleteFileStructure("webp", webpPrefix, bytes(0, 0, 0, 0), 21L))

        assertTrue(hasLuoCompleteFileStructure("pdf", bytes(0x25, 0x50, 0x44, 0x46, 0x2D, 0x31), bytes(0, 0, 0x25, 0x25, 0x45, 0x4F, 0x46), 20L))
        assertFalse(hasLuoCompleteFileStructure("pdf", bytes(0x25, 0x50, 0x44, 0x46, 0x2D, 0x31), bytes(0, 0, 0, 0), 20L))
    }

    private fun bytes(vararg values: Int) = ByteArray(values.size) { values[it].toByte() }
}
