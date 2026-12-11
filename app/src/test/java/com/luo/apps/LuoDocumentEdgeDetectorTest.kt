package com.luo.apps

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import java.util.Random

class LuoDocumentEdgeDetectorTest {
    @Test fun detectsPageCornersInNoisyDeskScene() {
        val width = 300
        val height = 400
        val pixels = ByteArray(width * height)
        val random = Random(7)
        for (i in pixels.indices) pixels[i] = (85 + random.nextInt(-5, 6)).toByte()
        for (y in 52..347) for (x in 42..257) pixels[y * width + x] = 246.toByte()
        for (x in 42..257) {
            pixels[52 * width + x] = 20
            pixels[53 * width + x] = 20
            pixels[347 * width + x] = 20
            pixels[346 * width + x] = 20
        }
        for (y in 52..347) {
            pixels[y * width + 42] = 20
            pixels[y * width + 43] = 20
            pixels[y * width + 257] = 20
            pixels[y * width + 256] = 20
        }
        for (y in 90..310 step 25) for (x in 70..220) if (x % 3 != 0) pixels[y * width + x] = 35

        val corners = assertNotNullAndReturn(LuoDocumentEdgeDetector.detectGrayCorners(pixels, width, height))
        assertEquals(4, corners.size)
        assertEquals(42f / width, corners[0].first, .03f)
        assertEquals(52f / height, corners[0].second, .03f)
        assertEquals(257f / width, corners[1].first, .03f)
        assertEquals(347f / height, corners[2].second, .03f)

        val highQuality = assertNotNullAndReturn(LuoDocumentEdgeDetector.detectGrayHQ(pixels, width, height))
        assertEquals(4, highQuality.corners.size)
        assertEquals(42f / width, highQuality.corners[0].first, .03f)
    }

    @Test fun rejectsSceneWithoutDocumentEdges() {
        val width = 300
        val height = 400
        val blank = ByteArray(width * height) { (100 + (it % width) / 10).toByte() }
        assertNull(LuoDocumentEdgeDetector.detectGrayCorners(blank, width, height))
    }

    @Test fun rejectsInvalidGrayBuffer() {
        assertNull(LuoDocumentEdgeDetector.detectGrayCorners(ByteArray(20), 300, 400))
    }


    @Test fun detectsPerspectiveSkewedPageCorners() {
        val width = 320
        val height = 420
        val pixels = ByteArray(width * height)
        val random = Random(19)
        for (i in pixels.indices) pixels[i] = (72 + random.nextInt(-7, 8)).toByte()
        val quad = arrayOf(
            54.0 to 65.0,
            266.0 to 42.0,
            291.0 to 349.0,
            31.0 to 372.0
        )
        fun inside(x: Int, y: Int): Boolean {
            var hit = false
            for (i in quad.indices) {
                val a = quad[i]
                val b = quad[(i + 1) % quad.size]
                if ((a.second > y) != (b.second > y)) {
                    val crossX = (b.first - a.first) * (y - a.second) / (b.second - a.second) + a.first
                    if (x < crossX) hit = !hit
                }
            }
            return hit
        }
        for (y in 0 until height) for (x in 0 until width) {
            if (inside(x, y)) pixels[y * width + x] = (238 + random.nextInt(-3, 4)).toByte()
        }
        // Draw a strong but slightly imperfect outer boundary.
        for (i in quad.indices) {
            val a = quad[i]
            val b = quad[(i + 1) % quad.size]
            val steps = kotlin.math.hypot(b.first - a.first, b.second - a.second).toInt()
            for (step in 0..steps) {
                val t = step.toDouble() / steps
                val x = (a.first + (b.first - a.first) * t).toInt()
                val y = (a.second + (b.second - a.second) * t).toInt()
                for (dy in -1..1) for (dx in -1..1) {
                    val px = x + dx
                    val py = y + dy
                    if (px in 0 until width && py in 0 until height) pixels[py * width + px] = 18
                }
            }
        }
        // Simulated text strokes should not displace the outer page contour.
        for (y in 100..320 step 27) for (x in 72..235) {
            if (x % 4 != 0) pixels[y * width + x] = 38
        }

        val corners = assertNotNullAndReturn(LuoDocumentEdgeDetector.detectGrayHQ(pixels, width, height))
        assertEquals(4, corners.corners.size)
        assertEquals(54f / width, corners.corners[0].first, .045f)
        assertEquals(65f / height, corners.corners[0].second, .045f)
        assertEquals(266f / width, corners.corners[1].first, .045f)
        assertEquals(291f / width, corners.corners[2].first, .045f)
        assertEquals(349f / height, corners.corners[2].second, .045f)
        assertEquals(31f / width, corners.corners[3].first, .045f)
    }

    @Test fun rejectsDimensionsThatWouldOverflowAnIntPixelCount() {
        assertNull(LuoDocumentEdgeDetector.detectGrayHQ(ByteArray(0), Int.MAX_VALUE, Int.MAX_VALUE))
        assertNull(LuoDocumentEdgeDetector.detectGrayCorners(ByteArray(0), Int.MAX_VALUE, Int.MAX_VALUE))
    }

    @Test fun rejectsInputsAboveTheDetectorPixelBudget() {
        assertNull(LuoDocumentEdgeDetector.detectGrayHQ(ByteArray(0), 3_000, 3_000))
        assertNull(LuoDocumentEdgeDetector.detectGrayCorners(ByteArray(0), 3_000, 3_000))
    }

    @Test fun rejectsInvalidCoarseScaleBeforeAllocatingWorkingBuffers() {
        val gray = ByteArray(80 * 80)
        assertNull(LuoDocumentEdgeDetector.detectGrayHQ(gray, 80, 80, coarseSide = 0))
        assertNull(LuoDocumentEdgeDetector.detectGrayHQ(gray, 80, 80, coarseSide = 10_000))
    }

    private fun <T> assertNotNullAndReturn(value: T?): T {
        assertNotNull(value)
        return value!!
    }
}
