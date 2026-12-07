package com.luo.apps

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class StorageIsolationPolicyTest {
    private val policy = StorageIsolationPolicy()
    @Test fun sameTopLevelAndOwnerOriginSharePartition() {
        val key = policy.keyFor("https://shop.example", "https://shop.example/cart")!!
        assertTrue(policy.evaluate("https://shop.example/home", "https://shop.example/item", key, WebStorageArea.LOCAL_STORAGE).allowed)
    }
    @Test fun differentTopLevelSitesGetDifferentPartitionsForSameEmbeddedOrigin() {
        val fromA = policy.keyFor("https://news.example", "https://login.identity.test")!!
        val fromB = policy.keyFor("https://social.example", "https://login.identity.test")!!
        assertFalse(fromA == fromB)
        assertFalse(policy.evaluate("https://social.example", "https://login.identity.test", fromA, WebStorageArea.COOKIES).allowed)
    }
    @Test fun differentFrameOriginsCannotReusePartition() {
        val key = policy.keyFor("https://portal.example", "https://ads.example")!!
        assertFalse(policy.evaluate("https://portal.example", "https://tracker.example", key, WebStorageArea.INDEXED_DB).allowed)
    }
    @Test fun schemeAndPortArePartOfStorageOrigin() {
        val secure = policy.keyFor("https://app.example", "https://app.example")!!
        assertFalse(policy.evaluate("http://app.example", "http://app.example", secure, WebStorageArea.CACHE_STORAGE).allowed)
        val customPort = policy.keyFor("https://app.example:8443", "https://app.example:8443")!!
        assertFalse(policy.evaluate("https://app.example", "https://app.example", customPort, WebStorageArea.SERVICE_WORKERS).allowed)
    }
    @Test fun invalidAndNonHttpContextsCannotCreatePartitions() {
        assertNull(policy.keyFor("file:///tmp/page", "https://example.com"))
        assertNull(policy.keyFor("https://example.com", "javascript:alert(1)"))
    }
    @Test fun everyStorageAreaUsesTheSameIsolationBoundary() {
        val trusted = policy.keyFor("https://a.example", "https://b.example")!!
        WebStorageArea.values().forEach { area ->
            assertTrue(policy.evaluate("https://a.example", "https://b.example", trusted, area).allowed)
            val foreign = policy.keyFor("https://other.example", "https://b.example")!!
            assertFalse(policy.evaluate("https://a.example", "https://b.example", foreign, area).allowed)
        }
    }
    @Test fun onlyImplementedStorageAreasReceiveAuthorizationGrants() {
        val local = policy.authorize("https://a.example", "https://a.example", WebStorageArea.LOCAL_STORAGE, 1)
        val session = policy.authorize("https://a.example", "https://a.example", WebStorageArea.SESSION_STORAGE, 1)
        assertEquals(StorageLifetime.PERSISTENT, local?.lifetime)
        assertEquals(StorageLifetime.TAB_SESSION, session?.lifetime)
        listOf(WebStorageArea.COOKIES, WebStorageArea.INDEXED_DB, WebStorageArea.CACHE_STORAGE, WebStorageArea.SERVICE_WORKERS).forEach { area ->
            assertNull("Unexpected grant for $area", policy.authorize("https://a.example", "https://a.example", area, 1))
        }
    }
    @Test fun sessionStorageIsPartitionedPerTab() {
        val tabOne = policy.authorize("https://a.example", "https://a.example", WebStorageArea.SESSION_STORAGE, 1)!!
        val tabTwo = policy.authorize("https://a.example", "https://a.example", WebStorageArea.SESSION_STORAGE, 2)!!
        assertEquals(StorageLifetime.TAB_SESSION, tabOne.lifetime)
        assertFalse(tabOne.bucket == tabTwo.bucket)
    }
    @Test fun localStorageDoesNotAccidentallySplitByTab() {
        val tabOne = policy.authorize("https://a.example", "https://a.example", WebStorageArea.LOCAL_STORAGE, 1)!!
        val tabTwo = policy.authorize("https://a.example", "https://a.example", WebStorageArea.LOCAL_STORAGE, 2)!!
        assertEquals(StorageLifetime.PERSISTENT, tabOne.lifetime)
        assertEquals(tabOne.bucket, tabTwo.bucket)
    }
    @Test fun privateBucketsAreMemoryOnlyAndSeparateFromNormalBrowsing() {
        val regular = policy.authorize("https://a.example", "https://a.example", WebStorageArea.LOCAL_STORAGE, 1)!!
        val privateA = policy.authorize("https://a.example", "https://a.example", WebStorageArea.LOCAL_STORAGE, 2, "private-session-a")!!
        val privateB = policy.authorize("https://a.example", "https://a.example", WebStorageArea.LOCAL_STORAGE, 3, "private-session-b")!!
        assertEquals(StorageLifetime.MEMORY_ONLY, privateA.lifetime)
        assertFalse(regular.bucket == privateA.bucket)
        assertFalse(privateA.bucket == privateB.bucket)
    }
    @Test fun privateSessionStorageRemainsTabScopedInsidePrivateSession() {
        val one = policy.authorize("https://a.example", "https://a.example", WebStorageArea.SESSION_STORAGE, 1, "private-session")!!
        val two = policy.authorize("https://a.example", "https://a.example", WebStorageArea.SESSION_STORAGE, 2, "private-session")!!
        assertEquals(StorageLifetime.MEMORY_ONLY, one.lifetime)
        assertFalse(one.bucket == two.bucket)
    }
    @Test fun invalidTabAndPrivateSessionIdentifiersAreRejected() {
        assertNull(policy.authorize("https://a.example", "https://a.example", WebStorageArea.SESSION_STORAGE, 0))
        assertNull(policy.authorize("https://a.example", "https://a.example", WebStorageArea.LOCAL_STORAGE, 1, " "))
        assertNull(policy.authorize("https://a.example", "https://a.example", WebStorageArea.LOCAL_STORAGE, 1, "x".repeat(129)))
        assertNull(policy.authorize("javascript:alert(1)", "https://a.example", WebStorageArea.LOCAL_STORAGE, 1))
    }
}
