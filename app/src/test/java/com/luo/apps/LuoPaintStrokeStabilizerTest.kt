package com.luo.apps

import org.junit.Assert.assertEquals
import org.junit.Test

class LuoPaintStrokeStabilizerTest {
    @Test fun zeroStrengthTracksPointerExactly() {
        val result = LuoPaintStrokeStabilizer.advance(LuoPaintTouchPoint(2f, 4f), LuoPaintTouchPoint(12f, 24f), 0f)
        assertEquals(12f, result.x, 0.0001f)
        assertEquals(24f, result.y, 0.0001f)
    }

    @Test fun strongerStabilizationMovesLessTowardNoisySample() {
        val previous = LuoPaintTouchPoint(0f, 0f)
        val target = LuoPaintTouchPoint(100f, 0f)
        val light = LuoPaintStrokeStabilizer.advance(previous, target, 0.2f)
        val strong = LuoPaintStrokeStabilizer.advance(previous, target, 0.8f)
        assertEquals(true, strong.x < light.x)
        assertEquals(true, strong.x > previous.x)
    }

    @Test fun stabilizerNeverOvershootsTarget() {
        val result = LuoPaintStrokeStabilizer.advance(LuoPaintTouchPoint(10f, 10f), LuoPaintTouchPoint(20f, 5f), 0.9f)
        assertEquals(true, result.x in 10f..20f)
        assertEquals(true, result.y in 5f..10f)
    }

    @Test fun nonFiniteStrengthFallsBackToDirectTracking() {
        val previous = LuoPaintTouchPoint(0f, 0f)
        val target = LuoPaintTouchPoint(8f, 13f)
        assertEquals(target, LuoPaintStrokeStabilizer.advance(previous, target, Float.NaN))
    }

    @Test fun strengthIsClampedToSafeRange() {
        val previous = LuoPaintTouchPoint(0f, 0f)
        val target = LuoPaintTouchPoint(100f, 100f)
        assertEquals(LuoPaintStrokeStabilizer.advance(previous, target, 0.9f), LuoPaintStrokeStabilizer.advance(previous, target, 2f))
        assertEquals(LuoPaintStrokeStabilizer.advance(previous, target, 0f), LuoPaintStrokeStabilizer.advance(previous, target, -1f))
    }
}
