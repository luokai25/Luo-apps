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

    @Test fun navigationRevokesFrameHandlesBeforeNewDocumentCommit() {
        val lifecycle = BrowserTabStorageLifecycle()
        assertTrue(lifecycle.openTab(20))
        assertTrue(lifecycle.beginNavigation(20))
        val first = lifecycle.commitDocument(20, "https://top.example")!!
        val handle = lifecycle.registerCommittedFrame(
            20, first, "child", "https://frame.example/path"
        )!!
        assertEquals(1, lifecycle.activeFrameHandleCount())
        val identity = lifecycle.resolveFrame(handle, 20, first)!!
        assertEquals(WebOrigin.fromHttpUrl("https://top.example"), identity.topLevelOrigin)
        assertEquals(WebOrigin.fromHttpUrl("https://frame.example"), identity.frameOrigin)

        assertTrue(lifecycle.beginNavigation(20))
        assertEquals(0, lifecycle.activeFrameHandleCount())
        assertNull(lifecycle.resolveFrame(handle, 20, first))
        val second = lifecycle.commitDocument(20, "https://next.example")!!
        assertNull(lifecycle.resolveFrame(handle, 20, second))
    }

    @Test fun frameRegistrationRequiresCurrentCommittedDocumentAndOpenTab() {
        val lifecycle = BrowserTabStorageLifecycle()
        assertTrue(lifecycle.openTab(21))
        val forged = BrowserStorageSessionManager.DocumentToken("caller-token")
        assertNull(lifecycle.registerCommittedFrame(
            21, forged, "main", "https://a.example"
        ))
        assertTrue(lifecycle.beginNavigation(21))
        val token = lifecycle.commitDocument(21, "https://a.example")!!
        val handle = lifecycle.registerCommittedFrame(
            21, token, "main", "https://a.example"
        )!!
        assertTrue(lifecycle.resolveFrame(handle, 21, token) != null)
        assertTrue(lifecycle.closeTab(21))
        assertNull(lifecycle.resolveFrame(handle, 21, token))
        assertEquals(0, lifecycle.activeFrameHandleCount())
    }

    @Test fun frameHandleCannotBeResolvedDuringPendingNavigation() {
        val lifecycle = BrowserTabStorageLifecycle()
        assertTrue(lifecycle.openTab(22))
        assertTrue(lifecycle.beginNavigation(22))
        val token = lifecycle.commitDocument(22, "https://a.example")!!
        val handle = lifecycle.registerCommittedFrame(
            22, token, "main", "https://a.example"
        )!!
        assertTrue(lifecycle.beginNavigation(22))
        assertNull(lifecycle.resolveFrame(handle, 22, token))
        assertNull(lifecycle.registerCommittedFrame(
            22, token, "late", "https://late.example"
        ))
    }

    @Test fun registeredFrameAlwaysUsesHostRecordedTopLevelOrigin() {
        val lifecycle = BrowserTabStorageLifecycle()
        assertTrue(lifecycle.openTab(23))
        assertTrue(lifecycle.beginNavigation(23))
        val token = lifecycle.commitDocument(23, "https://trusted-top.example/final")!!
        val handle = lifecycle.registerCommittedFrame(
            23, token, "child", "https://child.example/document"
        )!!
        val identity = lifecycle.resolveFrame(handle, 23, token)!!
        assertEquals(WebOrigin.fromHttpUrl("https://trusted-top.example"), identity.topLevelOrigin)
        assertFalse(identity.topLevelOrigin == WebOrigin.fromHttpUrl("https://attacker.example"))
    }
}
