package com.luo.apps

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CameraEmulationRendererTest {
    @Test fun neutralProfilePreservesNeutralMidGray() {
        val result = CameraEmulationRenderer.transformPixel(
            0xFF808080.toInt(), 1f, 1f, 0f, 0f, 0f, 0f, 0f
        )
        assertEquals(0xFF808080.toInt(), result)
    }

    @Test fun warmthMovesRedUpAndBlueDown() {
        val neutral = CameraEmulationRenderer.transformPixel(
            0xFF808080.toInt(), 1f, 1f, 0f, 0f, 0f, 0f, 0f
        )
        val warm = CameraEmulationRenderer.transformPixel(
            0xFF808080.toInt(), 1f, 1f, 1f, 0f, 0f, 0f, 0f
        )
        assertTrue(((warm ushr 16) and 255) > ((neutral ushr 16) and 255))
        assertTrue((warm and 255) < (neutral and 255))
    }

    @Test fun vignetteDarkensEdgesWithoutChangingCenter() {
        val center = CameraEmulationRenderer.transformPixel(
            0xFFFFFFFF.toInt(), 1f, 1f, 0f, 0.5f, 0f, 0f, 0f
        )
        val edge = CameraEmulationRenderer.transformPixel(
            0xFFFFFFFF.toInt(), 1f, 1f, 0f, 0.5f, 0f, 1f, 0f
        )
        assertEquals(255, (center ushr 16) and 255)
        assertTrue(((edge ushr 16) and 255) < ((center ushr 16) and 255))
    }

    @Test fun grainIsDeterministicAndChangesPixel() {
        val a = CameraEmulationRenderer.transformPixel(
            0xFF808080.toInt(), 1f, 1f, 0f, 0f, 0f, 0f, 9f
        )
        val b = CameraEmulationRenderer.transformPixel(
            0xFF808080.toInt(), 1f, 1f, 0f, 0f, 0f, 0f, 9f
        )
        assertEquals(a, b)
        assertTrue(a != 0xFF808080.toInt())
    }

    @Test fun highlightShoulderRetainsMidtonesAndSoftensBrightClipping() {
        val midtone = 0xFF808080.toInt()
        val bright = 0xFFF0F0F0.toInt()
        val neutralMid = CameraEmulationRenderer.transformPixel(
            midtone, 1f, 1f, 0f, 0f, 0f, 0f, 0f, 0.6f
        )
        val neutralBright = CameraEmulationRenderer.transformPixel(
            bright, 1f, 1f, 0f, 0f, 0f, 0f, 0f, 0f
        )
        val rolledBright = CameraEmulationRenderer.transformPixel(
            bright, 1f, 1f, 0f, 0f, 0f, 0f, 0f, 0.6f
        )
        assertEquals(midtone, neutralMid)
        assertEquals(240, (neutralBright ushr 16) and 255)
        assertTrue(((rolledBright ushr 16) and 255) < ((neutralBright ushr 16) and 255))
    }

    @Test fun saturationAndHalationStayWithinArgbBounds() {
        val result = CameraEmulationRenderer.transformPixel(
            0xFFFFFFFF.toInt(), 2f, 1.8f, 1f, 1f, 1f, 1f, 20f
        )
        assertEquals(0xFF, result ushr 24)
        assertTrue(((result ushr 16) and 255) in 0..255)
        assertTrue(((result ushr 8) and 255) in 0..255)
        assertTrue((result and 255) in 0..255)
    }
}
