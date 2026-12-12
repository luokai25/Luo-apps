package com.luo.apps

import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.InputStream
import java.io.OutputStream

/**
 * Strict bounded binary framing for the direct Luo Share stream.
 *
 * This codec is deliberately transport-agnostic: it does not open sockets, establish
 * trust, or encrypt data. Frames must only be exchanged inside an authenticated,
 * encrypted peer session. Payloads are copied on construction/read to prevent callers
 * mutating bytes while a frame is being written or consumed.
 */
internal object LuoShareFrameCodec {
    private const val MAGIC = 0x4c554f53 // "LUOS"
    private const val VERSION = 1
    const val HEADER_BYTES = 18
    const val MAX_PAYLOAD_BYTES = LuoShareStream.CHUNK_BYTES

    enum class Type(val wireCode: Int) {
        SESSION_METADATA(1),
        FILE_METADATA(2),
        FILE_CHUNK(3),
        FILE_COMPLETE(4),
        TRANSFER_COMPLETE(5),
        CANCEL(6),
        ACKNOWLEDGEMENT(7);

        companion object {
            fun fromWireCode(code: Int): Type =
                values().firstOrNull { it.wireCode == code }
                    ?: throw IllegalArgumentException("Unknown Luo Share frame type")
        }
    }

    class Frame(val type: Type, val sequence: Long, payload: ByteArray) {
        private val content: ByteArray = payload.copyOf()
        val payload: ByteArray get() = content.copyOf()

        init {
            require(sequence >= 0L) { "Frame sequence must not be negative" }
            require(content.size <= MAX_PAYLOAD_BYTES) { "Frame payload exceeds the limit" }
        }
    }

    /**
     * Validates one independent sequence per direction of an authenticated session.
     * The first frame must use [firstSequence], and every later frame must be contiguous.
     */
    class SequenceGuard(firstSequence: Long = 0L) {
        private var nextSequence = firstSequence
        private var exhausted = false

        init {
            require(firstSequence >= 0L) { "First frame sequence must not be negative" }
        }

        @Synchronized
        fun accept(frame: Frame) {
            check(!exhausted) { "Frame sequence space is exhausted" }
            require(frame.sequence == nextSequence) { "Unexpected Luo Share frame sequence" }
            if (nextSequence == Long.MAX_VALUE) {
                exhausted = true
            } else {
                nextSequence += 1L
            }
        }
    }

    fun write(output: OutputStream, frame: Frame) {
        val payload = frame.payload
        require(payload.size <= MAX_PAYLOAD_BYTES) { "Frame payload exceeds the limit" }
        val data = DataOutputStream(output)
        data.writeInt(MAGIC)
        data.writeByte(VERSION)
        data.writeByte(frame.type.wireCode)
        data.writeLong(frame.sequence)
        data.writeInt(payload.size)
        data.write(payload)
    }

    fun read(input: InputStream): Frame {
        val data = DataInputStream(input)
        val magic = data.readInt()
        require(magic == MAGIC) { "Invalid Luo Share frame magic" }
        val version = data.readUnsignedByte()
        require(version == VERSION) { "Unsupported Luo Share frame version" }
        val type = Type.fromWireCode(data.readUnsignedByte())
        val sequence = data.readLong()
        require(sequence >= 0L) { "Invalid Luo Share frame sequence" }
        val payloadLength = data.readInt()
        require(payloadLength in 0..MAX_PAYLOAD_BYTES) { "Invalid Luo Share frame length" }
        val payload = ByteArray(payloadLength)
        data.readFully(payload)
        return Frame(type, sequence, payload)
    }
}
