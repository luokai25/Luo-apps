package com.luo.apps

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class DocumentScanLogicTest {
    @Test
    fun smallPagesKeepTheirOriginalResolution() {
        val size = calculateLuoScanOutputSize(1200, 1800)
        assertEquals(1200, size.width)
        assertEquals(1800, size.height)
        assertEquals(2_160_000L, size.pixels)
    }

    @Test
    fun largePagesRespectBothEdgeAndPixelBudgets() {
        val square = calculateLuoScanOutputSize(10_000, 10_000)
        assertEquals(2_000, square.width)
        assertEquals(2_000, square.height)
        assertTrue(square.pixels <= 4_000_000L)
        assertTrue(maxOf(square.width, square.height) <= 2_200)

        val panorama = calculateLuoScanOutputSize(12_000, 4_000)
        assertTrue(panorama.pixels <= 4_000_000L)
        assertTrue(maxOf(panorama.width, panorama.height) <= 2_200)
        assertTrue(panorama.width > panorama.height)
    }

    @Test
    fun invalidDimensionsAreRejected() {
        assertThrows(IllegalArgumentException::class.java) {
            calculateLuoScanOutputSize(0, 100)
        }
        assertThrows(IllegalArgumentException::class.java) {
            calculateLuoScanOutputSize(100, -1)
        }
    }

    @Test
    fun pageOrderMovesInBothDirectionsWithoutLosingItems() {
        val pages = mutableListOf("cover", "body", "appendix")
        assertTrue(moveLuoScanItem(pages, 2, 0))
        assertEquals(listOf("appendix", "cover", "body"), pages)
        assertTrue(moveLuoScanItem(pages, 0, 2))
        assertEquals(listOf("cover", "body", "appendix"), pages)
    }

    @Test
    fun crispDocumentEdgesAreNotFlaggedAsBlurry() {
        val width = 240
        val height = 240
        val gray = ByteArray(width * height) { index ->
            val x = index % width
            if ((x / 12) % 2 == 0) 24.toByte() else 232.toByte()
        }

        val result = LuoScanSharpness.analyze(gray, width, height)

        assertTrue(result.known)
        assertFalse(result.blurry)
        assertTrue(result.ratio >= 1.45f)
    }

    @Test
    fun softenedDocumentEdgesTriggerANonBlockingBlurWarning() {
        val width = 240
        val height = 240
        val gray = ByteArray(width * height)
        for (y in 0 until height) {
            for (x in 0 until width) {
                val blurred = (maxOf(0, x - 2)..minOf(width - 1, x + 2)).sumOf { sampleX ->
                    if ((sampleX / 12) % 2 == 0) 24 else 232
                } / 5
                gray[y * width + x] = blurred.toByte()
            }
        }

        val result = LuoScanSharpness.analyze(gray, width, height)

        assertTrue(result.known)
        assertTrue(result.blurry)
        assertTrue(result.ratio < 1.45f)
    }

    @Test
    fun blankPagesReturnUnknownSharpnessInsteadOfFalseBlurWarnings() {
        val result = LuoScanSharpness.analyze(ByteArray(100 * 100) { 245.toByte() }, 100, 100)

        assertFalse(result.known)
        assertFalse(result.blurry)
    }

    @Test
    fun invalidSharpnessDimensionsAreRejected() {
        assertThrows(IllegalArgumentException::class.java) {
            LuoScanSharpness.analyze(ByteArray(10), 4, 4)
        }
    }

    @Test
    fun paperEnhancementReducesYellowCastWithoutDestroyingDarkInk() {
        val paper = (0 until 40 * 40).map { index ->
            if (index % 40 in 18..21) 0xFF29231D.toInt() else 0xFFE1CDA0.toInt()
        }.toIntArray()
        val beforePaper = paper.filter { (it and 0x00FFFFFF) != 0x0029231D }.first()
        val beforeCast = ((beforePaper ushr 16 and 0xFF) - (beforePaper and 0xFF))
        enhanceLuoPaperPixels(paper, 40, 40)
        val afterPaper = paper.filter { (it and 0x00FFFFFF) != 0x0029231D }.first()
        val afterCast = ((afterPaper ushr 16 and 0xFF) - (afterPaper and 0xFF))
        assertTrue(afterCast < beforeCast)
        assertTrue(paper.any { (it and 0x00FFFFFF) < 0x00505050 })
    }

    @Test
    fun paperEnhancementFlattensBroadLightingDifferences() {
        val width = 96
        val height = 48
        val pixels = IntArray(width * height) { index ->
            val x = index % width
            if (x < width / 2) 0xFFBEBEBE.toInt() else 0xFF858585.toInt()
        }
        enhanceLuoPaperPixels(pixels, width, height)
        fun mean(startX: Int, endX: Int): Int {
            var total = 0L
            var count = 0
            for (y in 8 until height - 8) for (x in startX until endX) {
                val p = pixels[y * width + x]
                total += ((p ushr 16 and 0xFF) + (p ushr 8 and 0xFF) + (p and 0xFF)) / 3
                count++
            }
            return (total / count).toInt()
        }
        val bright = mean(8, 40)
        val shadow = mean(56, 88)
        assertTrue(kotlin.math.abs(bright - shadow) < 35)
    }

    @Test
    fun paperEnhancementRejectsInvalidPixelBuffers() {
        assertThrows(IllegalArgumentException::class.java) {
            enhanceLuoPaperPixels(IntArray(3), 2, 2)
        }
    }

    @Test
    fun invalidPageMovesDoNotMutateTheList() {
        val pages = mutableListOf("one", "two")
        assertFalse(moveLuoScanItem(pages, -1, 0))
        assertFalse(moveLuoScanItem(pages, 0, 2))
        assertEquals(listOf("one", "two"), pages)
    }
}
