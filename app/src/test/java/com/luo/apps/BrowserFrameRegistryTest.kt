package com.luo.apps

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BrowserFrameRegistryTest {
    @Test fun issuesOpaqueIdentityForCommittedFrameAndResolvesOrigin() {
        val registry = BrowserFrameRegistry()
        val token = BrowserStorageSessionManager.DocumentToken("document-a")
        val handle = registry.registerCommittedFrame(
            1, token, "frame-1", "https://shop.example",
            "https://cdn.example/content/frame"
        )!!
        val identity = registry.resolve(handle, 1, token)!!
        assertEquals("frame-1", identity.frameId)
        assertEquals(WebOrigin.fromHttpUrl("https://shop.example"), identity.topLevelOrigin)
        assertEquals(WebOrigin.fromHttpUrl("https://cdn.example"), identity.frameOrigin)
    }

    @Test fun handleCannotBeReusedAcrossTabsOrDocuments() {
        val registry = BrowserFrameRegistry()
        val token = BrowserStorageSessionManager.DocumentToken("document-a")
        val otherDocument = BrowserStorageSessionManager.DocumentToken("document-b")
        val handle = registry.registerCommittedFrame(2, token, "child", "https://a.example", "https://b.example")!!
        assertNull(registry.resolve(handle, 3, token))
        assertNull(registry.resolve(handle, 2, otherDocument))
    }

    @Test fun rejectsInvalidContextAndDuplicateFrameRegistration() {
        val registry = BrowserFrameRegistry()
        val token = BrowserStorageSessionManager.DocumentToken("document-a")
        assertNull(registry.registerCommittedFrame(0, token, "main", "https://a.example", "https://a.example"))
        assertNull(registry.registerCommittedFrame(1, token, "main", "https://a.example", "javascript:alert(1)"))
        assertTrue(registry.registerCommittedFrame(1, token, "main", "https://a.example", "https://a.example") != null)
        assertNull(registry.registerCommittedFrame(1, token, "main", "https://a.example", "https://a.example"))
    }

    @Test fun revokesDocumentAndTabCapabilities() {
        val registry = BrowserFrameRegistry()
        val first = BrowserStorageSessionManager.DocumentToken("document-a")
        val second = BrowserStorageSessionManager.DocumentToken("document-b")
        val a = registry.registerCommittedFrame(4, first, "main", "https://a.example", "https://a.example")!!
        val b = registry.registerCommittedFrame(4, second, "main", "https://b.example", "https://b.example")!!
        assertEquals(1, registry.revokeDocument(4, first))
        assertNull(registry.resolve(a, 4, first))
        assertTrue(registry.resolve(b, 4, second) != null)
        assertEquals(1, registry.revokeTab(4))
        assertNull(registry.resolve(b, 4, second))
        assertEquals(0, registry.activeHandleCount())
    }

    @Test fun revokedFrameIdCanBeRegisteredAgainForSameDocument() {
        val registry = BrowserFrameRegistry()
        val token = BrowserStorageSessionManager.DocumentToken("document-a")
        val old = registry.registerCommittedFrame(5, token, "child", "https://a.example", "https://b.example")!!
        assertEquals(1, registry.revokeDocument(5, token))
        val fresh = registry.registerCommittedFrame(5, token, "child", "https://a.example", "https://b.example")!!
        assertFalse(old.value == fresh.value)
        assertTrue(registry.resolve(fresh, 5, token) != null)
    }

    @Test fun sameValueDocumentTokenCannotResolveOrRevokeAnotherDocumentsFrame() {
        val registry = BrowserFrameRegistry()
        val original = BrowserStorageSessionManager.DocumentToken("same-value")
        val forged = BrowserStorageSessionManager.DocumentToken("same-value")
        val handle = registry.registerCommittedFrame(
            9, original, "child", "https://shop.example", "https://cdn.example"
        )!!

        assertNull(registry.resolve(handle, 9, forged))
        assertEquals(0, registry.revokeDocument(9, forged))
        assertTrue(registry.resolve(handle, 9, original) != null)
        assertEquals(1, registry.revokeDocument(9, original))
    }


    @Test fun copiedFrameHandleValueCannotImpersonateOriginalCapability() {
        val registry = BrowserFrameRegistry()
        val token = BrowserStorageSessionManager.DocumentToken("document-capability")
        val original = registry.registerCommittedFrame(
            10, token, "child", "https://shop.example", "https://cdn.example"
        )!!
        val copied = BrowserFrameRegistry.FrameHandle(original.value)

        assertNull(registry.resolve(copied, 10, token))
        assertTrue(registry.resolve(original, 10, token) != null)
    }

}
