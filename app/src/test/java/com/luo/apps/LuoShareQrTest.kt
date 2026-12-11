package com.luo.apps

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LuoShareQrTest {
    @Test fun encodesNonEmptyPayloadIntoSquareQrMatrix() {
        val matrix = LuoShareQr.encodeMatrix("LUO-SHARE-TEST-PAYLOAD", 360, 360)
        assertEquals(360, matrix.width)
        assertEquals(360, matrix.height)
        var darkModules = 0
        for (y in 0 until matrix.height) for (x in 0 until matrix.width) {
            if (matrix[x, y]) darkModules++
        }
        assertTrue(darkModules > 0)
        assertTrue(darkModules < matrix.width * matrix.height)
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsBlankPayload() {
        LuoShareQr.encodeMatrix("   ")
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsUnsafeDimensions() {
        LuoShareQr.encodeMatrix("payload", 32, 32)
    }
}
