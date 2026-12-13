package com.luo.apps

import kotlin.math.sqrt

internal data class LuoPdfBitmapSize(val width: Int, val height: Int) {
    val pixels: Long get() = width.toLong() * height.toLong()
}

/**
 * Produces a bounded render size before allocating a PDF page bitmap.
 * Bounds both the longest edge and total ARGB pixel count.
 */
internal fun calculateLuoPdfBitmapSize(
    pageWidth: Int,
    pageHeight: Int,
    maxEdge: Int = 1800,
    maxPixels: Long = 3_000_000L,
    maxScale: Float = 1.5f
): LuoPdfBitmapSize {
    require(pageWidth > 0 && pageHeight > 0) { "PDF page dimensions must be positive." }
    require(maxEdge > 0 && maxPixels > 0L && maxScale > 0f) { "PDF render limits must be positive." }

    val longestEdge = maxOf(pageWidth, pageHeight).toFloat()
    val sourcePixels = pageWidth.toDouble() * pageHeight.toDouble()
    val pixelBudgetScale = sqrt(maxPixels.toDouble() / sourcePixels).toFloat()
    val scale = minOf(maxScale, maxEdge / longestEdge, pixelBudgetScale)

    return LuoPdfBitmapSize(
        width = (pageWidth * scale).toInt().coerceAtLeast(1),
        height = (pageHeight * scale).toInt().coerceAtLeast(1)
    )
}
