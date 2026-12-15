package com.luo.apps

import org.junit.Assert.assertEquals
import org.junit.Test

class GalleryMediaSortTest {
    private data class Item(val name: String, val size: Long)
    private val items = listOf(Item("small", 10L), Item("large", 900L), Item("unknown", 0L), Item("medium", 200L))

    @Test fun largestSortsDescendingByActualBytes() {
        assertEquals(listOf("large", "medium", "small", "unknown"), gallerySortBySize(items, { it.size }, true).map { it.name })
    }

    @Test fun smallestSortsAscendingAndKeepsUnknownAtStart() {
        assertEquals(listOf("unknown", "small", "medium", "large"), gallerySortBySize(items, { it.size }, false).map { it.name })
    }

    @Test fun negativeSizeIsSafelyTreatedAsUnknown() {
        val values = listOf(Item("bad", -10L), Item("known", 20L))
        assertEquals(listOf("bad", "known"), gallerySortBySize(values, { it.size }, false).map { it.name })
    }
}
