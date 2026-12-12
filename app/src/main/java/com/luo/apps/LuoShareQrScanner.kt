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
    // QR decoding needs far less than a full-resolution camera image. Hard caps prevent
    // malformed dimensions or oversized camera planes from driving unbounded allocations.
    const val MAX_QR_PIXELS = 16 * 1024 * 1024
    const val MAX_CAMERA_PLANE_BYTES = 32 * 1024 * 1024

    private fun safePixelCount(width: Int, height: Int): Int? {
        if (width < 64 || height < 64 || width > MAX_QR_PIXELS / height) return null
        return width * height
    }

    private fun validRotation(rotationDegrees: Int) =
        rotationDegrees == 0 || rotationDegrees == 90 || rotationDegrees == 180 || rotationDegrees == 270

    fun decode(bitmap: Bitmap): String? {
        val pixelCount = safePixelCount(bitmap.width, bitmap.height) ?: return null
        val pixels = IntArray(pixelCount)
        bitmap.getPixels(pixels, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)
        return decodePixels(bitmap.width, bitmap.height, pixels)
    }

    internal fun decodePixels(width: Int, height: Int, pixels: IntArray): String? {
        val pixelCount = safePixelCount(width, height) ?: return null
        if (pixels.size != pixelCount) return null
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
    internal fun safeImageDimensions(width: Int, height: Int): Boolean = safePixelCount(width, height) != null

    internal fun decodeYPlane(
        width: Int,
        height: Int,
        yPlane: ByteArray,
        rowStride: Int,
        pixelStride: Int,
        rotationDegrees: Int
    ): String? = decodeYPlane(
        width, height, ByteBuffer.wrap(yPlane), rowStride, pixelStride, rotationDegrees
    )

    /**
     * Reads the camera plane through a bounded ByteBuffer view. This avoids copying the
     * entire camera plane into a second ByteArray before constructing the QR luminance.
     */
    internal fun decodeYPlane(
        width: Int,
        height: Int,
        yPlane: ByteBuffer,
        rowStride: Int,
        pixelStride: Int,
        rotationDegrees: Int
    ): String? {
        val pixelCount = safePixelCount(width, height) ?: return null
        if (pixelStride < 1 || rowStride < width.toLong() * pixelStride || !validRotation(rotationDegrees)) return null
        val plane = yPlane.slice()
        val requiredBytes = rowStride.toLong() * (height - 1) + pixelStride.toLong() * (width - 1) + 1L
        if (requiredBytes > MAX_CAMERA_PLANE_BYTES || requiredBytes > plane.remaining().toLong()) return null
        val luminance = ByteArray(pixelCount)
        for (row in 0 until height) {
            if (pixelStride == 1) {
                val rowBuffer = plane.duplicate()
                rowBuffer.position(row * rowStride)
                rowBuffer.get(luminance, row * width, width)
            } else {
                for (column in 0 until width) {
                    luminance[row * width + column] = plane.get(row * rowStride + column * pixelStride)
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
            if (!LuoShareQrScanner.safeImageDimensions(image.width, image.height)) return
            val buffer = plane.buffer.duplicate()
            if (buffer.remaining() > LuoShareQrScanner.MAX_CAMERA_PLANE_BYTES) return
            val payload = LuoShareQrScanner.decodeYPlane(
                image.width,
                image.height,
                buffer,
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
