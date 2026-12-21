package com.luo.apps

import org.junit.Assert.assertEquals
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertThrows
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.InputStream

class StreamReadSafetyTest {
    @Test fun retriesZeroLengthBulkReadUsingSingleByteFallback() {
        val source = object : ByteArrayInputStream(byteArrayOf(10, 20, 30)) {
            private var first = true
            override fun read(b: ByteArray, off: Int, len: Int): Int {
                if (first) {
                    first = false
                    return 0
                }
                return super.read(b, off, len)
            }
        }
        val buffer = ByteArray(8)
        assertEquals(1, readStreamChunkSafely(source, buffer))
        assertEquals(10, buffer[0].toInt() and 0xff)
        assertEquals(2, readStreamChunkSafely(source, buffer))
        assertArrayEquals(byteArrayOf(20, 30), buffer.copyOfRange(0, 2))
        assertEquals(-1, readStreamChunkSafely(source, buffer))
    }

    @Test fun zeroLengthReadAtEndReturnsEofInsteadOfSpinning() {
        val source = object : InputStream() {
            override fun read(): Int = -1
            override fun read(b: ByteArray, off: Int, len: Int): Int = 0
        }
        assertEquals(-1, readStreamChunkSafely(source, ByteArray(4)))
    }

    @Test fun boundedPreviewReadsNeverRequestAnEmptyChunk() {
        assertThrows(IllegalArgumentException::class.java) {
            readStreamChunkSafely(ByteArrayInputStream(byteArrayOf(1)), ByteArray(4), 0)
        }
        assertThrows(IllegalArgumentException::class.java) {
            readStreamChunkSafely(ByteArrayInputStream(byteArrayOf(1)), ByteArray(4), 5)
        }
    }
}
