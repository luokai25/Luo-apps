package com.luo.apps

import java.io.FilterOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream

/** Bounded streaming copy for temporary Camera originals and replacements. */
internal const val CAMERA_EMULATION_MAX_FILE_BYTES = 64L * 1024L * 1024L

internal fun copyCameraEmulationStreamBounded(
    input: InputStream,
    output: OutputStream,
    maxBytes: Long = CAMERA_EMULATION_MAX_FILE_BYTES
): Long {
    require(maxBytes > 0L) { "Maximum copy size must be positive" }
    val buffer = ByteArray(64 * 1024)
    var total = 0L
    while (true) {
        val count = input.read(buffer)
        if (count < 0) break
        if (count == 0) {
            val single = input.read()
            if (single < 0) break
            if (total >= maxBytes) throw IOException("Camera image exceeds the 64 MB processing limit")
            output.write(single)
            total++
            continue
        }

        val remaining = maxBytes - total
        if (count.toLong() > remaining) {
            // Preserve the complete allowed prefix before rejecting the oversized
            // stream. Callers can safely clean up or restore from this bounded copy.
            if (remaining > 0L) {
                val allowed = remaining.toInt()
                output.write(buffer, 0, allowed)
                total += remaining
            }
            throw IOException("Camera image exceeds the 64 MB processing limit")
        }
        output.write(buffer, 0, count)
        total += count
    }
    return total
}

/** Prevents Bitmap.compress from creating an oversized temporary JPEG on disk. */
internal class CameraEmulationBoundedOutputStream(
    output: OutputStream,
    private val maxBytes: Long = CAMERA_EMULATION_MAX_FILE_BYTES
) : FilterOutputStream(output) {
    private var written = 0L

    init { require(maxBytes > 0L) { "Maximum output size must be positive" } }

    override fun write(value: Int) {
        if (written >= maxBytes) throw IOException("Camera image exceeds the 64 MB processing limit")
        out.write(value)
        written++
    }

    override fun write(buffer: ByteArray, offset: Int, length: Int) {
        if (offset < 0 || length < 0 || offset > buffer.size - length) {
            throw IndexOutOfBoundsException("Invalid output buffer range")
        }
        if (written > maxBytes - length.toLong()) {
            throw IOException("Camera image exceeds the 64 MB processing limit")
        }
        out.write(buffer, offset, length)
        written += length
    }
}
