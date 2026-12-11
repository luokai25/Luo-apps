package com.luo.apps

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.assertThrows
import org.junit.Test

class LuoPdfCompressionTest {
    @Test fun scalesPageTo120DpiWithoutExceedingMaximumEdge() {
        val size = calculateLuoPdfRasterDimensions(612, 792)
        assertEquals(1020, size.width)
        assertEquals(1320, size.height)
        assertTrue(size.pixels <= 48_000_000L)
    }

    @Test fun capsVeryLargePageEdge() {
        val size = calculateLuoPdfRasterDimensions(4000, 6000)
        assertEquals(1066, size.width)
        assertEquals(1600, size.height)
    }

    @Test fun rejectsInvalidPageDimensions() {
        assertThrows(IllegalArgumentException::class.java) {
            calculateLuoPdfRasterDimensions(0, 792)
        }
        assertThrows(IllegalArgumentException::class.java) {
            calculateLuoPdfRasterDimensions(612, -1)
        }
    }
}
