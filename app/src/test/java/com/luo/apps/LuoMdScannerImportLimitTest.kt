package com.luo.apps

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException

class LuoMdScannerImportLimitTest {
    @Test
    fun boundedCopyPreservesInputAtExactLimit() {
        val source = ByteArray(128 * 1024) { (it % 251).toByte() }
        val output = ByteArrayOutputStream()
        val copied = copyLuoScannerPageBounded(ByteArrayInputStream(source), output, source.size.toLong())
        assertEquals(source.size.toLong(), copied)
        assertTrue(source.contentEquals(output.toByteArray()))
    }

    @Test
    fun boundedCopyRejectsOversizedInputWithoutWritingBeyondLimit() {
        val source = ByteArray(16 * 1024 + 1) { 0x5A.toByte() }
        val output = ByteArrayOutputStream()
        val failure = runCatching {
            copyLuoScannerPageBounded(ByteArrayInputStream(source), output, 16 * 1024L)
        }.exceptionOrNull()
        assertTrue("Oversized scanner image must be rejected", failure is IOException)
        assertTrue("A rejected copy must never write beyond the configured limit", output.size() <= 16 * 1024)
    }

    @Test
    fun boundedCopyRejectsNonPositiveLimit() {
        val failure = runCatching {
            copyLuoScannerPageBounded(ByteArrayInputStream(byteArrayOf(1)), ByteArrayOutputStream(), 0L)
        }.exceptionOrNull()
        assertTrue("A non-positive size limit is invalid", failure is IllegalArgumentException)
    }
}
