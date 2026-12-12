package com.luo.apps

import android.graphics.Bitmap
import com.google.zxing.BarcodeFormat
import com.google.zxing.BinaryBitmap
import com.google.zxing.DecodeHintType
import com.google.zxing.MultiFormatReader
import com.google.zxing.RGBLuminanceSource
import com.google.zxing.PlanarYUVLuminanceSource
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import java.nio.ByteBuffer
import com.google.zxing.common.HybridBinarizer

/**
 * QR-only decoder used by the camera scanner pipeline.
 * Decoded text is untrusted and MUST pass LuoShareInvitation.decode before use.
 */
internal object LuoShareQrScanner {
    fun decode(bitmap: Bitmap): String? {
        if (bitmap.width < 64 || bitmap.height < 64 || bitmap.width > Int.MAX_VALUE / bitmap.height) return null
        val pixels = IntArray(bitmap.width * bitmap.height)
        bitmap.getPixels(pixels, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)
        return decodePixels(bitmap.width, bitmap.height, pixels)
    }

    internal fun decodePixels(width: Int, height: Int, pixels: IntArray): String? {
        if (width < 64 || height < 64 || width > Int.MAX_VALUE / height || pixels.size != width * height) return null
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
    internal fun decodeYPlane(
        width: Int,
        height: Int,
        yPlane: ByteArray,
        rowStride: Int,
        pixelStride: Int,
        rotationDegrees: Int
    ): String? {
        if (width < 64 || height < 64 || pixelStride < 1 || rowStride < width.toLong() * pixelStride) return null
        if (width > Int.MAX_VALUE / height) return null
        val requiredBytes = rowStride.toLong() * (height - 1) + pixelStride.toLong() * (width - 1) + 1L
        if (requiredBytes > yPlane.size.toLong()) return null
        val luminance = ByteArray(width * height)
        for (row in 0 until height) {
            if (pixelStride == 1) {
                System.arraycopy(yPlane, row * rowStride, luminance, row * width, width)
            } else {
                for (column in 0 until width) {
                    luminance[row * width + column] = yPlane[row * rowStride + column * pixelStride]
                }
            }
        }
        val source = PlanarYUVLuminanceSource(
            luminance, width, height, 0, 0, width, height, false
        )
        val rotated = when (rotationDegrees) {
            90 -> source.rotateCounterClockwise().rotateCounterClockwise().rotateCounterClockwise()
            180 -> source.rotateCounterClockwise().rotateCounterClockwise()
            270 -> source.rotateCounterClockwise()
            0 -> source
            else -> return null
        }
        val reader = MultiFormatReader()
        return try {
            reader.setHints(
                mapOf(
                    DecodeHintType.POSSIBLE_FORMATS to listOf(BarcodeFormat.QR_CODE),
                    DecodeHintType.TRY_HARDER to true,
                    DecodeHintType.CHARACTER_SET to "UTF-8"
                )
            )
            reader.decodeWithState(BinaryBitmap(HybridBinarizer(rotated))).text
        } catch (_: Exception) {
            null
        } finally {
            reader.reset()
        }
    }
}

/** CameraX analyzer. Always closes each frame, including on decode failures. */
internal class LuoShareQrAnalyzer(
    private val onPayload: (String) -> Unit
) : ImageAnalysis.Analyzer {
    private val deliveryGate = LuoShareQrDeliveryGate()

    val isClosed: Boolean
        get() = deliveryGate.isClosed

    fun close() = deliveryGate.close()

    override fun analyze(image: ImageProxy) {
        try {
            if (deliveryGate.isClosed || deliveryGate.isDelivered) return
            val plane = image.planes.firstOrNull() ?: return
            val buffer = plane.buffer.duplicate()
            val bytes = ByteArray(buffer.remaining())
            buffer.get(bytes)
            val payload = LuoShareQrScanner.decodeYPlane(
                image.width,
                image.height,
                bytes,
                plane.rowStride,
                plane.pixelStride,
                image.imageInfo.rotationDegrees
            )
            if (payload != null) {
                deliveryGate.deliver(payload, onPayload)
            }
        } finally {
            image.close()
        }
    }
}
