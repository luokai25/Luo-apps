package com.luo.apps

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException

class CameraEmulationIoTest {
    @Test fun copiesWithinLimitAndReturnsExactByteCount() {
        val source = ByteArray(1024) { it.toByte() }
        val output = ByteArrayOutputStream()
        assertEquals(source.size.toLong(), copyCameraEmulationStreamBounded(ByteArrayInputStream(source), output, 1024L))
        assertTrue(source.contentEquals(output.toByteArray()))
    }

    @Test fun rejectsOversizedStreamWithoutWritingBeyondLimit() {
        val source = ByteArray(1025) { it.toByte() }
        val output = ByteArrayOutputStream()
        assertThrows(IOException::class.java) {
            copyCameraEmulationStreamBounded(ByteArrayInputStream(source), output, 1024L)
        }
        assertEquals(1024, output.size())
        assertTrue(source.copyOfRange(0, 1024).contentEquals(output.toByteArray()))
    }

    @Test fun rejectsNonPositiveLimit() {
        assertThrows(IllegalArgumentException::class.java) {
            copyCameraEmulationStreamBounded(ByteArrayInputStream(byteArrayOf(1)), ByteArrayOutputStream(), 0L)
        }
    }

    @Test fun boundedOutputStreamRejectsWritesBeyondDiskBudget() {
        val output = ByteArrayOutputStream()
        val bounded = CameraEmulationBoundedOutputStream(output, 4L)
        bounded.write(byteArrayOf(1, 2, 3, 4))
        assertThrows(IOException::class.java) { bounded.write(5) }
        assertEquals(4, output.size())
    }

    @Test fun boundedOutputStreamRejectsOversizedBulkWriteBeforeWriting() {
        val output = ByteArrayOutputStream()
        val bounded = CameraEmulationBoundedOutputStream(output, 4L)
        assertThrows(IOException::class.java) { bounded.write(byteArrayOf(1, 2, 3, 4, 5)) }
        assertEquals(0, output.size())
    }
}
