package com.luo.apps

import android.content.Context
import androidx.documentfile.provider.DocumentFile

/**
 * Verifies the container signature of a staged conversion output before it is
 * counted as successful. Extensions and provider MIME labels are not proof.
 */
internal fun hasLuoExpectedFileSignature(format: String, prefix: ByteArray): Boolean {
    fun matches(offset: Int, expected: IntArray): Boolean =
        expected.indices.all { index ->
            offset + index < prefix.size && (prefix[offset + index].toInt() and 0xFF) == expected[index]
        }

    return when (format.trim().lowercase()) {
        "jpg", "jpeg" -> prefix.size >= 3 && matches(0, intArrayOf(0xFF, 0xD8, 0xFF))
        "png" -> prefix.size >= 8 && matches(0, intArrayOf(0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A))
        "webp" -> prefix.size >= 12 &&
            matches(0, intArrayOf(0x52, 0x49, 0x46, 0x46)) &&
            matches(8, intArrayOf(0x57, 0x45, 0x42, 0x50))
        "pdf" -> prefix.size >= 5 && matches(0, intArrayOf(0x25, 0x50, 0x44, 0x46, 0x2D))
        else -> false
    }
}

/** Checks both the header and format-specific end/container length, rejecting truncated outputs. */
internal fun hasLuoCompleteFileStructure(
    format: String,
    prefix: ByteArray,
    suffix: ByteArray,
    totalBytes: Long
): Boolean {
    if (totalBytes <= 0L || !hasLuoExpectedFileSignature(format, prefix)) return false
    return when (format.trim().lowercase()) {
        "jpg", "jpeg" ->
            totalBytes >= 4L && suffix.size >= 2 &&
                (suffix[suffix.size - 2].toInt() and 0xFF) == 0xFF &&
                (suffix[suffix.size - 1].toInt() and 0xFF) == 0xD9

        "png" -> {
            val marker = byteArrayOf(0, 0, 0, 0, 0x49, 0x45, 0x4E, 0x44)
            suffix.size >= 12 && marker.indices.all { suffix[suffix.size - 12 + it] == marker[it] } &&
                totalBytes >= 20L
        }

        "webp" -> {
            if (prefix.size < 12) false else {
                val riffPayloadSize = (prefix[4].toLong() and 0xFF) or
                    ((prefix[5].toLong() and 0xFF) shl 8) or
                    ((prefix[6].toLong() and 0xFF) shl 16) or
                    ((prefix[7].toLong() and 0xFF) shl 24)
                riffPayloadSize + 8L == totalBytes && totalBytes >= 20L
            }
        }

        "pdf" -> {
            val marker = byteArrayOf(0x25, 0x25, 0x45, 0x4F, 0x46)
            totalBytes >= 15L && suffix.indices.windowed(marker.size).any { window ->
                window.indices.all { suffix[window[it]] == marker[it] }
            }
        }

        else -> false
    }
}

/** Reopens the saved SAF document and validates its full byte stream without loading it into memory. */
internal fun verifyLuoOutputSignature(context: Context, output: DocumentFile, format: String): Boolean {
    val stream = runCatching { context.contentResolver.openInputStream(output.uri) }.getOrNull() ?: return false
    return runCatching {
        stream.use { input ->
            val prefix = ByteArray(12)
            var prefixSize = 0
            val tail = ByteArray(1024)
            var tailSize = 0
            var tailCursor = 0
            var totalBytes = 0L
            val buffer = ByteArray(32 * 1024)

            while (true) {
                val read = input.read(buffer)
                if (read < 0) break
                if (read == 0) {
                    val single = input.read()
                    if (single < 0) break
                    if (totalBytes == Long.MAX_VALUE) return@use false
                    if (prefixSize < prefix.size) prefix[prefixSize++] = single.toByte()
                    tail[tailCursor] = single.toByte()
                    tailCursor = (tailCursor + 1) % tail.size
                    if (tailSize < tail.size) tailSize++
                    totalBytes++
                    continue
                }
                if (totalBytes > Long.MAX_VALUE - read) return@use false
                val prefixCopy = minOf(read, prefix.size - prefixSize)
                if (prefixCopy > 0) {
                    buffer.copyInto(prefix, prefixSize, 0, prefixCopy)
                    prefixSize += prefixCopy
                }
                for (index in 0 until read) {
                    tail[tailCursor] = buffer[index]
                    tailCursor = (tailCursor + 1) % tail.size
                    if (tailSize < tail.size) tailSize++
                }
                totalBytes += read
            }

            val orderedTail = ByteArray(tailSize) { index ->
                val start = if (tailSize == tail.size) tailCursor else 0
                tail[(start + index) % tail.size]
            }
            hasLuoCompleteFileStructure(format, prefix.copyOf(prefixSize), orderedTail, totalBytes)
        }
    }.getOrDefault(false)
}
