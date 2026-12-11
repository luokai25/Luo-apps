package com.luo.apps

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectTapGestures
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

internal fun isLuoMotionSwipeAllowed(
    direction: LuoMotionSwipe,
    allowedDirections: Set<LuoMotionSwipe>?
): Boolean = allowedDirections == null || direction in allowedDirections

private fun motionDistance(x: Float, y: Float): Float = sqrt(x * x + y * y)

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
    onSwipe: ((LuoMotionSwipe) -> Unit)? = null,
    swipeDirections: Set<LuoMotionSwipe>? = null,
    onLongPress: () -> Unit = {},
    onTap: (Offset) -> Unit = {},
    onDoubleTap: () -> Unit = {},
    onPinch: (Float) -> Unit = {},
    onCircularGesture: ((LuoMotionCircle) -> Unit)? = null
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
            .pointerInput(enabled, swipeDirections) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    val centerX = size.width / 2f
                    val centerY = size.height / 2f
                    val minDimension = minOf(size.width, size.height).toFloat()
                    var previousPosition = down.position
                    var totalX = 0f
                    var totalY = 0f
                    var hadMultiplePointers = false
                    val initialRadius = motionDistance(down.position.x - centerX, down.position.y - centerY)
                    var previousAngle = atan2(down.position.y - centerY, down.position.x - centerX)
                    var angleTravel = 0f
                    var radialDrift = 0f

                    do {
                        val event = awaitPointerEvent()
                        val pressed = event.changes.filter { it.pressed }

                        if (pressed.size >= 2) {
                            hadMultiplePointers = true
                            val first = pressed[0]
                            val second = pressed[1]
                            val previousDistance = motionDistance(
                                first.previousPosition.x - second.previousPosition.x,
                                first.previousPosition.y - second.previousPosition.y
                            )
                            val currentDistance = motionDistance(
                                first.position.x - second.position.x,
                                first.position.y - second.position.y
                            )
                            if (previousDistance > 1f && currentDistance > 1f) {
                                val scale = currentDistance / previousDistance
                                if (scale.isFinite() && abs(scale - 1f) > 0.005f) {
                                    latestOnPinch.value(scale)
                                }
                            }
                            event.changes.forEach { if (it.pressed) it.consume() }
                        } else if (pressed.size == 1 && !hadMultiplePointers) {
                            val change = pressed.first()
                            if (change.id == down.id) {
                                val delta = change.position - previousPosition
                                totalX += delta.x
                                totalY += delta.y
                                val swipeDirection = if (abs(totalX) > abs(totalY)) {
                                    if (totalX > 0f) LuoMotionSwipe.RIGHT else LuoMotionSwipe.LEFT
                                } else {
                                    if (totalY > 0f) LuoMotionSwipe.DOWN else LuoMotionSwipe.UP
                                }
                                val swipeAllowed = latestOnSwipe.value != null &&
                                    isLuoMotionSwipeAllowed(swipeDirection, swipeDirections)
                                if ((swipeAllowed || latestOnCircularGesture.value != null) &&
                                    motionDistance(totalX, totalY) > viewConfiguration.touchSlop
                                ) {
                                    change.consume()
                                }

                                val currentRadius = motionDistance(
                                    change.position.x - centerX,
                                    change.position.y - centerY
                                )
                                radialDrift = max(radialDrift, abs(currentRadius - initialRadius))
                                val currentAngle = atan2(
                                    change.position.y - centerY,
                                    change.position.x - centerX
                                )
                                angleTravel += normalizeLuoMotionAngle(currentAngle - previousAngle)
                                previousAngle = currentAngle
                                previousPosition = change.position
                            }
                        }
                    } while (event.changes.any { it.pressed })

                    if (!hadMultiplePointers) {
                        if (isLuoMotionCircularGesture(angleTravel, radialDrift, initialRadius, minDimension)) {
                            latestOnCircularGesture.value?.invoke(
                                if (angleTravel > 0f) LuoMotionCircle.CLOCKWISE
                                else LuoMotionCircle.COUNTER_CLOCKWISE
                            )
                        } else {
                            val threshold = viewConfiguration.touchSlop * 2f
                            val direction = if (abs(totalX) > abs(totalY)) {
                                if (totalX > 0f) LuoMotionSwipe.RIGHT else LuoMotionSwipe.LEFT
                            } else {
                                if (totalY > 0f) LuoMotionSwipe.DOWN else LuoMotionSwipe.UP
                            }
                            if (motionDistance(totalX, totalY) > threshold &&
                                isLuoMotionSwipeAllowed(direction, swipeDirections)
                            ) {
                                latestOnSwipe.value?.invoke(direction)
                            }
                        }
                    }
                }
            }
        .pointerInput(enabled) {
            detectTapGestures(
                onTap = { latestOnTap.value(it) },
                onDoubleTap = { latestOnDoubleTap.value() },
                onLongPress = { latestOnLongPress.value() }
            )
        }
    }
}
