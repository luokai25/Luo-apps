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
    fun invalidPageMovesDoNotMutateTheList() {
        val pages = mutableListOf("one", "two")
        assertFalse(moveLuoScanItem(pages, -1, 0))
        assertFalse(moveLuoScanItem(pages, 0, 2))
        assertEquals(listOf("one", "two"), pages)
    }
}
