package com.luo.apps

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
        if (count == 0) continue
        if (total > maxBytes - count.toLong()) {
            throw IOException("Camera image exceeds the 64 MB processing limit")
        }
        output.write(buffer, 0, count)
        total += count
    }
    return total
}
