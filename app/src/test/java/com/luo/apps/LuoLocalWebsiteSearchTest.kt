package com.luo.apps

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LuoLocalWebsiteSearchTest {
    @Test fun catalogContainsHundredsOfSitesAndHttpsSearchResults() {
        assertTrue(browserWebsiteCatalogSize() >= 200)
        val results = searchBrowserWebsiteCatalog("https")
        assertTrue(results.isNotEmpty())
        assertTrue(results.all { it.url.startsWith("https://") })
        assertEquals(results.size, results.map { it.url }.toSet().size)
    }

    @Test fun findsPopularSitesByNameAndArabicAlias() {
        assertEquals("YouTube", searchBrowserWebsiteCatalog("youtube").first().title)
        assertEquals("YouTube", searchBrowserWebsiteCatalog("يوتيوب").first().title)
        assertEquals("Spotify", searchBrowserWebsiteCatalog("spotify").first().title)
    }

    @Test fun categoryAndUnknownQueriesAreHandled() {
        assertTrue(searchBrowserWebsiteCatalog("AI").any { it.title == "ChatGPT" })
        assertTrue(searchBrowserWebsiteCatalog("music").any { it.title == "Spotify" })
        assertTrue(searchBrowserWebsiteCatalog("not-a-real-luo-site").isEmpty())
        assertTrue(searchBrowserWebsiteCatalog("   ").isEmpty())
        assertTrue(searchBrowserWebsiteCatalog("x".repeat(513)).isEmpty())
        assertTrue(searchBrowserWebsiteCatalog("youtube", limit = 0).isEmpty())
    }
}
