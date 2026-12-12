package com.luo.apps

import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.async
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.Job
import java.util.concurrent.CancellationException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.security.MessageDigest

class LuoShareStreamTest {
    @Test fun copiesLargePayloadInBoundedMemoryAndReturnsSha256() = runBlocking {
        val payload = ByteArray(LuoShareStream.CHUNK_BYTES * 3 + 37) { (it * 31).toByte() }
        val output = ByteArrayOutputStream()
        val progress = mutableListOf<Long>()
        val digest = LuoShareStream.copyAndDigest(ByteArrayInputStream(payload), output, payload.size.toLong()) { progress += it }
        val expected = MessageDigest.getInstance("SHA-256").digest(payload).joinToString("") { "%02x".format(it) }
        assertEquals(expected, digest)
        assertTrue(payload.contentEquals(output.toByteArray()))
        assertEquals(payload.size.toLong(), progress.last())
        assertTrue(progress.all { it <= payload.size.toLong() })
    }

    @Test fun rejectsUnexpectedLengthWhenStreamEndsEarly() = runBlocking {
        val output = ByteArrayOutputStream()
        try {
            LuoShareStream.copyAndDigest(ByteArrayInputStream(byteArrayOf(1, 2, 3)), output, 4)
            throw AssertionError("Expected a length mismatch")
        } catch (expected: IllegalStateException) {
            assertEquals("Transfer length mismatch", expected.message)
        }
    }

    @Test fun rejectsBytesBeyondDeclaredLengthBeforeWritingThem() = runBlocking {
        val output = ByteArrayOutputStream()
        try {
            LuoShareStream.copyAndDigest(ByteArrayInputStream(byteArrayOf(1, 2, 3)), output, 2)
            throw AssertionError("Expected an overrun rejection")
        } catch (expected: IllegalStateException) {
            assertEquals("Transfer exceeds expected byte count", expected.message)
            assertTrue("Overrun bytes must not reach the destination", output.size() == 0)
        }
    }

    @Test fun handlesStreamsThatReturnZeroForNonEmptyBulkReads() = runBlocking {
        val source = byteArrayOf(10, 20, 30, 40)
        var bulkReads = 0
        var next = 0
        val input = object : java.io.InputStream() {
            override fun read(): Int =
                if (next < source.size) source[next++].toInt() and 0xff else -1

            override fun read(target: ByteArray, offset: Int, length: Int): Int {
                bulkReads++
                if (bulkReads == 1) return 0
                return super.read(target, offset, length)
            }
        }
        val output = ByteArrayOutputStream()
        LuoShareStream.copyAndDigest(input, output, source.size.toLong())
        assertTrue(source.contentEquals(output.toByteArray()))
    }

    @Test fun acceptsAnExactDeclaredLength() = runBlocking {
        val source = byteArrayOf(7, 8, 9)
        val output = ByteArrayOutputStream()
        LuoShareStream.copyAndDigest(ByteArrayInputStream(source), output, source.size.toLong())
        assertTrue(source.contentEquals(output.toByteArray()))
    }

    @Test fun sanitizesUntrustedDisplayNames() {
        assertEquals("report_final.pdf", LuoShareStream.safeDisplayName("../report_final.pdf"))
        assertEquals("unnamed-file", LuoShareStream.safeDisplayName(".."))
        assertEquals("unnamed-file", LuoShareStream.safeDisplayName("   "))
    }

    @Test fun rejectsNegativeDeclaredLengthWithoutWriting() = runBlocking {
        val output = ByteArrayOutputStream()
        try {
            LuoShareStream.copyAndDigest(ByteArrayInputStream(byteArrayOf(1)), output, -1L)
            throw AssertionError("Expected a negative length rejection")
        } catch (expected: IllegalArgumentException) {
            assertEquals("Invalid expected byte count", expected.message)
            assertTrue(output.size() == 0)
        }
    }

    @Test fun acceptsAnEmptyStreamWithZeroDeclaredLength() = runBlocking {
        val output = ByteArrayOutputStream()
        val digest = LuoShareStream.copyAndDigest(ByteArrayInputStream(byteArrayOf()), output, 0L)
        val expected = MessageDigest.getInstance("SHA-256")
            .digest(byteArrayOf()).joinToString("") { "%02x".format(it) }
        assertEquals(expected, digest)
        assertEquals(0, output.size())
    }

    @Test fun sanitizesWindowsPathsControlCharactersAndLongNames() {
        assertEquals("report.pdf", LuoShareStream.safeDisplayName("..\\private\\report.pdf"))
        assertEquals("report.pdf", LuoShareStream.safeDisplayName("report\u0000\u0001.pdf"))
        assertEquals(180, LuoShareStream.safeDisplayName("x".repeat(240)).length)
    }


    @Test fun truncatesDisplayNamesByUnicodeCodePointWithoutSplittingSurrogatePairs() {
        val name = "😀".repeat(181) + ".pdf"
        val safe = LuoShareStream.safeDisplayName(name)
        assertEquals(180, safe.codePointCount(0, safe.length))
        assertEquals("😀".repeat(180), safe)
    }


    @Test fun doesNotWriteBytesReturnedByAReadAfterCancellation() = runBlocking {
        lateinit var transferJob: Job
        val input = object : java.io.InputStream() {
            override fun read(): Int = -1
            override fun read(target: ByteArray, offset: Int, length: Int): Int {
                target[offset] = 42
                transferJob.cancel()
                return 1
            }
        }
        val output = ByteArrayOutputStream()
        val transfer = async {
            transferJob = currentCoroutineContext()[Job]!!
            LuoShareStream.copyAndDigest(input, output, 1L)
        }

        try {
            transfer.await()
            throw AssertionError("Expected cancellation")
        } catch (_: CancellationException) {
            // Expected: the post-read cancellation check rejects the returned bytes.
        }
        assertEquals(0, output.size())
    }

}
