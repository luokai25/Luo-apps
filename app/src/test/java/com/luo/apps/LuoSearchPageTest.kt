package com.luo.apps

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LuoSearchPageTest {
    @Test fun rendersLuoOwnedSearchResultsAsOpenableHttpsLinks() {
        val result = LuoSearchResult(
            id = "result-1",
            url = "https://example.org/article",
            title = "Example result",
            snippet = "A page indexed by Luo Search.",
            score = 2.5
        )
        val html = LuoSearchPage.html("hello world", listOf(result))
        assertTrue(html.contains("Luo Search"))
        assertTrue(html.contains("hello world"))
        assertTrue(html.contains("Example result"))
        assertTrue(html.contains("https://example.org/article"))
        assertTrue(html.contains("A page indexed by Luo Search."))
        assertTrue(html.contains("results from Luo's index"))
        assertFalse(html.contains("google.com"))
        assertFalse(html.contains("duckduckgo.com"))
    }

    @Test fun rendersAnHonestUnavailableStateWhenTheLuoApiIsNotConfigured() {
        val html = LuoSearchPage.html("hello world", message = "Luo Search is not connected yet.")
        assertTrue(html.contains("Search is not ready"))
        assertTrue(html.contains("Luo Search is not connected yet."))
        assertFalse(html.contains("No matching pages found"))
    }

    @Test fun escapesUntrustedQueryAndResultTextBeforeEmbeddingInHtml() {
        val result = LuoSearchResult(
            id = "result-x",
            url = "https://example.org/?q=%3Cscript%3E",
            title = "<script>alert('x')</script>",
            snippet = "A & B",
            score = 1.0
        )
        val html = LuoSearchPage.html("<img src=x onerror='bad'>", listOf(result))
        assertFalse(html.contains("<img src=x"))
        assertFalse(html.contains("<script>alert"))
        assertTrue(html.contains("&lt;img"))
        assertTrue(html.contains("&lt;script&gt;"))
        assertTrue(html.contains("A &amp; B"))
        assertTrue(html.contains("&#39;x&#39;"))
    }

    @Test fun rendersLoadingAndEmptyStates() {
        val loading = LuoSearchPage.html("crawler", loading = true)
        val empty = LuoSearchPage.html("crawler")
        assertTrue(loading.contains("Searching Luo's index"))
        assertTrue(empty.contains("No matching pages found"))
    }
}
