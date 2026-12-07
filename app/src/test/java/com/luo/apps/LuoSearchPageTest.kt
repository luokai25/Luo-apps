package com.luo.apps

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LuoSearchPageTest {
    @Test fun rendersLuoOwnedSearchShellWithoutThirdPartySearchUrls() {
        val html = LuoSearchPage.html("hello world")
        assertTrue(html.contains("Luo Search"))
        assertTrue(html.contains("hello world"))
        assertTrue(html.contains("independent search index is in development"))
        assertFalse(html.contains("google.com"))
        assertFalse(html.contains("duckduckgo.com"))
    }

    @Test fun escapesUntrustedQueryBeforeEmbeddingInHtml() {
        val html = LuoSearchPage.html("<script>alert('x')</script>")
        assertFalse(html.contains("<script>alert"))
        assertTrue(html.contains("&lt;script&gt;"))
        assertTrue(html.contains("&#39;x&#39;"))
    }
}
