package com.luo.apps

import org.junit.Assert.assertEquals
import org.junit.Test

class LuoGravityGestureTest {
    @Test fun angleDeltaTakesTheShortestRouteAcrossPiBoundary() {
        val delta = LuoGravityPhysics.wrappedAngleDelta(-3.10f, 3.10f)
        assertEquals(0.083f, delta, 0.01f)
    }

    @Test fun aFullCircleBuildsAFullVortexAndIsBounded() {
        val fullTurn = (2.0 * Math.PI).toFloat()
        assertEquals(1f, LuoGravityPhysics.vortexStrength(fullTurn), 0.001f)
        assertEquals(-1f, LuoGravityPhysics.vortexStrength(-fullTurn * 3f), 0.001f)
    }

    @Test fun pinchZoomNeverLeavesTheSafeScaleRange() {
        assertEquals(1.42f, LuoGravityPhysics.zoom(1f, 1.5f), 0.001f)
        assertEquals(0.76f, LuoGravityPhysics.zoom(1f, 0.1f), 0.001f)
    }

    @Test fun inertiaDecaysWithoutReversingDirection() {
        assertEquals(8.6f, LuoGravityPhysics.decayVelocity(10f), 0.001f)
        assertEquals(-8.6f, LuoGravityPhysics.decayVelocity(-10f), 0.001f)
    }
}
