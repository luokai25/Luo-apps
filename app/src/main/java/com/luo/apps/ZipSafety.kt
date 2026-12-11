package com.luo.apps

/**
 * Converts a ZIP entry name into safe, provider-independent path segments.
 * Rejects absolute paths, traversal, control characters and oversized paths
 * before any destination document is created.
 */
internal fun normalizeZipEntryPath(entryName: String): List<String> {
    require(entryName.isNotEmpty() && entryName.length <= 4096) { "Archive path is too long" }
    val normalized = entryName.replace('\\', '/')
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


/**
 * Reads a bounded, display-only ZIP listing. Stop decompression immediately
 * when a byte budget is exceeded; reads at most one overflow byte and never
 * advances to another entry after the budget is exceeded.
 */
internal fun readZipEntryPreview(source: java.io.InputStream): String {
    val maxTotalBytes = 2L * 1024 * 1024
    val maxEntryBytes = 1024L * 1024
    val maxEntries = 300
    val result = StringBuilder("Archive contents\n\n")
    var count = 0
    var totalBytes = 0L
    var stoppedForSize = false
    java.util.zip.ZipInputStream(source).use { zip ->
        var entry = zip.nextEntry
        while (entry != null && count < maxEntries) {
            count++
            val safeName = runCatching { normalizeZipEntryPath(entry.name).joinToString("/") }
                .getOrNull()?.takeIf { it.isNotEmpty() } ?: "[Unsafe path]"
            result.append(if (entry.isDirectory) "[Folder] " else "[File] ")
                .append(safeName.take(160)).append("\n")
            val buffer = ByteArray(8192)
            var entryBytes = 0L
            while (true) {
                // Read at most the remaining budget plus one byte. The extra byte
                // detects overflow without inflating an entire buffer past the cap.
                val remainingEntry = maxEntryBytes - entryBytes
                val remainingTotal = maxTotalBytes - totalBytes
                val readLimit = minOf(buffer.size.toLong(), minOf(remainingEntry, remainingTotal) + 1L).toInt()
                val read = zip.read(buffer, 0, readLimit)
                if (read < 0) break
                if (read == 0) continue
                entryBytes += read
                totalBytes += read
                if (entryBytes > maxEntryBytes || totalBytes > maxTotalBytes) {
                    stoppedForSize = true
                    break
                }
            }
            if (stoppedForSize) break
            zip.closeEntry()
            entry = zip.nextEntry
        }
        if (stoppedForSize) {
            result.append("\n[Preview stopped: archive expands beyond the 1 MB per-entry or 2 MB total preview limit]")
        } else if (entry != null && count >= maxEntries) {
            result.append("\n[Showing first 300 entries]")
        }
    }
    return if (count == 0) "This archive is empty." else result.toString()
}

/** Reject malformed directory entries that carry an unexpected data stream. */
internal fun requireZipDirectoryEntryEmpty(zip: java.util.zip.ZipInputStream) {
    require(zip.read() == -1) { "Directory archive entries cannot contain file data" }
}

/** Reads one ZIP entry without allowing decompression beyond its byte budget. */
internal fun readZipEntryLimited(zip: java.util.zip.ZipInputStream, maxBytes: Int): ByteArray {
    require(maxBytes >= 0) { "ZIP entry byte limit cannot be negative" }
    val output = java.io.ByteArrayOutputStream()
    val buffer = ByteArray(8192)
    var total = 0
    while (true) {
        // The single extra byte detects overflow without inflating a full buffer.
        val readLimit = minOf(buffer.size, maxBytes - total + 1)
        val read = zip.read(buffer, 0, readLimit)
        if (read < 0) break
        if (read == 0) continue
        total += read
        require(total <= maxBytes) { "ZIP entry exceeds the safe size limit" }
        output.write(buffer, 0, read)
    }
    return output.toByteArray()
}


/**
 * Returns a safe, portable, unique flat ZIP entry name. ZIPs created by Luo
 * Files contain selected files (not folder trees), so path separators are
 * rejected rather than interpreted as archive directories.
 */
internal fun uniqueZipEntryName(originalName: String, usedNames: MutableSet<String>): String {
    val parts = normalizeZipEntryPath(originalName)
    require(parts.size == 1 && !originalName.endsWith('/') && !originalName.endsWith('\\')) {
        "Only a single safe file name can be added to this archive"
    }
    val original = parts.single()
    val dot = original.lastIndexOf('.').takeIf { it > 0 }
    val base = if (dot == null) original else original.substring(0, dot)
    val extension = if (dot == null) "" else original.substring(dot)
    var candidate = original
    var suffix = 2
    while (!usedNames.add(candidate.lowercase(java.util.Locale.ROOT))) {
        candidate = "$base ($suffix)$extension"
        suffix++
        require(suffix <= 100_000) { "Too many duplicate archive file names" }
    }
    return candidate
}

