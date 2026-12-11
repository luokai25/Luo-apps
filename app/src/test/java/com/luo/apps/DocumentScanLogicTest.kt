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
                val base = if ((x / 12) % 2 == 0) 24 else 232
                val left = if (x > 0) (if (((x - 1) / 12) % 2 == 0) 24 else 232) else base
                val right = if (x < width - 1) (if (((x + 1) / 12) % 2 == 0) 24 else 232) else base
                gray[y * width + x] = ((left + 2 * base + right + 2) / 4).toByte()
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
    fun invalidPageMovesDoNotMutateTheList() {
        val pages = mutableListOf("one", "two")
        assertFalse(moveLuoScanItem(pages, -1, 0))
        assertFalse(moveLuoScanItem(pages, 0, 2))
        assertEquals(listOf("one", "two"), pages)
    }
}
