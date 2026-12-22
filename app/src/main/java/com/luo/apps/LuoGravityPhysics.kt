package com.luo.apps

import kotlin.math.PI

/** Small, deterministic physics helpers shared by the spatial launcher and its unit tests. */
internal object LuoGravityPhysics {
    fun wrappedAngleDelta(current: Float, previous: Float): Float {
        var delta = current - previous
        while (delta > PI.toFloat()) delta -= (2.0 * PI).toFloat()
        while (delta < -PI.toFloat()) delta += (2.0 * PI).toFloat()
        return delta
    }

    fun vortexStrength(accumulatedAngle: Float): Float =
        (accumulatedAngle / (2.0 * PI).toFloat()).coerceIn(-1f, 1f)

    fun zoom(currentScale: Float, zoomFactor: Float): Float =
        (currentScale * zoomFactor).coerceIn(0.76f, 1.42f)

    fun decayVelocity(velocity: Float, damping: Float = 0.86f): Float =
        velocity * damping.coerceIn(0f, 1f)
}
