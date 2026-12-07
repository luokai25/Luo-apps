package com.luo.apps

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NavigationControllerTest {
    private val controller = NavigationController()

    @Test fun preparesHttpUrlWithoutNavigating() {
        assertEquals(NavigationIntent.OpenUrl("https://example.com"), controller.prepare("example.com"))
    }

    @Test fun preparesSearchWithoutInventingProviderUrl() {
        assertEquals(NavigationIntent.Search("cats and space"), controller.prepare("cats and space"))
    }

    @Test fun rejectsUnsupportedSchemes() {
        assertTrue(controller.prepare("javascript:alert(1)") is NavigationIntent.Reject)
    }

    @Test fun rejectsOversizedInputBeforeParsing() {
        assertTrue(controller.prepare("x".repeat(NavigationController.MAX_INPUT_LENGTH + 1)) is NavigationIntent.Reject)
    }

    @Test fun doesNotCommitUntilHostReportsSuccessfulHttpLoad() {
        val history = NavigationHistory()
        val intent = controller.prepare("example.com")
        assertEquals(0, history.entries.size)
        assertNull(controller.commit(history, intent, "javascript:alert(1)"))
        assertEquals(0, history.entries.size)
        val committed = controller.commit(history, intent, "https://example.com", "Example")
        assertEquals("https://example.com", committed?.current?.url)
        assertEquals("Example", committed?.current?.title)
        assertEquals(0, history.entries.size)
    }

    @Test fun directUrlCannotCommitUnexpectedRedirectDestination() {
        val history = NavigationHistory()
        val intent = controller.prepare("https://start.example")
        assertNull(controller.commit(history, intent, "https://attacker.example"))
        assertEquals(0, history.entries.size)
    }

    @Test fun validatedRedirectChainCanCommitFinalDestination() {
        val history = NavigationHistory()
        val intent = controller.prepare("https://start.example")
        val committed = controller.commitValidatedRedirects(
            history, intent, listOf("https://final.example/page"), "Final"
        )
        assertEquals("https://final.example/page", committed?.current?.url)
    }

    @Test fun unsafeRedirectChainCannotCommit() {
        val history = NavigationHistory()
        val intent = controller.prepare("https://start.example")
        assertNull(controller.commitValidatedRedirects(
            history, intent, listOf("http://downgrade.example"), "Unsafe"
        ))
        assertEquals(0, history.entries.size)
    }

    @Test fun searchOnlyEntersHistoryAfterResolvedPageIsCommitted() {
        val history = NavigationHistory()
        val intent = controller.prepare("search phrase")
        assertTrue(intent is NavigationIntent.Search)
        assertNull(controller.commit(history, intent, "not a URL"))
        assertEquals(0, history.entries.size)
        val committed = controller.commit(history, intent, "https://results.example/search", "Results")
        assertEquals("https://results.example/search", committed?.current?.url)
    }

    @Test fun rejectedIntentCanNeverCommit() {
        val history = NavigationHistory()
        val intent = controller.prepare("file:///etc/passwd")
        assertNull(controller.commit(history, intent, "https://example.com"))
        assertEquals(0, history.entries.size)
    }

    @Test fun refusesNonCanonicalCommittedUrl() {
        val history = NavigationHistory()
        val intent = controller.prepare("example.com")
        assertNull(controller.commit(history, intent, " https://example.com "))
        assertEquals(0, history.entries.size)
    }
}
