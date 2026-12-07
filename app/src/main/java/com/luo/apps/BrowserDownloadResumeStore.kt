package com.luo.apps

import java.util.Base64

internal data class BrowserDownloadResumeRecord(
    val id: String,
    val url: String,
    val fileName: String,
    val mimeType: String,
    val bytesDownloaded: Long,
    val totalBytes: Long?,
    val validator: BrowserDownloadValidator,
    val updatedAt: Long
)

/** Small, bounded metadata store; partial file bytes remain in app-private storage. */
internal class BrowserDownloadResumeStore(
    private val storage: BrowserKeyValueStore,
    private val maxRecords: Int = 20,
    private val maxBytes: Long = BrowserDownloadClient.DEFAULT_MAX_BYTES
) {
    init {
        require(maxRecords in 1..100)
        require(maxBytes in 1..BrowserDownloadClient.DEFAULT_MAX_BYTES)
    }

    @Synchronized
    fun save(record: BrowserDownloadResumeRecord): Boolean {
        if (!isValid(record)) return false
        storage.putString(KEY_PREFIX + record.id, encode(record))
        prune()
        return true
    }

    @Synchronized
    fun get(id: String): BrowserDownloadResumeRecord? {
        if (!isValidId(id)) return null
        val key = KEY_PREFIX + id
        val raw = storage.getString(key) ?: return null
        val decoded = decode(raw)
        if (decoded == null || decoded.id != id || !isValid(decoded)) {
            storage.remove(key)
            return null
        }
        return decoded
    }

    @Synchronized
    fun all(): List<BrowserDownloadResumeRecord> = storage.keys(KEY_PREFIX)
        .mapNotNull { key ->
            val id = key.removePrefix(KEY_PREFIX)
            get(id)
        }
        .sortedByDescending { it.updatedAt }
        .take(maxRecords)

    @Synchronized
    fun remove(id: String) {
        if (isValidId(id)) storage.remove(KEY_PREFIX + id)
    }

    private fun isValid(record: BrowserDownloadResumeRecord): Boolean {
        if (!isValidId(record.id) || record.bytesDownloaded !in 1..maxBytes) return false
        if (record.totalBytes != null && record.totalBytes !in record.bytesDownloaded..maxBytes) return false
        if (record.updatedAt < 0L || record.validator.ifRangeValue().isNullOrBlank()) return false
        if (runCatching { BrowserDownloadPolicy.validateHttpsUrl(record.url) }.getOrNull() != record.url) return false
        if (BrowserDownloadPolicy.safeFileName(record.fileName) != record.fileName) return false
        if (BrowserDownloadPolicy.safeMimeType(record.mimeType) != record.mimeType) return false
        return true
    }

    private fun prune() {
        val keys = storage.keys(KEY_PREFIX)
        if (keys.size <= maxRecords) return
        keys.mapNotNull { key ->
            val record = decode(storage.getString(key) ?: return@mapNotNull null)
            if (record == null || !isValid(record)) {
                storage.remove(key)
                null
            } else key to record.updatedAt
        }.sortedBy { it.second }
            .take((keys.size - maxRecords).coerceAtLeast(0))
            .forEach { storage.remove(it.first) }
    }

    private fun encode(record: BrowserDownloadResumeRecord): String = listOf(
        record.id, record.url, record.fileName, record.mimeType,
        record.bytesDownloaded.toString(), record.totalBytes?.toString().orEmpty(),
        record.validator.etag.orEmpty(), record.validator.lastModified.orEmpty(),
        record.updatedAt.toString()
    ).joinToString(":") { encodeField(it) }

    private fun decode(raw: String): BrowserDownloadResumeRecord? {
        val fields = raw.split(':')
        if (fields.size != 9) return null
        val values = fields.map { decodeField(it) ?: return null }
        return BrowserDownloadResumeRecord(
            id = values[0],
            url = values[1],
            fileName = values[2],
            mimeType = values[3],
            bytesDownloaded = values[4].toLongOrNull() ?: return null,
            totalBytes = values[5].takeIf { it.isNotEmpty() }?.toLongOrNull() ?: if (values[5].isEmpty()) null else return null,
            validator = BrowserDownloadValidator(values[6].ifEmpty { null }, values[7].ifEmpty { null }),
            updatedAt = values[8].toLongOrNull() ?: return null
        )
    }

    private fun encodeField(value: String): String =
        Base64.getUrlEncoder().withoutPadding().encodeToString(value.toByteArray(Charsets.UTF_8))

    private fun decodeField(value: String): String? = try {
        String(Base64.getUrlDecoder().decode(value), Charsets.UTF_8)
    } catch (_: IllegalArgumentException) { null }

    private fun isValidId(id: String): Boolean = id.length in 1..80 && id.all { it.isLetterOrDigit() || it == '-' || it == '_' }

    private companion object {
        const val KEY_PREFIX = "download.resume."
    }
}
