package com.luo.apps

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LuoSearchClientTest {
    @Test fun acceptsOnlyHttpsResultLinksOnDnsHostnames() {
        assertTrue(LuoSearchClient.isSafeResultUrl("https://example.org/path?q=luo"))
        assertFalse(LuoSearchClient.isSafeResultUrl("http://example.org/path"))
        assertFalse(LuoSearchClient.isSafeResultUrl("javascript:alert(1)"))
        assertFalse(LuoSearchClient.isSafeResultUrl("https://user:pass@example.org/"))
        assertFalse(LuoSearchClient.isSafeResultUrl("https://127.0.0.1/admin"))
        assertFalse(LuoSearchClient.isSafeResultUrl("https://[::1]/"))
        assertFalse(LuoSearchClient.isSafeResultUrl("https://example.org:0/"))
    }

    @Test fun rejectsOversizedResultUrls() {
        assertFalse(LuoSearchClient.isSafeResultUrl("https://example.org/" + "a".repeat(8_200)))
    }
}
