package com.luo.apps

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
