package com.luo.apps

import android.graphics.Bitmap
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.MultiFormatWriter
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel

/**
 * QR primitives for Luo Share invitations.
 *
 * This class only renders an already-created protocol payload. It does not
 * create sessions, expose a listener, or make a transfer invitation valid.
 */
internal object LuoShareQr {
    fun encodeMatrix(payload: String, width: Int = 720, height: Int = 720) =
        MultiFormatWriter().encode(
            payload.also { require(it.isNotBlank()) { "QR payload cannot be blank" } },
            BarcodeFormat.QR_CODE,
            width.also { require(it in 128..2048) { "Invalid QR width" } },
            height.also { require(it in 128..2048) { "Invalid QR height" } },
            mapOf(
                EncodeHintType.ERROR_CORRECTION to ErrorCorrectionLevel.M,
                EncodeHintType.MARGIN to 2,
                EncodeHintType.CHARACTER_SET to "UTF-8"
            )
        )

    fun render(payload: String, width: Int = 720, height: Int = 720): Bitmap {
        val matrix = encodeMatrix(payload, width, height)
        val pixels = IntArray(width * height)
        for (y in 0 until height) {
            for (x in 0 until width) {
                pixels[y * width + x] = if (matrix[x, y]) 0xFF080B12.toInt() else 0xFFF4F7FC.toInt()
            }
        }
        return Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888).also {
            it.setPixels(pixels, 0, width, 0, 0, width, height)
        }
    }
}
