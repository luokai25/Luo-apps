package com.luo.apps

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.assertThrows
import org.junit.Test

class BrowserDownloadPolicyTest {
    @Test fun acceptsOnlyCredentialFreeHttpsUrls() {
        assertEquals("https://example.com/file.zip", BrowserDownloadPolicy.validateHttpsUrl("https://example.com/file.zip"))
        assertThrows(IllegalArgumentException::class.java) { BrowserDownloadPolicy.validateHttpsUrl("http://example.com/file.zip") }
        assertThrows(IllegalArgumentException::class.java) { BrowserDownloadPolicy.validateHttpsUrl("https://user:pass@example.com/file.zip") }
        assertThrows(IllegalArgumentException::class.java) { BrowserDownloadPolicy.validateHttpsUrl("file:///sdcard/private.txt") }
    }

    @Test fun redirectMustRemainHttps() {
        assertEquals("https://cdn.example/file.zip", BrowserDownloadPolicy.resolveRedirect("https://example.com/start", "https://cdn.example/file.zip"))
        assertEquals("https://example.com/next", BrowserDownloadPolicy.resolveRedirect("https://example.com/start", "/next"))
        assertThrows(IllegalStateException::class.java) { BrowserDownloadPolicy.resolveRedirect("https://example.com/start", "http://example.com/file") }
        assertThrows(IllegalStateException::class.java) { BrowserDownloadPolicy.resolveRedirect("https://example.com/start", "//user@example.com/file") }
    }

    @Test fun sanitizesContentDispositionFileNames() {
        assertEquals("report final.pdf", BrowserDownloadPolicy.fileNameFromContentDisposition("attachment; filename=\"report final.pdf\""))
        assertEquals("résumé.pdf", BrowserDownloadPolicy.fileNameFromContentDisposition("attachment; filename*=UTF-8''r%C3%A9sum%C3%A9.pdf"))
        val sanitized = BrowserDownloadPolicy.safeFileName("../secret?.txt")
        assertFalse(sanitized.contains('/'))
        assertFalse(sanitized.contains('?'))
        assertTrue(sanitized.endsWith(".txt"))
        assertFalse(BrowserDownloadPolicy.safeFileName("invoice\u202Efdp.exe").contains('\u202E'))
    }

    @Test fun invalidMimeTypesFallBackToBinary() {
        assertEquals("application/pdf", BrowserDownloadPolicy.safeMimeType("Application/PDF; charset=binary"))
        assertEquals("application/octet-stream", BrowserDownloadPolicy.safeMimeType("text/html\r\nX-Injected: yes"))
        assertEquals("application/octet-stream", BrowserDownloadPolicy.safeMimeType(null))
    }
}
