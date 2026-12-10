package com.luo.apps

/** Low-pass stroke stabilizer. Strength 0 follows the pointer exactly; higher values reduce jitter. */
internal data class LuoPaintTouchPoint(val x: Float, val y: Float)

internal object LuoPaintStrokeStabilizer {
    fun advance(previous: LuoPaintTouchPoint, target: LuoPaintTouchPoint, strength: Float): LuoPaintTouchPoint {
        val amount = if (strength.isFinite()) strength.coerceIn(0f, 0.9f) else 0f
        val follow = 1f - amount * 0.82f
        return LuoPaintTouchPoint(
            previous.x + (target.x - previous.x) * follow,
            previous.y + (target.y - previous.y) * follow
        )
    }
}
