package com.luo.apps

import android.graphics.Bitmap
import com.google.zxing.BarcodeFormat
import com.google.zxing.BinaryBitmap
import com.google.zxing.DecodeHintType
import com.google.zxing.MultiFormatReader
import com.google.zxing.RGBLuminanceSource
import com.google.zxing.common.HybridBinarizer

/**
 * QR-only decoder used by the camera scanner pipeline.
 * Decoded text is untrusted and MUST pass LuoShareInvitation.decode before use.
 */
internal object LuoShareQrScanner {
    fun decode(bitmap: Bitmap): String? {
        if (bitmap.width < 64 || bitmap.height < 64) return null
        val pixels = IntArray(bitmap.width * bitmap.height)
        bitmap.getPixels(pixels, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)
        return decodePixels(bitmap.width, bitmap.height, pixels)
    }

    internal fun decodePixels(width: Int, height: Int, pixels: IntArray): String? {
        if (width < 64 || height < 64 || pixels.size != width * height) return null
        val source = RGBLuminanceSource(width, height, pixels)
        val reader = MultiFormatReader()
        return try {
            reader.setHints(
                mapOf(
                    DecodeHintType.POSSIBLE_FORMATS to listOf(BarcodeFormat.QR_CODE),
                    DecodeHintType.TRY_HARDER to true,
                    DecodeHintType.CHARACTER_SET to "UTF-8"
                )
            )
            reader.decodeWithState(BinaryBitmap(HybridBinarizer(source))).text
        } catch (_: Exception) {
            null
        } finally {
            reader.reset()
        }
    }
}
