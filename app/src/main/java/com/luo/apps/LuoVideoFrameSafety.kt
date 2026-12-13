package com.luo.apps

import kotlin.math.floor
import kotlin.math.sqrt

/**
 * Bounded dimensions for extracting one representative video frame.
 *
 * On API 27+, MediaMetadataRetriever can decode directly to these dimensions.
 * API 26 has no scaled-frame API, so it is accepted only when the source frame
 * already fits the same memory budget.
 */
internal data class LuoVideoFrameDecodePlan(
    val width: Int,
    val height: Int,
    val sourcePixels: Long,
    val outputPixels: Long,
    val useScaledDecoder: Boolean
)

internal fun calculateLuoVideoFrameDecodePlan(
    sourceWidth: Int,
    sourceHeight: Int,
    supportsScaledDecode: Boolean,
    maxEdge: Int = 1920,
    maxPixels: Long = 3_686_400L
): LuoVideoFrameDecodePlan? {
    if (sourceWidth <= 0 || sourceHeight <= 0 || maxEdge <= 0 || maxPixels <= 0L) return null

    val sourcePixels = sourceWidth.toLong() * sourceHeight.toLong()
    val sourceFits = maxOf(sourceWidth, sourceHeight) <= maxEdge && sourcePixels <= maxPixels
    if (!supportsScaledDecode) {
        if (!sourceFits) return null
        return LuoVideoFrameDecodePlan(
            sourceWidth, sourceHeight, sourcePixels, sourcePixels, useScaledDecoder = false
        )
    }

    if (sourceFits) {
        // Use the bounded API even when no downscaling is needed. Metadata can be
        // incorrect, and an unbounded getFrameAtTime call would trust it too much.
        return LuoVideoFrameDecodePlan(
            sourceWidth, sourceHeight, sourcePixels, sourcePixels, useScaledDecoder = true
        )
    }

    val edgeScale = maxEdge.toDouble() / maxOf(sourceWidth, sourceHeight).toDouble()
    val pixelScale = sqrt(maxPixels.toDouble() / sourcePixels.toDouble())
    val scale = minOf(1.0, edgeScale, pixelScale)
    val width = floor(sourceWidth.toDouble() * scale).toInt().coerceAtLeast(1)
    val height = floor(sourceHeight.toDouble() * scale).toInt().coerceAtLeast(1)
    val outputPixels = width.toLong() * height.toLong()

    if (maxOf(width, height) > maxEdge || outputPixels > maxPixels) return null
    return LuoVideoFrameDecodePlan(
        width, height, sourcePixels, outputPixels, useScaledDecoder = true
    )
}

/** Select a bounded timestamp near the start, or the midpoint of a short clip. */
internal fun chooseLuoVideoFrameTimeUs(durationMs: Long?): Long {
    if (durationMs == null || durationMs <= 0L) return 1_000_000L
    val boundedDurationMs = durationMs.coerceAtMost(60L * 60L * 1000L)
    return minOf(1_000_000L, boundedDurationMs * 500L)
}
