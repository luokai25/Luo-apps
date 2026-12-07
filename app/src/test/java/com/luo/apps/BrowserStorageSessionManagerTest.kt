package com.luo.apps

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BrowserStorageSessionManagerTest {
    @Test fun storageRequiresAnOpenTabAndCommittedDocument() {
        val manager = BrowserStorageSessionManager()
        assertNull(manager.commitDocument(1, "https://shop.example"))
        assertFalse(manager.put(1, BrowserStorageSessionManager.DocumentToken("forged"), "https://shop.example", WebStorageArea.LOCAL_STORAGE, "k", "v"))
        assertTrue(manager.openTab(1))
        assertNull(manager.commitDocument(1, "javascript:alert(1)"))
        val token = manager.commitDocument(1, "https://shop.example")
        assertTrue(token != null)
        assertTrue(manager.put(1, token!!, "https://shop.example", WebStorageArea.LOCAL_STORAGE, "k", "v"))
        assertEquals("v", manager.get(1, token, "https://shop.example", WebStorageArea.LOCAL_STORAGE, "k"))
    }

    @Test fun navigationStartRevokesOldDocumentBeforeNewCommit() {
        val manager = BrowserStorageSessionManager()
        assertTrue(manager.openTab(2))
        val old = manager.commitDocument(2, "https://shop.example")!!
        assertTrue(manager.put(2, old, "https://shop.example", WebStorageArea.LOCAL_STORAGE, "secret", "old"))
        assertTrue(manager.beginNavigation(2))
        assertNull(manager.get(2, old, "https://shop.example", WebStorageArea.LOCAL_STORAGE, "secret"))
        val next = manager.commitDocument(2, "https://news.example")!!
        assertFalse(manager.put(2, old, "https://shop.example", WebStorageArea.LOCAL_STORAGE, "secret", "stale"))
        assertTrue(manager.put(2, next, "https://news.example", WebStorageArea.LOCAL_STORAGE, "fresh", "new"))
        assertNull(manager.get(2, next, "https://shop.example", WebStorageArea.LOCAL_STORAGE, "secret"))
    }

    @Test fun documentTokenCannotBeReusedAcrossTabs() {
        val manager = BrowserStorageSessionManager()
        assertTrue(manager.openTab(3))
        assertTrue(manager.openTab(4))
        val first = manager.commitDocument(3, "https://shop.example")!!
        manager.commitDocument(4, "https://shop.example")
        assertFalse(manager.put(4, first, "https://shop.example", WebStorageArea.LOCAL_STORAGE, "k", "v"))
    }

    @Test fun privateSessionIsGeneratedByHostAndPurgedAfterLastTabCloses() {
        val manager = BrowserStorageSessionManager()
        val privateSession = manager.createPrivateSession()
        assertTrue(manager.openTab(5, privateSession))
        assertTrue(manager.openTab(6, privateSession))
        val first = manager.commitDocument(5, "https://shop.example")!!
        val second = manager.commitDocument(6, "https://news.example")!!
        assertTrue(manager.put(5, first, "https://shop.example", WebStorageArea.LOCAL_STORAGE, "a", "private"))
        assertTrue(manager.put(6, second, "https://news.example", WebStorageArea.LOCAL_STORAGE, "b", "private"))
        assertTrue(manager.closeTab(5))
        assertEquals("private", manager.get(6, second, "https://news.example", WebStorageArea.LOCAL_STORAGE, "b"))
        assertTrue(manager.closeTab(6))
        assertEquals(0, manager.activeDocumentCount())
        assertFalse(manager.openTab(7, privateSession))
    }

    @Test fun privateSessionStorageIsRemovedWhenItsTabCloses() {
        val manager = BrowserStorageSessionManager()
        val session = manager.createPrivateSession()
        assertTrue(manager.openTab(8, session))
        val token = manager.commitDocument(8, "https://shop.example")!!
        assertTrue(manager.put(8, token, "https://shop.example", WebStorageArea.SESSION_STORAGE, "draft", "x"))
        assertTrue(manager.closeTab(8))
        assertFalse(manager.openTab(9, session))
    }

    @Test fun invalidOrNonCanonicalCommittedUrlsAreRejected() {
        val manager = BrowserStorageSessionManager()
        assertTrue(manager.openTab(10))
        assertNull(manager.commitDocument(10, "https://shop.example "))
        assertNull(manager.commitDocument(10, "file:///etc/passwd"))
    }
    @Test fun callerCannotForgeCrossOriginStorageOwner() {
        val manager = BrowserStorageSessionManager()
        assertTrue(manager.openTab(11))
        val token = manager.commitDocument(11, "https://shop.example")!!

        assertFalse(manager.put(11, token, "https://attacker.example", WebStorageArea.LOCAL_STORAGE, "k", "forged"))
        assertNull(manager.get(11, token, "https://attacker.example", WebStorageArea.LOCAL_STORAGE, "k"))
        assertFalse(manager.remove(11, token, "https://attacker.example", WebStorageArea.LOCAL_STORAGE, "k"))
        assertFalse(manager.clear(11, token, "https://attacker.example", WebStorageArea.LOCAL_STORAGE))

        // Same-origin frames may use their own origin partition, even when
        // their document URL has a different path.
        assertTrue(manager.put(11, token, "https://shop.example/frame/child", WebStorageArea.LOCAL_STORAGE, "safe", "value"))
        assertEquals("value", manager.get(11, token, "https://shop.example/another/path", WebStorageArea.LOCAL_STORAGE, "safe"))
    }

    @Test fun storageOwnerMustMatchSchemeHostAndEffectivePort() {
        val manager = BrowserStorageSessionManager()
        assertTrue(manager.openTab(12))
        val token = manager.commitDocument(12, "https://shop.example")!!
        assertFalse(manager.put(12, token, "http://shop.example", WebStorageArea.LOCAL_STORAGE, "k", "v"))
        assertFalse(manager.put(12, token, "https://shop.example:8443", WebStorageArea.LOCAL_STORAGE, "k", "v"))
    }


    @Test fun documentTokenWithSameValueCannotImpersonateCommittedDocument() {
        val manager = BrowserStorageSessionManager()
        assertTrue(manager.openTab(13))
        val original = manager.commitDocument(13, "https://shop.example")!!
        val forged = BrowserStorageSessionManager.DocumentToken(original.value)

        assertFalse(manager.put(13, forged, "https://shop.example", WebStorageArea.LOCAL_STORAGE, "k", "forged"))
        assertNull(manager.get(13, forged, "https://shop.example", WebStorageArea.LOCAL_STORAGE, "k"))
    }

}
