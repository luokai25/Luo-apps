package com.luo.apps

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BrowserTabStorageLifecycleTest {
    @Test fun documentCannotBeCommittedWithoutAnExplicitNavigationStart() {
        val lifecycle = BrowserTabStorageLifecycle()
        assertTrue(lifecycle.openTab(1))
        assertNull(lifecycle.commitDocument(1, "https://example.com"))
        assertEquals(0, lifecycle.pendingNavigationCount())
    }

    @Test fun navigationRevokesPreviousDocumentAndAllowsOnlyOneCommit() {
        val lifecycle = BrowserTabStorageLifecycle()
        assertTrue(lifecycle.openTab(2))
        assertTrue(lifecycle.beginNavigation(2))
        val first = lifecycle.commitDocument(2, "https://example.com")!!
        assertNull(lifecycle.commitDocument(2, "https://example.com/again"))
        assertTrue(lifecycle.beginNavigation(2))
        assertFalse(lifecycle.isTabOpen(99))
        val second = lifecycle.commitDocument(2, "https://example.org")!!
        assertFalse(lifecycle.pendingNavigationCount() > 0)
        assertTrue(first !== second)
    }

    @Test fun invalidCommitKeepsNavigationPendingForAValidFinalCommit() {
        val lifecycle = BrowserTabStorageLifecycle()
        assertTrue(lifecycle.openTab(3))
        assertTrue(lifecycle.beginNavigation(3))
        assertNull(lifecycle.commitDocument(3, "javascript:alert(1)"))
        assertEquals(1, lifecycle.pendingNavigationCount())
        assertTrue(lifecycle.commitDocument(3, "https://safe.example") != null)
        assertEquals(0, lifecycle.pendingNavigationCount())
    }

    @Test fun closingTabRevokesItsLifecycleAndCloseAllIsIdempotent() {
        val lifecycle = BrowserTabStorageLifecycle()
        assertTrue(lifecycle.openTab(4))
        assertTrue(lifecycle.beginNavigation(4))
        assertEquals(1, lifecycle.closeAll())
        assertFalse(lifecycle.isTabOpen(4))
        assertEquals(0, lifecycle.pendingNavigationCount())
        assertEquals(0, lifecycle.closeAll())
        assertFalse(lifecycle.closeTab(4))
    }

    @Test fun privateSessionCanBeSharedAcrossManagedTabsAndEndsWithLastTab() {
        val lifecycle = BrowserTabStorageLifecycle()
        val privateSession = lifecycle.createPrivateSession()
        assertTrue(lifecycle.openTab(5, privateSession))
        assertTrue(lifecycle.openTab(6, privateSession))
        assertTrue(lifecycle.closeTab(5))
        assertTrue(lifecycle.isTabOpen(6))
        assertTrue(lifecycle.closeTab(6))
        assertFalse(lifecycle.openTab(7, privateSession))
    }
}
