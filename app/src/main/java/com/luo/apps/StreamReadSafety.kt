package com.luo.apps

import java.io.InputStream

/**
 * Reads a non-empty chunk even when a broken content-provider stream returns
 * zero for a bulk read. A zero result from a non-empty read must not make a
 * transfer loop spin forever or make a preview silently truncate.
 */
internal fun readStreamChunkSafely(
    input: InputStream,
    buffer: ByteArray,
    length: Int = buffer.size
): Int {
    require(length in 1..buffer.size) { "Read length must fit the non-empty buffer" }
    val count = input.read(buffer, 0, length)
    if (count != 0) return count

    val singleByte = input.read()
    if (singleByte < 0) return -1
    buffer[0] = singleByte.toByte()
    return 1
}
