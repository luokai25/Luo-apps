package com.luo.apps

import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** Deterministic, fully on-device photo stylization. Input/output are ARGB pixel arrays. */
internal object LuoPhotoPaintingProcessor {
    const val MAX_PIXELS = 2_000_000
    const val OIL = "Oil"
    const val WATERCOLOR = "Watercolor"
    const val SKETCH = "Sketch"
    const val ILLUSTRATION = "Illustration"
    val styles = setOf(OIL, WATERCOLOR, SKETCH, ILLUSTRATION)

    fun process(source: IntArray, width: Int, height: Int, style: String, strength: Float): IntArray {
        require(width in 1..4096 && height in 1..4096 && width.toLong() * height <= MAX_PIXELS) { "Image dimensions exceed the painting limit" }
        require(source.size == width * height) { "Pixel buffer does not match image dimensions" }
        require(style in styles) { "Unsupported painting style" }
        val amount = strength.coerceIn(0f, 1f)
        if (style == SKETCH) return sketch(source, width, height, amount)
        val radius = if (style == WATERCOLOR) 2 else 1
        val sigma = when (style) { OIL -> 52f - amount * 22f; WATERCOLOR -> 76f - amount * 24f; else -> 64f }
        val smooth = edgeAwareSmooth(source, width, height, radius, sigma)
        val levels = when (style) { OIL -> (13 - amount * 7).roundToInt().coerceAtLeast(5); WATERCOLOR -> (17 - amount * 6).roundToInt().coerceAtLeast(8); else -> (18 - amount * 7).roundToInt().coerceAtLeast(8) }
        val output = IntArray(source.size)
        for (i in source.indices) {
            val original = source[i]
            val filtered = smooth[i]
            val mix = when (style) { OIL -> 0.35f + amount * 0.65f; WATERCOLOR -> 0.48f + amount * 0.48f; else -> 0.30f + amount * 0.65f }
            var r = channel(original, 16) * (1f - mix) + channel(filtered, 16) * mix
            var g = channel(original, 8) * (1f - mix) + channel(filtered, 8) * mix
            var b = channel(original, 0) * (1f - mix) + channel(filtered, 0) * mix
            r = quantize(r, levels); g = quantize(g, levels); b = quantize(b, levels)
            if (style == WATERCOLOR) {
                val paper = (((i * 1103515245L + 12345L) ushr 29).toInt() and 7) - 3
                r = (r + paper * amount * 0.7f).coerceIn(0f, 255f)
                g = (g + paper * amount * 0.7f).coerceIn(0f, 255f)
                b = (b + paper * amount * 0.7f).coerceIn(0f, 255f)
            } else if (style == OIL) {
                val texture = ((((i % width) * 13 + (i / width) * 7) % 11) - 5) * amount * 0.45f
                r = (r + texture).coerceIn(0f, 255f); g = (g + texture).coerceIn(0f, 255f); b = (b + texture).coerceIn(0f, 255f)
            }
            output[i] = (original and -0x1000000) or (r.roundToInt() shl 16) or (g.roundToInt() shl 8) or b.roundToInt()
        }
        return output
    }

    private fun edgeAwareSmooth(src: IntArray, width: Int, height: Int, radius: Int, sigma: Float): IntArray {
        val out = IntArray(src.size)
        val rangeDenominator = 2f * sigma * sigma
        // Lookup table avoids millions of expensive exp() calls on mid-range phones.
        val rangeWeights = FloatArray(195_076) { distance -> exp((-distance / rangeDenominator).toDouble()).toFloat() }
        val kernelSize = radius * 2 + 1
        val spatialWeights = FloatArray(kernelSize * kernelSize) { index ->
            val dx = index % kernelSize - radius
            val dy = index / kernelSize - radius
            1f / (1f + dx * dx + dy * dy)
        }
        for (y in 0 until height) for (x in 0 until width) {
            val center = src[y * width + x]
            val cr = channel(center, 16); val cg = channel(center, 8); val cb = channel(center, 0)
            var rs = 0f; var gs = 0f; var bs = 0f; var total = 0f
            for (dy in -radius..radius) for (dx in -radius..radius) {
                val nx = (x + dx).coerceIn(0, width - 1); val ny = (y + dy).coerceIn(0, height - 1)
                val pixel = src[ny * width + nx]
                val dr = channel(pixel, 16) - cr; val dg = channel(pixel, 8) - cg; val db = channel(pixel, 0) - cb
                val colorDistance = dr * dr + dg * dg + db * db
                val spatial = spatialWeights[(dy + radius) * kernelSize + dx + radius]
                val weight = spatial * rangeWeights[colorDistance.toInt().coerceIn(0, rangeWeights.lastIndex)]
                rs += channel(pixel, 16) * weight; gs += channel(pixel, 8) * weight; bs += channel(pixel, 0) * weight; total += weight
            }
            out[y * width + x] = (center and -0x1000000) or
                ((rs / total).roundToInt().coerceIn(0, 255) shl 16) or
                ((gs / total).roundToInt().coerceIn(0, 255) shl 8) or
                (bs / total).roundToInt().coerceIn(0, 255)
        }
        return out
    }

    private fun sketch(src: IntArray, width: Int, height: Int, amount: Float): IntArray {
        val gray = IntArray(src.size) { i ->
            val p = src[i]; (channel(p, 16) * 0.299f + channel(p, 8) * 0.587f + channel(p, 0) * 0.114f).roundToInt()
        }
        val out = IntArray(src.size)
        for (y in 0 until height) for (x in 0 until width) {
            fun at(dx: Int, dy: Int) = gray[(y + dy).coerceIn(0, height - 1) * width + (x + dx).coerceIn(0, width - 1)]
            val gx = -at(-1,-1) + at(1,-1) - 2*at(-1,0) + 2*at(1,0) - at(-1,1) + at(1,1)
            val gy = -at(-1,-1) - 2*at(0,-1) - at(1,-1) + at(-1,1) + 2*at(0,1) + at(1,1)
            val edge = (abs(gx) + abs(gy)) / 8f
            val paper = 248f - gray[y * width + x] * (0.18f + 0.18f * amount)
            val ink = (paper - edge * (0.42f + 0.58f * amount)).roundToInt().coerceIn(18, 255)
            val p = src[y * width + x]
            out[y * width + x] = (p and -0x1000000) or (ink shl 16) or (ink shl 8) or ink
        }
        return out
    }

    private fun quantize(value: Float, levels: Int): Float {
        val step = 255f / (levels - 1)
        return (value.coerceIn(0f, 255f) / step).roundToInt() * step
    }
    private fun channel(color: Int, shift: Int) = (color ushr shift) and 0xFF
}
