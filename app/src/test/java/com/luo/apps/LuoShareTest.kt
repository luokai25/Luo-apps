package com.luo.apps

import org.junit.Assert.assertEquals
import org.junit.Test

class LuoShareTest {
    @Test
    fun normalizesValidMimeTypes() {
        assertEquals("image/jpeg", LuoShare.normalizeMimeType(" IMAGE/JPEG "))
        assertEquals("application/pdf", LuoShare.normalizeMimeType("application/pdf"))
        assertEquals("video/*", LuoShare.normalizeMimeType("video/*"))
        assertEquals("*/*", LuoShare.normalizeMimeType("*/*"))
    }

    @Test
    fun rejectsMalformedMimeTypesSafely() {
        assertEquals("application/octet-stream", LuoShare.normalizeMimeType(null))
        assertEquals("application/octet-stream", LuoShare.normalizeMimeType(""))
        assertEquals("application/octet-stream", LuoShare.normalizeMimeType("image"))
        assertEquals("application/octet-stream", LuoShare.normalizeMimeType("image/jpeg; evil=true"))
        assertEquals("application/octet-stream", LuoShare.normalizeMimeType("javascript:alert(1)"))
    }
}
