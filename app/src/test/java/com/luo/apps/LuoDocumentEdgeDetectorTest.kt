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

    private fun assertNotNullAndReturn(value: List<Pair<Float, Float>>?): List<Pair<Float, Float>> {
        assertNotNull(value)
        return value!!
    }
}
