package com.luo.apps

import android.graphics.Bitmap
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

/** Lightweight, offline sharpness estimate for scanned document pages. */
internal object LuoScanSharpness {
    data class Result(
        val known: Boolean,
        val blurry: Boolean,
        val ratio: Float,
        val edgeStrength: Float
    )

    private const val MAX_ANALYSIS_EDGE = 900
    private const val MAX_INPUT_EDGE = 16_384
    private const val MAX_INPUT_PIXELS = 64_000_000L
    private const val MIN_EDGE_STRENGTH = 14f
    private const val BLUR_RATIO_THRESHOLD = 1.45f

    /** Converts only a bounded bitmap copy to grayscale, keeping peak memory predictable. */
    fun analyzeBitmap(bitmap: Bitmap): Result {
        val scale = min(1.0, MAX_ANALYSIS_EDGE.toDouble() / max(bitmap.width, bitmap.height))
        val width = max(3, (bitmap.width * scale).toInt())
        val height = max(3, (bitmap.height * scale).toInt())
        val working = if (width != bitmap.width || height != bitmap.height) {
            Bitmap.createScaledBitmap(bitmap, width, height, true)
        } else bitmap
        return try {
            val pixels = IntArray(width * height)
            working.getPixels(pixels, 0, width, 0, 0, width, height)
            val gray = ByteArray(pixels.size) { index ->
                val color = pixels[index]
                (((color ushr 16 and 255) * 77 +
                    (color ushr 8 and 255) * 150 +
                    (color and 255) * 29) ushr 8).toByte()
            }
            pixels.fill(0)
            analyze(gray, width, height)
        } finally {
            if (working !== bitmap) working.recycle()
        }
    }

    /** Pure grayscale entry point, exposed internally for deterministic unit tests. */
    internal fun analyze(gray: ByteArray, width: Int, height: Int): Result {
        val inputPixels = width.toLong() * height.toLong()
        require(
            width >= 3 && height >= 3 &&
                width <= MAX_INPUT_EDGE && height <= MAX_INPUT_EDGE &&
                inputPixels <= MAX_INPUT_PIXELS &&
                inputPixels == gray.size.toLong()
        ) {
            "Invalid or oversized grayscale image dimensions."
        }
        val analysisScale = min(1.0, MAX_ANALYSIS_EDGE.toDouble() / max(width, height))
        val fullWidth = max(3, (width * analysisScale).toInt())
        val fullHeight = max(3, (height * analysisScale).toInt())
        val full = downscaleToMaxEdge(gray, width, height, MAX_ANALYSIS_EDGE)
        val halfWidth = max(3, fullWidth / 2)
        val halfHeight = max(3, fullHeight / 2)
        val half = downscale(full, fullWidth, fullHeight, halfWidth, halfHeight)
        val fullStrength = topMean(full, fullWidth, fullHeight)
        if (fullStrength < MIN_EDGE_STRENGTH) {
            return Result(known = false, blurry = false, ratio = 0f, edgeStrength = fullStrength)
        }
        val halfStrength = topMean(half, halfWidth, halfHeight)
        val ratio = if (halfStrength <= 0f) Float.POSITIVE_INFINITY
            else fullStrength / (halfStrength / 2f)
        return Result(
            known = true,
            blurry = ratio < BLUR_RATIO_THRESHOLD,
            ratio = ratio,
            edgeStrength = fullStrength
        )
    }

    private fun downscaleToMaxEdge(src: ByteArray, width: Int, height: Int, maxEdge: Int): ByteArray {
        val scale = min(1.0, maxEdge.toDouble() / max(width, height))
        val outWidth = max(3, (width * scale).toInt())
        val outHeight = max(3, (height * scale).toInt())
        return if (outWidth == width && outHeight == height) src.copyOf()
        else downscale(src, width, height, outWidth, outHeight)
    }

    private fun downscale(src: ByteArray, width: Int, height: Int, outWidth: Int, outHeight: Int): ByteArray {
        val out = ByteArray(outWidth * outHeight)
        for (y in 0 until outHeight) {
            val y0 = y * height / outHeight
            val y1 = max(y0 + 1, (y + 1) * height / outHeight)
            for (x in 0 until outWidth) {
                val x0 = x * width / outWidth
                val x1 = max(x0 + 1, (x + 1) * width / outWidth)
                var sum = 0
                var count = 0
                for (sourceY in y0 until min(height, y1)) {
                    for (sourceX in x0 until min(width, x1)) {
                        sum += src[sourceY * width + sourceX].toInt() and 255
                        count++
                    }
                }
                out[y * outWidth + x] = (sum / max(1, count)).toByte()
            }
        }
        return out
    }

    /** Mean gradient magnitude of the strongest 4% of interior pixels. */
    private fun topMean(gray: ByteArray, width: Int, height: Int): Float {
        val histogram = IntArray(512)
        var count = 0
        for (y in 1 until height - 1) {
            for (x in 1 until width - 1) {
                val index = y * width + x
                val gx = ((gray[index + 1].toInt() and 255) -
                    (gray[index - 1].toInt() and 255)) * 0.5f
                val gy = ((gray[index + width].toInt() and 255) -
                    (gray[index - width].toInt() and 255)) * 0.5f
                val magnitude = hypot(gx.toDouble(), gy.toDouble()).toFloat() * 0.5f
                count++
                histogram[magnitude.toInt().coerceIn(0, 511)]++
            }
        }
        if (count == 0) return 0f
        val target = max(1, (count * 0.04f).toInt())
        var remaining = target
        var weighted = 0.0
        for (bin in histogram.indices.reversed()) {
            if (remaining == 0) break
            val take = min(remaining, histogram[bin])
            weighted += bin.toDouble() * take
            remaining -= take
        }
        return (weighted / target).toFloat()
    }
}
