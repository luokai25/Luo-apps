package com.luo.apps

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class OriginStorageStoreTest {
    private val policy = StorageIsolationPolicy()

    private fun grant(
        area: WebStorageArea = WebStorageArea.LOCAL_STORAGE,
        tabId: Long = 1,
        privateSessionId: String? = null
    ) = policy.authorize("https://shop.example", "https://shop.example", area, tabId, privateSessionId)!!

    @Test fun storesAndReplacesValuesWithExactAccounting() {
        val store = OriginStorageStore(maxBytesPerBucket = 128, maxBytesTotal = 256, maxKeyBytes = 32, maxValueBytes = 64)
        val g = grant()
        assertTrue(store.put(g, "theme", "ice"))
        assertEquals("ice", store.get(g, "theme"))
        assertEquals(8, store.usageBytes())
        assertTrue(store.put(g, "theme", "dark"))
        assertEquals(9, store.usageBytes())
        assertEquals(1, store.entryCount(g))
        assertTrue(store.remove(g, "theme"))
        assertEquals(0, store.usageBytes())
        assertNull(store.get(g, "theme"))
    }

    @Test fun isolatesDifferentOriginsAndTopLevelPartitions() {
        val store = OriginStorageStore()
        val first = grant()
        val otherOwner = policy.authorize("https://shop.example", "https://cdn.example", WebStorageArea.LOCAL_STORAGE, 1)!!
        val otherTop = policy.authorize("https://news.example", "https://shop.example", WebStorageArea.LOCAL_STORAGE, 1)!!
        assertTrue(store.put(first, "token", "one"))
        assertNull(store.get(otherOwner, "token"))
        assertNull(store.get(otherTop, "token"))
    }

    @Test fun rejectsOversizedWritesWithoutChangingExistingValue() {
        val store = OriginStorageStore(maxBytesPerBucket = 16, maxBytesTotal = 32, maxKeyBytes = 8, maxValueBytes = 12)
        val g = grant()
        assertTrue(store.put(g, "k", "old"))
        assertFalse(store.put(g, "k", "x".repeat(13)))
        assertFalse(store.put(g, "long-key!", "x"))
        assertFalse(store.put(g, "", "x"))
        assertEquals("old", store.get(g, "k"))
        assertEquals(4, store.usageBytes())
    }

    @Test fun quotaFailureDoesNotEvictExistingEntries() {
        val store = OriginStorageStore(maxBytesPerBucket = 9, maxBytesTotal = 20, maxKeyBytes = 8, maxValueBytes = 8)
        val g = grant()
        assertTrue(store.put(g, "a", "1234"))
        assertFalse(store.put(g, "b", "1234"))
        assertEquals("1234", store.get(g, "a"))
        assertNull(store.get(g, "b"))
    }

    @Test fun entryCountQuotaIsEnforced() {
        val store = OriginStorageStore(maxBytesPerBucket = 100, maxBytesTotal = 200, maxEntriesPerBucket = 1)
        val g = grant()
        assertTrue(store.put(g, "a", "1"))
        assertFalse(store.put(g, "b", "2"))
        assertTrue(store.put(g, "a", "2"))
        assertEquals(1, store.entryCount(g))
    }

    @Test fun sessionStorageIsTabScopedAndRemovedWhenTabCloses() {
        val store = OriginStorageStore()
        val first = grant(WebStorageArea.SESSION_STORAGE, tabId = 10)
        val second = grant(WebStorageArea.SESSION_STORAGE, tabId = 11)
        assertTrue(store.put(first, "draft", "one"))
        assertTrue(store.put(second, "draft", "two"))
        assertEquals("one", store.get(first, "draft"))
        assertEquals("two", store.get(second, "draft"))
        assertEquals(1, store.closeTabSession(10))
        assertNull(store.get(first, "draft"))
        assertEquals("two", store.get(second, "draft"))
    }

    @Test fun privateSessionPurgeRemovesAllItsBucketsOnly() {
        val store = OriginStorageStore()
        val privateLocal = grant(privateSessionId = "private-1")
        val privateSession = grant(WebStorageArea.SESSION_STORAGE, tabId = 4, privateSessionId = "private-1")
        val otherPrivate = grant(privateSessionId = "private-2")
        val regular = grant()
        assertTrue(store.put(privateLocal, "a", "1"))
        assertTrue(store.put(privateSession, "b", "2"))
        assertTrue(store.put(otherPrivate, "c", "3"))
        assertTrue(store.put(regular, "d", "4"))
        assertEquals(2, store.purgePrivateSession("private-1"))
        assertNull(store.get(privateLocal, "a"))
        assertNull(store.get(privateSession, "b"))
        assertEquals("3", store.get(otherPrivate, "c"))
        assertEquals("4", store.get(regular, "d"))
    }

    @Test fun rejectsUnsupportedStorageAreasAndInconsistentLifetimes() {
        val store = OriginStorageStore()
        val partition = policy.keyFor("https://shop.example", "https://shop.example")!!
        val forgedCookiesGrant = StorageAccessGrant(
            StorageBucketKey(partition, WebStorageArea.COOKIES, null, null),
            StorageLifetime.PERSISTENT
        )
        assertFalse(store.put(forgedCookiesGrant, "session", "x"))
        val normal = grant()
        val forgedLifetime = StorageAccessGrant(normal.bucket, StorageLifetime.MEMORY_ONLY)
        assertFalse(store.put(forgedLifetime, "key", "value"))
    }

    @Test fun clearAndInvalidTabCleanupAreSafe() {
        val store = OriginStorageStore()
        val g = grant()
        assertTrue(store.put(g, "a", "b"))
        assertTrue(store.clear(g))
        assertEquals(0, store.usageBytes())
        assertEquals(0, store.closeTabSession(0))
        assertEquals(0, store.purgePrivateSession(" "))
    }

    @Test fun countsUtf8BytesRatherThanUtf16Characters() {
        val store = OriginStorageStore(maxBytesPerBucket = 32, maxBytesTotal = 64, maxKeyBytes = 8, maxValueBytes = 16)
        val g = grant()
        assertTrue(store.put(g, "k", "🌍"))
        assertEquals(5, store.usageBytes())
    }
}
