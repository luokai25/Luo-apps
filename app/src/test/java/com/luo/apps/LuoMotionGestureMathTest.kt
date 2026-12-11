package com.luo.apps

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LuoMotionGestureMathTest {
    @Test
    fun angleNormalizationChoosesShortestTurnAcrossBoundary() {
        val wrapped = normalizeLuoMotionAngle((Math.PI * 1.5).toFloat())
        assertTrue(wrapped < 0f)
        assertTrue(kotlin.math.abs(wrapped + (Math.PI / 2.0).toFloat()) < 0.0001f)
    }

    @Test
    fun stableArcIsRecognizedAsCircularGesture() {
        assertTrue(isLuoMotionCircularGesture(
            angleTravel = 1.5f,
            radialDrift = 8f,
            initialRadius = 120f,
            minDimension = 400f
        ))
    }

    @Test
    fun straightSwipeIsNotMisclassifiedAsCircularGesture() {
        assertFalse(isLuoMotionCircularGesture(
            angleTravel = 0.2f,
            radialDrift = 80f,
            initialRadius = 120f,
            minDimension = 400f
        ))
    }

    @Test
    fun nonFiniteGestureMeasurementsAreRejected() {
        assertFalse(isLuoMotionCircularGesture(
            angleTravel = Float.NaN,
            radialDrift = 0f,
            initialRadius = 100f,
            minDimension = 400f
        ))
    }

    @Test
    fun circularGestureOutsideTheIntentRingIsRejected() {
        assertFalse(isLuoMotionCircularGesture(
            angleTravel = 2f,
            radialDrift = 2f,
            initialRadius = 20f,
            minDimension = 400f
        ))
    }
}
