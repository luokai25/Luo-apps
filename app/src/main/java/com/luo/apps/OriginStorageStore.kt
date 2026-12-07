package com.luo.apps

import java.nio.charset.StandardCharsets

/**
 * Bounded, process-memory storage prototype for localStorage/sessionStorage semantics.
 *
 * This store deliberately has no disk adapter. A PERSISTENT grant describes the
 * browser lifetime policy, not durable persistence in this prototype. The host
 * must not expose this class to web content until renderer access is mediated by
 * trusted, live-document grants.
 */
internal class OriginStorageStore(
    private val maxBytesPerBucket: Int = DEFAULT_MAX_BYTES_PER_BUCKET,
    private val maxBytesTotal: Int = DEFAULT_MAX_BYTES_TOTAL,
    private val maxEntriesPerBucket: Int = DEFAULT_MAX_ENTRIES_PER_BUCKET,
    private val maxKeyBytes: Int = DEFAULT_MAX_KEY_BYTES,
    private val maxValueBytes: Int = DEFAULT_MAX_VALUE_BYTES
) {
    private data class Entry(val value: String, val bytes: Int)
    private val buckets = LinkedHashMap<StorageBucketKey, LinkedHashMap<String, Entry>>()
    private val bucketBytes = HashMap<StorageBucketKey, Int>()
    private var totalBytes = 0

    init {
        require(maxBytesPerBucket > 0)
        require(maxBytesTotal >= maxBytesPerBucket)
        require(maxEntriesPerBucket > 0)
        require(maxKeyBytes > 0 && maxValueBytes > 0)
    }

    @Synchronized
    fun get(grant: StorageAccessGrant, key: String): String? {
        if (!isSupportedGrant(grant) || !isValidKey(key)) return null
        return buckets[grant.bucket]?.get(key)?.value
    }

    /** Returns false without modifying existing data if validation or quota checks fail. */
    @Synchronized
    fun put(grant: StorageAccessGrant, key: String, value: String): Boolean {
        if (!isSupportedGrant(grant) || !isValidKey(key)) return false
        val keyBytes = utf8Size(key)
        val valueBytes = utf8Size(value)
        if (valueBytes > maxValueBytes) return false
        val entryBytes = keyBytes + valueBytes
        val current = buckets[grant.bucket]
        val old = current?.get(key)
        val nextBucketBytes = (bucketBytes[grant.bucket] ?: 0) - (old?.bytes ?: 0) + entryBytes
        val nextTotalBytes = totalBytes - (old?.bytes ?: 0) + entryBytes
        val nextCount = (current?.size ?: 0) + (if (old == null) 1 else 0)
        if (nextBucketBytes > maxBytesPerBucket || nextTotalBytes > maxBytesTotal || nextCount > maxEntriesPerBucket) return false

        val target = current ?: LinkedHashMap<String, Entry>().also { buckets[grant.bucket] = it }
        target[key] = Entry(value, entryBytes)
        bucketBytes[grant.bucket] = nextBucketBytes
        totalBytes = nextTotalBytes
        return true
    }

    @Synchronized
    fun remove(grant: StorageAccessGrant, key: String): Boolean {
        if (!isSupportedGrant(grant) || !isValidKey(key)) return false
        val entries = buckets[grant.bucket] ?: return false
        val removed = entries.remove(key) ?: return false
        subtractBytes(grant.bucket, removed.bytes)
        removeBucketIfEmpty(grant.bucket, entries)
        return true
    }

    @Synchronized
    fun clear(grant: StorageAccessGrant): Boolean {
        if (!isSupportedGrant(grant)) return false
        val removed = buckets.remove(grant.bucket) ?: return true
        totalBytes -= bucketBytes.remove(grant.bucket) ?: 0
        check(totalBytes >= 0) { "Storage byte accounting underflow" }
        return removed.isNotEmpty()
    }

    /** Purges every area and partition associated with one private browsing session. */
    @Synchronized
    fun purgePrivateSession(privateSessionId: String): Int {
        if (!isValidPrivateSessionId(privateSessionId)) return 0
        val matching = buckets.keys.filter { it.privateSessionId == privateSessionId }
        matching.forEach { bucket ->
            totalBytes -= bucketBytes.remove(bucket) ?: 0
            buckets.remove(bucket)
        }
        check(totalBytes >= 0) { "Storage byte accounting underflow" }
        return matching.size
    }

    /** Removes tab-scoped sessionStorage when a tab is permanently closed. */
    @Synchronized
    fun closeTabSession(tabId: Long, privateSessionId: String? = null): Int {
        if (tabId <= 0L || (privateSessionId != null && !isValidPrivateSessionId(privateSessionId))) return 0
        val matching = buckets.keys.filter {
            it.area == WebStorageArea.SESSION_STORAGE &&
                it.tabId == tabId &&
                it.privateSessionId == privateSessionId
        }
        matching.forEach { bucket ->
            totalBytes -= bucketBytes.remove(bucket) ?: 0
            buckets.remove(bucket)
        }
        check(totalBytes >= 0) { "Storage byte accounting underflow" }
        return matching.size
    }

    @Synchronized
    fun usageBytes(): Int = totalBytes

    @Synchronized
    fun bucketUsageBytes(grant: StorageAccessGrant): Int =
        if (isSupportedGrant(grant)) bucketBytes[grant.bucket] ?: 0 else 0

    @Synchronized
    fun entryCount(grant: StorageAccessGrant): Int =
        if (isSupportedGrant(grant)) buckets[grant.bucket]?.size ?: 0 else 0

    private fun isSupportedGrant(grant: StorageAccessGrant): Boolean {
        val bucket = grant.bucket
        if (bucket.area != WebStorageArea.LOCAL_STORAGE && bucket.area != WebStorageArea.SESSION_STORAGE) return false
        if (bucket.privateSessionId != null && !isValidPrivateSessionId(bucket.privateSessionId)) return false
        if (bucket.area == WebStorageArea.SESSION_STORAGE) {
            if (bucket.tabId == null || bucket.tabId <= 0L) return false
            val expected = if (bucket.privateSessionId == null) StorageLifetime.TAB_SESSION else StorageLifetime.MEMORY_ONLY
            if (grant.lifetime != expected) return false
        } else {
            if (bucket.tabId != null) return false
            val expected = if (bucket.privateSessionId == null) StorageLifetime.PERSISTENT else StorageLifetime.MEMORY_ONLY
            if (grant.lifetime != expected) return false
        }
        return true
    }

    private fun isValidPrivateSessionId(value: String): Boolean =
        value.isNotBlank() && value.length <= StorageIsolationPolicy.MAX_PRIVATE_SESSION_ID_LENGTH

    private fun isValidKey(key: String): Boolean =
        key.isNotEmpty() && utf8Size(key) <= maxKeyBytes

    private fun subtractBytes(bucket: StorageBucketKey, bytes: Int) {
        val next = (bucketBytes[bucket] ?: 0) - bytes
        check(next >= 0) { "Storage bucket byte accounting underflow" }
        totalBytes -= bytes
        check(totalBytes >= 0) { "Storage byte accounting underflow" }
        if (next == 0) bucketBytes.remove(bucket) else bucketBytes[bucket] = next
    }

    private fun removeBucketIfEmpty(bucket: StorageBucketKey, entries: Map<String, Entry>) {
        if (entries.isEmpty()) {
            buckets.remove(bucket)
            bucketBytes.remove(bucket)
        }
    }

    private fun utf8Size(value: String): Int = value.toByteArray(StandardCharsets.UTF_8).size

    companion object {
        const val DEFAULT_MAX_BYTES_PER_BUCKET = 5 * 1024 * 1024
        const val DEFAULT_MAX_BYTES_TOTAL = 20 * 1024 * 1024
        const val DEFAULT_MAX_ENTRIES_PER_BUCKET = 10_000
        const val DEFAULT_MAX_KEY_BYTES = 1_024
        const val DEFAULT_MAX_VALUE_BYTES = 1 * 1024 * 1024
    }
}
