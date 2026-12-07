package com.luo.apps

import java.security.MessageDigest
import java.util.Base64

internal data class BrowserVisit(
    val id: Long,
    val title: String,
    val url: String,
    val visitedAt: Long
)

internal data class BrowserBookmark(
    val title: String,
    val url: String,
    val addedAt: Long
)

/** Minimal persistence boundary so browser-library behavior can be tested without Android. */
internal interface BrowserKeyValueStore {
    fun getString(key: String): String?
    fun getLong(key: String, defaultValue: Long = 0L): Long
    fun putString(key: String, value: String)
    fun putLong(key: String, value: Long)
    fun remove(key: String)
    fun keys(prefix: String): Set<String>
}

internal class BrowserLibraryStore(
    private val storage: BrowserKeyValueStore,
    private val maxHistoryEntries: Int = 300,
    private val maxBookmarks: Int = 100
) {
    init {
        require(maxHistoryEntries in 1..5_000)
        require(maxBookmarks in 1..1_000)
    }

    @Synchronized
    fun recordVisit(title: String, url: String, visitedAt: Long): BrowserVisit? {
        val parsed = parseBrowserAddress(url) as? BrowserAddressResult.Open ?: return null
        if (parsed.url != url || !url.startsWith("https://", ignoreCase = true)) return null
        val safeTitle = title.trim().take(MAX_TITLE_LENGTH).ifBlank { url }
        val id = storage.getLong(NEXT_HISTORY_ID, 0L).let { current ->
            if (current == Long.MAX_VALUE) 1L else current + 1L
        }
        storage.putLong(NEXT_HISTORY_ID, id)
        storage.putString(historyKey(id), encodeRecord(safeTitle, url, visitedAt))
        pruneHistory()
        return BrowserVisit(id, safeTitle, url, visitedAt)
    }

    @Synchronized
    fun history(): List<BrowserVisit> = storage.keys(HISTORY_PREFIX)
        .mapNotNull { key ->
            val id = key.removePrefix(HISTORY_PREFIX).toLongOrNull() ?: return@mapNotNull null
            val value = storage.getString(key) ?: return@mapNotNull null
            val decoded = decodeRecord(value) ?: return@mapNotNull null
            BrowserVisit(id, decoded.first, decoded.second, decoded.third)
        }
        .sortedWith(compareByDescending<BrowserVisit> { it.visitedAt }.thenByDescending { it.id })
        .take(maxHistoryEntries)

    @Synchronized
    fun clearHistory() {
        storage.keys(HISTORY_PREFIX).forEach(storage::remove)
    }

    @Synchronized
    fun addBookmark(title: String, url: String, addedAt: Long): Boolean {
        val parsed = parseBrowserAddress(url) as? BrowserAddressResult.Open ?: return false
        if (parsed.url != url || !url.startsWith("https://", ignoreCase = true)) return false
        val key = bookmarkKey(url)
        val existing = storage.keys(BOOKMARK_PREFIX)
        if (key !in existing && existing.size >= maxBookmarks) return false
        val safeTitle = title.trim().take(MAX_TITLE_LENGTH).ifBlank { url }
        storage.putString(key, encodeRecord(safeTitle, url, addedAt))
        return true
    }

    @Synchronized
    fun removeBookmark(url: String): Boolean {
        val key = bookmarkKey(url)
        if (key !in storage.keys(BOOKMARK_PREFIX)) return false
        storage.remove(key)
        return true
    }

    @Synchronized
    fun isBookmarked(url: String): Boolean = bookmarkKey(url) in storage.keys(BOOKMARK_PREFIX)

    @Synchronized
    fun bookmarks(): List<BrowserBookmark> = storage.keys(BOOKMARK_PREFIX)
        .mapNotNull { key ->
            val value = storage.getString(key) ?: return@mapNotNull null
            val decoded = decodeRecord(value) ?: return@mapNotNull null
            BrowserBookmark(decoded.first, decoded.second, decoded.third)
        }
        .sortedByDescending { it.addedAt }

    private fun pruneHistory() {
        val keys = storage.keys(HISTORY_PREFIX)
        if (keys.size <= maxHistoryEntries) return
        keys.sortedBy { it.removePrefix(HISTORY_PREFIX).toLongOrNull() ?: Long.MIN_VALUE }
            .take(keys.size - maxHistoryEntries)
            .forEach(storage::remove)
    }

    private fun encodeRecord(title: String, url: String, timestamp: Long): String =
        listOf(encode(title), encode(url), timestamp.toString()).joinToString(":")

    private fun decodeRecord(value: String): Triple<String, String, Long>? {
        val fields = value.split(':', limit = 3)
        if (fields.size != 3) return null
        val title = decode(fields[0]) ?: return null
        val url = decode(fields[1]) ?: return null
        val timestamp = fields[2].toLongOrNull() ?: return null
        val parsed = parseBrowserAddress(url) as? BrowserAddressResult.Open ?: return null
        if (parsed.url != url || !url.startsWith("https://", ignoreCase = true)) return null
        return Triple(title.take(MAX_TITLE_LENGTH), url, timestamp)
    }

    private fun historyKey(id: Long) = HISTORY_PREFIX + id.toString().padStart(20, '0')

    private fun bookmarkKey(url: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(url.toByteArray(Charsets.UTF_8))
        val hex = digest.joinToString("") { "%02x".format(it) }
        return BOOKMARK_PREFIX + hex
    }

    private fun encode(value: String): String =
        Base64.getUrlEncoder().withoutPadding().encodeToString(value.toByteArray(Charsets.UTF_8))

    private fun decode(value: String): String? = try {
        String(Base64.getUrlDecoder().decode(value), Charsets.UTF_8)
    } catch (_: IllegalArgumentException) {
        null
    }

    private companion object {
        const val NEXT_HISTORY_ID = "history.next_id"
        const val HISTORY_PREFIX = "history.entry."
        const val BOOKMARK_PREFIX = "bookmark."
        const val MAX_TITLE_LENGTH = 200
    }
}
