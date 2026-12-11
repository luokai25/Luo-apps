package com.luo.apps

import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.runtime.rememberUpdatedState
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.sqrt
import kotlin.math.max

/**
 * Shared gesture vocabulary for Luo applications.
 *
 * Apply this only to a deliberate gesture surface. Keep destructive actions behind
 * an explicit confirmation and provide visible alternatives for every gesture.
 */
internal enum class LuoMotionSwipe { LEFT, RIGHT, UP, DOWN }
internal enum class LuoMotionCircle { CLOCKWISE, COUNTER_CLOCKWISE }

internal fun normalizeLuoMotionAngle(delta: Float): Float {
    if (!delta.isFinite()) return 0f
    var normalized = delta
    val pi = PI.toFloat()
    while (normalized > pi) normalized -= 2f * pi
    while (normalized < -pi) normalized += 2f * pi
    return normalized
}

internal fun isLuoMotionCircularGesture(
    angleTravel: Float,
    radialDrift: Float,
    initialRadius: Float,
    minDimension: Float
): Boolean {
    if (!angleTravel.isFinite() || !radialDrift.isFinite() ||
        !initialRadius.isFinite() || !minDimension.isFinite() ||
        minDimension <= 0f || initialRadius <= 0f || radialDrift < 0f
    ) return false

    val minimumRadius = minDimension * 0.16f
    val maximumRadius = minDimension * 0.48f
    val allowedDrift = max(initialRadius * 0.42f, minDimension * 0.025f)
    return initialRadius in minimumRadius..maximumRadius &&
        abs(angleTravel) >= 1.25f &&
        radialDrift <= allowedDrift
}

/**
 * Swipe, long-press, pinch and circular gestures share one small API across Luo apps.
 * A circular gesture is recognized only when the finger follows a reasonably stable
 * radius around the center of the gesture surface; ordinary drags remain swipes.
 */
internal fun Modifier.luoMotionGestures(
    enabled: Boolean = true,
    onSwipe: (LuoMotionSwipe) -> Unit = {},
    onLongPress: () -> Unit = {},
    onTap: (Offset) -> Unit = {},
    onDoubleTap: () -> Unit = {},
    onPinch: (Float) -> Unit = {},
    onCircularGesture: (LuoMotionCircle) -> Unit = {}
): Modifier {
    return composed {
        val latestOnSwipe = rememberUpdatedState(onSwipe)
        val latestOnLongPress = rememberUpdatedState(onLongPress)
        val latestOnTap = rememberUpdatedState(onTap)
        val latestOnDoubleTap = rememberUpdatedState(onDoubleTap)
        val latestOnPinch = rememberUpdatedState(onPinch)
        val latestOnCircularGesture = rememberUpdatedState(onCircularGesture)

        if (!enabled) return@composed this

        this
        .pointerInput(enabled) {
            var totalX = 0f
            var totalY = 0f
            var initialRadius = 0f
            var previousAngle = 0f
            var angleTravel = 0f
            var radialDrift = 0f

            detectDragGestures(
                onDragStart = { start ->
                    totalX = 0f
                    totalY = 0f
                    val centerX = size.width / 2f
                    val centerY = size.height / 2f
                    initialRadius = sqrt((start.x - centerX) * (start.x - centerX) + (start.y - centerY) * (start.y - centerY))
                    previousAngle = atan2(start.y - centerY, start.x - centerX)
                    angleTravel = 0f
                    radialDrift = 0f
                },
                onDragEnd = {
                    val minDimension = minOf(size.width, size.height).toFloat()
                    if (isLuoMotionCircularGesture(angleTravel, radialDrift, initialRadius, minDimension)) {
                        latestOnCircularGesture.value(if (angleTravel > 0f) LuoMotionCircle.CLOCKWISE else LuoMotionCircle.COUNTER_CLOCKWISE)
                    } else {
                        val threshold = viewConfiguration.touchSlop * 2f
                        if (abs(totalX) > abs(totalY) && abs(totalX) > threshold) {
                            latestOnSwipe.value(if (totalX > 0f) LuoMotionSwipe.RIGHT else LuoMotionSwipe.LEFT)
                        } else if (abs(totalY) > threshold) {
                            latestOnSwipe.value(if (totalY > 0f) LuoMotionSwipe.DOWN else LuoMotionSwipe.UP)
                        }
                    }
                },
                onDragCancel = {
                    totalX = 0f
                    totalY = 0f
                    angleTravel = 0f
                }
            ) { change, dragAmount ->
                change.consume()
                totalX += dragAmount.x
                totalY += dragAmount.y

                val centerX = size.width / 2f
                val centerY = size.height / 2f
                val currentRadius = sqrt((change.position.x - centerX) * (change.position.x - centerX) + (change.position.y - centerY) * (change.position.y - centerY))
                radialDrift = max(radialDrift, abs(currentRadius - initialRadius))
                val currentAngle = atan2(change.position.y - centerY, change.position.x - centerX)
                angleTravel += normalizeLuoMotionAngle(currentAngle - previousAngle)
                previousAngle = currentAngle
            }
        }
        .pointerInput(enabled) {
            detectTapGestures(
                onTap = { latestOnTap.value(it) },
                onDoubleTap = { latestOnDoubleTap.value() },
                onLongPress = { latestOnLongPress.value() }
            )
        }
        .pointerInput(enabled) {
            detectTransformGestures(panZoomLock = true) { _, _, zoomChange, _ ->
                if (zoomChange.isFinite() && abs(zoomChange - 1f) > 0.005f) latestOnPinch.value(zoomChange)
            }
        }
    }
}
