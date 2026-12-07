package com.luo.apps

import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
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
}
