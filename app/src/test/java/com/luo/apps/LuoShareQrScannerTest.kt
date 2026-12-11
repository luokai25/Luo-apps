package com.luo.apps

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class LuoShareQrScannerTest {
    @Test fun decodesQrProducedByLuoShareEncoder() {
        val payload = """{"v":1,"purpose":"test","session":"local-demo"}"""
        val bitmap = LuoShareQr.render(payload, 480, 480)
        assertEquals(payload, LuoShareQrScanner.decode(bitmap))
        bitmap.recycle()
    }

    @Test fun returnsNullForNonQrImage() {
        val bitmap = android.graphics.Bitmap.createBitmap(128, 128, android.graphics.Bitmap.Config.ARGB_8888)
        bitmap.eraseColor(android.graphics.Color.WHITE)
        assertNull(LuoShareQrScanner.decode(bitmap))
        bitmap.recycle()
    }
}
