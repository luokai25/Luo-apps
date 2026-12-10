package com.luo.apps

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class LuoPhotoPaintingProcessorTest {
    @Test fun oilStyleIsDeterministicAndChangesPixels() {
        val source = IntArray(81) { i -> val x=i%9; val y=i/9; 0xFF000000.toInt() or ((x*28) shl 16) or ((y*28) shl 8) or ((x+y)*14) }
        val first = LuoPhotoPaintingProcessor.process(source, 9, 9, LuoPhotoPaintingProcessor.OIL, 0.8f)
        val second = LuoPhotoPaintingProcessor.process(source, 9, 9, LuoPhotoPaintingProcessor.OIL, 0.8f)
        assertEquals(first.toList(), second.toList())
        assertNotEquals(source.toList(), first.toList())
    }

    @Test fun sketchOutputIsGrayscale() {
        val source = IntArray(25) { i -> 0xFF000000.toInt() or ((i*9) shl 16) or ((255-i*7) shl 8) or (i*5) }
        val output = LuoPhotoPaintingProcessor.process(source, 5, 5, LuoPhotoPaintingProcessor.SKETCH, 1f)
        output.forEach { pixel -> assertEquals((pixel ushr 16) and 255, (pixel ushr 8) and 255); assertEquals((pixel ushr 8) and 255, pixel and 255) }
    }

    @Test fun rejectsMismatchedPixelBufferAndUnknownStyle() {
        assertThrows(IllegalArgumentException::class.java) { LuoPhotoPaintingProcessor.process(intArrayOf(1), 2, 2, LuoPhotoPaintingProcessor.OIL, .5f) }
        assertThrows(IllegalArgumentException::class.java) { LuoPhotoPaintingProcessor.process(intArrayOf(1), 1, 1, "Unknown", .5f) }
    }
}
