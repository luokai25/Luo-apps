package com.luo.apps

/**
 * Converts a ZIP entry name into safe, provider-independent path segments.
 * Rejects absolute paths, traversal, control characters and oversized paths
 * before any destination document is created.
 */
internal fun normalizeZipEntryPath(entryName: String): List<String> {
    require(entryName.isNotEmpty() && entryName.length <= 4096) { "Archive path is too long" }
    val normalized = entryName.replace('\\\\', '/')
    require(!normalized.startsWith('/')) { "Absolute archive paths are not allowed" }
    val segments = normalized.split('/').filter { it.isNotEmpty() && it != "." }
    require(segments.size <= 64) { "Archive folder nesting is too deep" }
    require(segments.none { segment ->
        segment == ".." ||
            segment.contains(':') ||
            segment.any { it.code < 0x20 || it.code == 0x7f } ||
            segment.toByteArray(Charsets.UTF_8).size > 255
    }) { "Unsafe or oversized archive path rejected" }
    require(segments.joinToString("/").toByteArray(Charsets.UTF_8).size <= 4096) {
        "Archive path is too long"
    }
    return segments
}
