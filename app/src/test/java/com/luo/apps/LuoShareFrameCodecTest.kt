package com.luo.apps

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.EOFException

class LuoShareFrameCodecTest {
    @Test fun roundTripsBoundedFrames() {
        val payload = ByteArray(4096) { (it % 251).toByte() }
        val output = ByteArrayOutputStream()
        LuoShareFrameCodec.write(
            output,
            LuoShareFrameCodec.Frame(LuoShareFrameCodec.Type.FILE_CHUNK, 7L, payload)
        )

        val decoded = LuoShareFrameCodec.read(ByteArrayInputStream(output.toByteArray()))
        assertEquals(LuoShareFrameCodec.Type.FILE_CHUNK, decoded.type)
        assertEquals(7L, decoded.sequence)
        assertArrayEquals(payload, decoded.payload)
    }

    @Test fun frameTakesAnImmutableSnapshotOfCallerPayload() {
        val source = byteArrayOf(4, 5, 6)
        val frame = LuoShareFrameCodec.Frame(LuoShareFrameCodec.Type.FILE_CHUNK, 0L, source)
        source[0] = 99
        val exposed = frame.payload
        exposed[1] = 88
        assertArrayEquals(byteArrayOf(4, 5, 6), frame.payload)
    }

    @Test fun acceptsEmptyControlFrames() {
        val output = ByteArrayOutputStream()
        LuoShareFrameCodec.write(
            output,
            LuoShareFrameCodec.Frame(LuoShareFrameCodec.Type.CANCEL, 0L, byteArrayOf())
        )
        val decoded = LuoShareFrameCodec.read(ByteArrayInputStream(output.toByteArray()))
        assertEquals(LuoShareFrameCodec.Type.CANCEL, decoded.type)
        assertEquals(0, decoded.payload.size)
    }

    @Test fun rejectsPayloadsOverTheProtocolLimitBeforeWriting() {
        assertThrows(IllegalArgumentException::class.java) {
            LuoShareFrameCodec.Frame(
                LuoShareFrameCodec.Type.FILE_CHUNK,
                0L,
                ByteArray(LuoShareFrameCodec.MAX_PAYLOAD_BYTES + 1)
            )
        }
    }

    @Test fun rejectsNegativeSequences() {
        assertThrows(IllegalArgumentException::class.java) {
            LuoShareFrameCodec.Frame(LuoShareFrameCodec.Type.FILE_CHUNK, -1L, byteArrayOf(1))
        }
    }

    @Test fun rejectsWrongMagicAndUnknownFrameTypes() {
        val valid = encodedFrame()
        val badMagic = valid.copyOf().apply { this[0] = 0 }
        assertThrows(IllegalArgumentException::class.java) {
            LuoShareFrameCodec.read(ByteArrayInputStream(badMagic))
        }

        val unknownType = valid.copyOf().apply { this[5] = 99 }
        assertThrows(IllegalArgumentException::class.java) {
            LuoShareFrameCodec.read(ByteArrayInputStream(unknownType))
        }
    }

    @Test fun rejectsUnsupportedVersionAndOversizedDeclaredLength() {
        val valid = encodedFrame()
        val wrongVersion = valid.copyOf().apply { this[4] = 2 }
        assertThrows(IllegalArgumentException::class.java) {
            LuoShareFrameCodec.read(ByteArrayInputStream(wrongVersion))
        }

        val oversized = valid.copyOf().apply {
            this[14] = 0
            this[15] = 1
            this[16] = 0
            this[17] = 1
        }
        assertThrows(IllegalArgumentException::class.java) {
            LuoShareFrameCodec.read(ByteArrayInputStream(oversized))
        }
    }

    @Test fun rejectsTruncatedHeadersAndPayloads() {
        val valid = encodedFrame()
        assertThrows(EOFException::class.java) {
            LuoShareFrameCodec.read(ByteArrayInputStream(valid.copyOfRange(0, 9)))
        }
        assertThrows(EOFException::class.java) {
            LuoShareFrameCodec.read(ByteArrayInputStream(valid.copyOfRange(0, valid.size - 1)))
        }
    }

    @Test fun sequenceGuardAcceptsOnlyContiguousFrames() {
        val guard = LuoShareFrameCodec.SequenceGuard()
        guard.accept(LuoShareFrameCodec.Frame(LuoShareFrameCodec.Type.SESSION_METADATA, 0L, byteArrayOf()))
        guard.accept(LuoShareFrameCodec.Frame(LuoShareFrameCodec.Type.FILE_METADATA, 1L, byteArrayOf()))

        assertThrows(IllegalArgumentException::class.java) {
            guard.accept(LuoShareFrameCodec.Frame(LuoShareFrameCodec.Type.FILE_CHUNK, 1L, byteArrayOf()))
        }
        assertThrows(IllegalArgumentException::class.java) {
            guard.accept(LuoShareFrameCodec.Frame(LuoShareFrameCodec.Type.FILE_CHUNK, 3L, byteArrayOf()))
        }
    }

    @Test fun sequenceGuardSupportsExplicitInitialSequenceAndRejectsNegativeStart() {
        val guard = LuoShareFrameCodec.SequenceGuard(8L)
        guard.accept(LuoShareFrameCodec.Frame(LuoShareFrameCodec.Type.SESSION_METADATA, 8L, byteArrayOf()))

        assertThrows(IllegalArgumentException::class.java) {
            LuoShareFrameCodec.SequenceGuard(-1L)
        }
    }

    @Test fun sequenceGuardDoesNotWrapAfterMaximumSequence() {
        val guard = LuoShareFrameCodec.SequenceGuard(Long.MAX_VALUE)
        guard.accept(LuoShareFrameCodec.Frame(LuoShareFrameCodec.Type.CANCEL, Long.MAX_VALUE, byteArrayOf()))

        assertThrows(IllegalStateException::class.java) {
            guard.accept(LuoShareFrameCodec.Frame(LuoShareFrameCodec.Type.CANCEL, Long.MAX_VALUE, byteArrayOf()))
        }
    }

    private fun encodedFrame(): ByteArray {
        val output = ByteArrayOutputStream()
        LuoShareFrameCodec.write(
            output,
            LuoShareFrameCodec.Frame(LuoShareFrameCodec.Type.FILE_CHUNK, 1L, byteArrayOf(1, 2, 3))
        )
        return output.toByteArray()
    }
}
