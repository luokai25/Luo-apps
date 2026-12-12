package com.luo.apps

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.nio.ByteBuffer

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

    @Test fun decodesQrFromCameraYPlane() {
        val payload = """{"v":1,"sid":"camera-frame"}"""
        val matrix = LuoShareQr.encodeMatrix(payload, 480, 480)
        val luminance = ByteArray(matrix.width * matrix.height) { index ->
            val x = index % matrix.width
            val y = index / matrix.width
            if (matrix[x, y]) 0x20 else 0xF0.toByte()
        }
        assertEquals(
            payload,
            LuoShareQrScanner.decodeYPlane(
                matrix.width, matrix.height, luminance,
                rowStride = matrix.width, pixelStride = 1, rotationDegrees = 0
            )
        )
    }

    @Test fun decodesQrFromSlicedCameraByteBufferWithoutCopyingTheWholePlane() {
        val payload = """{"v":1,"sid":"buffer-view"}"""
        val matrix = LuoShareQr.encodeMatrix(payload, 480, 480)
        val luminance = ByteArray(matrix.width * matrix.height) { index ->
            val x = index % matrix.width
            val y = index / matrix.width
            if (matrix[x, y]) 0x20 else 0xF0.toByte()
        }
        val wrapped = ByteBuffer.allocate(luminance.size + 12)
        wrapped.position(6)
        wrapped.put(luminance)
        wrapped.position(6)
        wrapped.limit(6 + luminance.size)

        assertEquals(
            payload,
            LuoShareQrScanner.decodeYPlane(
                matrix.width, matrix.height, wrapped,
                rowStride = matrix.width, pixelStride = 1, rotationDegrees = 0
            )
        )
    }

    @Test fun decodesQrWithCameraRowAndPixelStridePadding() {
        val payload = """{"v":1,"sid":"padded-camera-frame"}"""
        val matrix = LuoShareQr.encodeMatrix(payload, 480, 480)
        val pixelStride = 2
        val rowStride = matrix.width * pixelStride + 16
        val bytes = ByteArray(rowStride * (matrix.height - 1) + pixelStride * (matrix.width - 1) + 1)
        for (y in 0 until matrix.height) {
            for (x in 0 until matrix.width) {
                bytes[y * rowStride + x * pixelStride] = if (matrix[x, y]) 0x20 else 0xF0.toByte()
            }
        }
        assertEquals(
            payload,
            LuoShareQrScanner.decodeYPlane(
                matrix.width, matrix.height, bytes,
                rowStride = rowStride, pixelStride = pixelStride, rotationDegrees = 0
            )
        )
    }

    @Test fun rejectsInvalidCameraRotation() {
        val matrix = LuoShareQr.encodeMatrix("camera", 128, 128)
        assertNull(
            LuoShareQrScanner.decodeYPlane(
                matrix.width, matrix.height, ByteArray(matrix.width * matrix.height),
                rowStride = matrix.width, pixelStride = 1, rotationDegrees = 45
            )
        )
    }

    @Test fun rejectsInvalidCameraPlaneLayout() {
        assertNull(LuoShareQrScanner.decodeYPlane(128, 128, ByteArray(16), 128, 1, 0))
    }

    @Test fun returnsNullForNonQrImage() {
        val pixels = IntArray(128 * 128) { android.graphics.Color.WHITE }
        assertNull(LuoShareQrScanner.decodePixels(128, 128, pixels))
    }

    @Test fun rejectsMismatchedPixelBuffer() {
        assertNull(LuoShareQrScanner.decodePixels(128, 128, IntArray(4)))
    }

    @Test fun rejectsImagesAboveQrPixelBudgetBeforeAllocation() {
        assertNull(LuoShareQrScanner.decodePixels(4097, 4096, IntArray(0)))
        assertEquals(false, LuoShareQrScanner.safeImageDimensions(4097, 4096))
    }

    @Test fun rejectsOversizedCameraPlaneAndInvalidRotation() {
        val matrix = LuoShareQr.encodeMatrix("camera", 128, 128)
        assertNull(
            LuoShareQrScanner.decodeYPlane(
                matrix.width, matrix.height,
                ByteArray(16),
                rowStride = Int.MAX_VALUE, pixelStride = 1, rotationDegrees = 0
            )
        )
        assertNull(
            LuoShareQrScanner.decodeYPlane(
                matrix.width, matrix.height,
                ByteArray(matrix.width * matrix.height),
                rowStride = matrix.width, pixelStride = 1, rotationDegrees = 45
            )
        )
    }

    @Test fun rejectsDimensionsWhosePixelCountWouldOverflow() {
        assertNull(LuoShareQrScanner.decodePixels(Int.MAX_VALUE, 64, IntArray(0)))
    }
}
