package com.luo.apps

import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min

/**
 * Applies restrained paper white-balance and low-frequency illumination flattening.
 * The input ARGB array is modified in place to avoid another full-frame allocation.
 */
internal fun enhanceLuoPaperPixels(pixels: IntArray, width: Int, height: Int) {
    require(width > 0 && height > 0 && pixels.size == width * height) { "Invalid paper image dimensions." }
    if (pixels.isEmpty()) return

    val histogram = IntArray(256)
    for (pixel in pixels) {
        val r = pixel ushr 16 and 0xFF
        val g = pixel ushr 8 and 0xFF
        val b = pixel and 0xFF
        val luminance = (r * 77 + g * 150 + b * 29) shr 8
        histogram[luminance]++
    }
    val brightCutoff = run {
        val target = ceil(pixels.size * 0.72).toInt()
        var cumulative = 0
        var threshold = 190
        for (value in 255 downTo 0) {
            cumulative += histogram[value]
            if (cumulative >= target) { threshold = value; break }
        }
        threshold.coerceIn(150, 248)
    }

    var redSum = 0L
    var greenSum = 0L
    var blueSum = 0L
    var samples = 0L
    for (pixel in pixels) {
        val r = pixel ushr 16 and 0xFF
        val g = pixel ushr 8 and 0xFF
        val b = pixel and 0xFF
        val luminance = (r * 77 + g * 150 + b * 29) shr 8
        if (luminance >= brightCutoff) {
            redSum += r; greenSum += g; blueSum += b; samples++
        }
    }
    if (samples == 0L) return
    val targetWhite = 244f
    val redGain = (targetWhite / (redSum.toFloat() / samples)).coerceIn(0.88f, 1.22f)
    val greenGain = (targetWhite / (greenSum.toFloat() / samples)).coerceIn(0.88f, 1.22f)
    val blueGain = (targetWhite / (blueSum.toFloat() / samples)).coerceIn(0.88f, 1.22f)

    // A small luminance grid captures broad shadows without a full-size integral image.
    val gridWidth = min(48, width).coerceAtLeast(1)
    val gridHeight = min(48, height).coerceAtLeast(1)
    val sums = LongArray(gridWidth * gridHeight)
    val counts = IntArray(gridWidth * gridHeight)
    for (y in 0 until height) {
        val gy = min(gridHeight - 1, y * gridHeight / height)
        for (x in 0 until width) {
            val gx = min(gridWidth - 1, x * gridWidth / width)
            val cell = gy * gridWidth + gx
            val pixel = pixels[y * width + x]
            val r = ((pixel ushr 16 and 0xFF) * redGain).toInt().coerceIn(0,255)
            val g = ((pixel ushr 8 and 0xFF) * greenGain).toInt().coerceIn(0,255)
            val b = ((pixel and 0xFF) * blueGain).toInt().coerceIn(0,255)
            sums[cell] += (r * 77 + g * 150 + b * 29) shr 8
            counts[cell]++
        }
    }
    val grid = IntArray(sums.size) { index ->
        if (counts[index] == 0) 232 else (sums[index] / counts[index]).toInt().coerceAtLeast(1)
    }
    val sorted = grid.copyOf().also { it.sort() }
    val reference = sorted[sorted.size / 2].coerceIn(180, 248).toFloat()

    for (y in 0 until height) {
        val fy = if (gridHeight == 1) 0f else y.toFloat() * (gridHeight - 1) / max(1, height - 1)
        val y0 = fy.toInt()
        val y1 = min(gridHeight - 1, y0 + 1)
        val wy = fy - y0
        for (x in 0 until width) {
            val fx = if (gridWidth == 1) 0f else x.toFloat() * (gridWidth - 1) / max(1, width - 1)
            val x0 = fx.toInt()
            val x1 = min(gridWidth - 1, x0 + 1)
            val wx = fx - x0
            val top = grid[y0 * gridWidth + x0] * (1f - wx) + grid[y0 * gridWidth + x1] * wx
            val bottom = grid[y1 * gridWidth + x0] * (1f - wx) + grid[y1 * gridWidth + x1] * wx
            val localLight = (top * (1f - wy) + bottom * wy).coerceAtLeast(1f)
            val flatten = (reference / localLight).coerceIn(0.82f, 1.22f)
            val index = y * width + x
            val pixel = pixels[index]
            val r = (((pixel ushr 16 and 0xFF) * redGain) * flatten).toInt().coerceIn(0,255)
            val g = (((pixel ushr 8 and 0xFF) * greenGain) * flatten).toInt().coerceIn(0,255)
            val b = (((pixel and 0xFF) * blueGain) * flatten).toInt().coerceIn(0,255)
            pixels[index] = (pixel and -0x1000000) or (r shl 16) or (g shl 8) or b
        }
    }
}
