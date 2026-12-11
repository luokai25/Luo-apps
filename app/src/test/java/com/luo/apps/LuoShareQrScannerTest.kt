package com.luo.apps

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class LuoShareQrScannerTest {
    @Test fun decodesQrProducedByLuoShareEncoder() {
        val payload = """{"v":1,"purpose":"test","session":"local-demo"}"""
        val matrix = LuoShareQr.encodeMatrix(payload, 480, 480)
        val pixels = IntArray(matrix.width * matrix.height) { index ->
            val x = index % matrix.width
            val y = index / matrix.width
            if (matrix[x, y]) 0xFF080B12.toInt() else 0xFFF4F7FC.toInt()
        }
        assertEquals(payload, LuoShareQrScanner.decodePixels(matrix.width, matrix.height, pixels))
    }

    @Test fun returnsNullForNonQrImage() {
        val pixels = IntArray(128 * 128) { android.graphics.Color.WHITE }
        assertNull(LuoShareQrScanner.decodePixels(128, 128, pixels))
    }

    @Test fun rejectsMismatchedPixelBuffer() {
        assertNull(LuoShareQrScanner.decodePixels(128, 128, IntArray(4)))
    }
}
