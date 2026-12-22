package com.luo.apps

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class GalleryPhotoEditorAdvancedTest {
    @Test fun redHslSaturationChangesRedRangeWithoutChangingNeutralGray() {
        val before = galleryHslAdjust(0.65f, 0.40f, 0.40f, EditState())
        val after = galleryHslAdjust(0.65f, 0.40f, 0.40f, EditState(redSaturation = 1f))
        assertTrue(kotlin.math.abs(after[0] - after[1]) > kotlin.math.abs(before[0] - before[1]))
        val gray = galleryHslAdjust(0.5f, 0.5f, 0.5f, EditState(redSaturation = 1f))
        assertTrue(kotlin.math.abs(gray[0] - gray[1]) < 0.0001f)
    }

    @Test fun toneCurveAnchorsMoveShadowsAndRemainBounded() {
        val neutral = EditState()
        val lifted = galleryCurveChannel(0.25f, neutral.copy(curveShadows = 1f))
        assertTrue(lifted > 0.25f)
        assertTrue(galleryCurveChannel(0.25f, neutral.copy(curveShadows = -1f)) < 0.25f)
        for (i in 0..100) {
            val value = galleryCurveChannel(i / 100f, neutral.copy(curveShadows = 1f, curveMidtones = -1f, curveHighlights = 1f))
            assertTrue(value in 0f..1f)
        }
    }

    @Test fun recipeRoundTripPreservesMasksCurvesAndLayerStack() {
        val state = EditState(
            hueShift = 14f,
            redSaturation = 0.35f,
            greenLuminance = -0.2f,
            curveShadows = 0.25f,
            curveMidtones = -0.1f,
            maskEnabled = true,
            maskCenterX = 0.28f,
            maskRadius = 0.4f,
            maskExposure = -0.3f,
            layers = listOf(GalleryAdjustmentLayer("layer-1", "Warm lift", true, 0.7f, 0.2f, 0.3f, 0.1f))
        )
        assertEquals(state, decodeEditState(encodeEditState(state)))
    }
}
