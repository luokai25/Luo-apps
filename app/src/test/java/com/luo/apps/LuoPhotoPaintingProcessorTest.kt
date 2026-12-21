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

    @Test fun pixelArtCreatesFlatColorBlocks() {
        val source = IntArray(64) { i -> 0xFF000000.toInt() or ((i * 3) shl 16) or ((255 - i * 3) shl 8) or (i * 2) }
        val output = LuoPhotoPaintingProcessor.process(source, 8, 8, LuoPhotoPaintingProcessor.PIXEL_ART, 1f)
        assertEquals(output[0], output[1]); assertEquals(output[0], output[8])
    }

    @Test fun allDeclaredStylesProduceValidImages() {
        val source = IntArray(49) { i -> 0xFF000000.toInt() or ((i * 4) shl 16) or ((i * 3) shl 8) or (255 - i * 3) }
        LuoPhotoPaintingProcessor.styles.forEach { style ->
            val output = LuoPhotoPaintingProcessor.process(source, 7, 7, style, .7f)
            assertEquals(source.size, output.size)
            assertEquals(0xFF, (output[0] ushr 24) and 0xFF)
        }
    }

    @Test fun rejectsMismatchedPixelBufferAndUnknownStyle() {
        assertThrows(IllegalArgumentException::class.java) { LuoPhotoPaintingProcessor.process(intArrayOf(1), 2, 2, LuoPhotoPaintingProcessor.OIL, .5f) }
        assertThrows(IllegalArgumentException::class.java) { LuoPhotoPaintingProcessor.process(intArrayOf(1), 1, 1, "Unknown", .5f) }
    }
    @Test fun nonFiniteStrengthFallsBackToNeutralProcessing() {
        val source = IntArray(25) { i -> 0xFF000000.toInt() or ((i * 9) shl 16) or ((255 - i * 7) shl 8) or (i * 5) }
        val neutral = LuoPhotoPaintingProcessor.process(source, 5, 5, LuoPhotoPaintingProcessor.OIL, 0f)
        val invalid = LuoPhotoPaintingProcessor.process(source, 5, 5, LuoPhotoPaintingProcessor.OIL, Float.NaN)
        assertEquals(neutral.toList(), invalid.toList())
    }
}
