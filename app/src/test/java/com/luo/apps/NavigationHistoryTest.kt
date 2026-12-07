package com.luo.apps

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class NavigationHistoryTest {
    private fun entry(url: String) = NavigationEntry(url, url.substringAfter("://"))

    @Test fun startsEmptyAndCannotMove() {
        val history = NavigationHistory()
        assertEquals(null, history.current)
        assertFalse(history.canGoBack)
        assertFalse(history.canGoForward)
        assertSame(history, history.back())
        assertSame(history, history.forward())
    }

    @Test fun navigationBuildsBackAndForwardHistory() {
        val first = NavigationHistory().navigate(entry("https://one.example"))
        val second = first.navigate(entry("https://two.example"))
        val third = second.navigate(entry("https://three.example"))

        assertEquals("https://three.example", third.current?.url)
        assertTrue(third.canGoBack)
        assertFalse(third.canGoForward)

        val back = third.back()
        assertEquals("https://two.example", back.current?.url)
        assertTrue(back.canGoBack)
        assertTrue(back.canGoForward)
        assertEquals("https://three.example", back.forward().current?.url)
    }

    @Test fun newNavigationDiscardsForwardBranch() {
        val history = NavigationHistory()
            .navigate(entry("https://one.example"))
            .navigate(entry("https://two.example"))
            .navigate(entry("https://three.example"))
            .back()
            .navigate(entry("https://replacement.example"))

        assertEquals(
            listOf("https://one.example", "https://two.example", "https://replacement.example"),
            history.entries.map { it.url }
        )
        assertFalse(history.canGoForward)
    }

    @Test fun repeatedCurrentUrlDoesNotDuplicateEntry() {
        val history = NavigationHistory()
            .navigate(NavigationEntry("https://one.example", "Old title"))
            .navigate(NavigationEntry("https://one.example", "New title"))

        assertEquals(1, history.entries.size)
        assertEquals("New title", history.current?.title)
    }

    @Test fun historyIsBoundedToConfiguredMaximum() {
        val history = (1..5).fold(NavigationHistory(maxEntries = 3)) { state, index ->
            state.navigate(entry("https://$index.example"))
        }

        assertEquals(
            listOf("https://3.example", "https://4.example", "https://5.example"),
            history.entries.map { it.url }
        )
        assertEquals("https://5.example", history.current?.url)
        assertTrue(history.canGoBack)
    }

    @Test fun separateTabsKeepIndependentHistory() {
        val firstTab = NavigationHistory().navigate(entry("https://one.example"))
        val secondTab = NavigationHistory().navigate(entry("https://other.example"))

        assertEquals("https://one.example", firstTab.current?.url)
        assertEquals("https://other.example", secondTab.current?.url)
    }

    @Test fun callerCannotMutateHistoryThroughOriginalList() {
        val source = mutableListOf(entry("https://one.example"))
        val history = NavigationHistory(entries = source, currentIndex = 0)
        source += entry("https://two.example")

        assertEquals(1, history.entries.size)
        assertEquals("https://one.example", history.current?.url)
    }

    @Test fun backAndForwardAtBoundariesAreNoOps() {
        val first = NavigationHistory().navigate(entry("https://one.example"))
        assertSame(first, first.back())
        val last = first.navigate(entry("https://two.example"))
        assertSame(last, last.forward())
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsZeroHistoryLimit() {
        NavigationHistory(maxEntries = 0)
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsExcessiveHistoryLimit() {
        NavigationHistory(maxEntries = NavigationHistory.MAX_ALLOWED_ENTRIES + 1)
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsOutOfRangeCurrentIndex() {
        NavigationHistory(entries = listOf(entry("https://one.example")), currentIndex = 1)
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsJavascriptHistoryEntry() {
        NavigationEntry("javascript:alert(1)")
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsCredentialBearingHistoryEntry() {
        NavigationEntry("https://user:pass@example.com")
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsNonCanonicalHistoryEntry() {
        NavigationEntry(" https://example.com ")
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsOversizedHistoryTitle() {
        NavigationEntry("https://example.com", "x".repeat(NavigationEntry.MAX_TITLE_LENGTH + 1))
    }
}
