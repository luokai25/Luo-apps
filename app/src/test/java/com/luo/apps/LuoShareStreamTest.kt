package com.luo.apps

import kotlinx.coroutines.runBlocking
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

    @Test fun rejectsUnexpectedLength() = runBlocking {
        val output = ByteArrayOutputStream()
        try {
            LuoShareStream.copyAndDigest(ByteArrayInputStream(byteArrayOf(1, 2, 3)), output, 4)
            throw AssertionError("Expected a length mismatch")
        } catch (expected: IllegalStateException) {
            assertEquals("Transfer length mismatch", expected.message)
        }
    }

    @Test fun sanitizesUntrustedDisplayNames() {
        assertEquals("report_final.pdf", LuoShareStream.safeDisplayName("../report_final.pdf"))
        assertEquals("unnamed-file", LuoShareStream.safeDisplayName(".."))
        assertEquals("unnamed-file", LuoShareStream.safeDisplayName("   "))
    }
}
