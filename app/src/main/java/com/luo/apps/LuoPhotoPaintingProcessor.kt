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
    const val ANIME = "Anime"
    const val PASTEL = "Pastel"
    const val CHARCOAL = "Charcoal"
    const val PIXEL_ART = "Pixel Art"
    val styles = linkedSetOf(OIL, WATERCOLOR, SKETCH, ILLUSTRATION, ANIME, PASTEL, CHARCOAL, PIXEL_ART)

    fun process(source: IntArray, width: Int, height: Int, style: String, strength: Float): IntArray {
        require(width in 1..4096 && height in 1..4096 && width.toLong() * height <= MAX_PIXELS) { "Image dimensions exceed the painting limit" }
        require(source.size == width * height) { "Pixel buffer does not match image dimensions" }
        require(style in styles) { "Unsupported painting style" }
        val amount = strength.takeIf { it.isFinite() }?.coerceIn(0f, 1f) ?: 0f
        if (style == SKETCH || style == CHARCOAL) return sketch(source, width, height, amount, style == CHARCOAL)
        if (style == PIXEL_ART) return pixelArt(source, width, height, amount)
        val radius = if (style in setOf(WATERCOLOR, PASTEL, ANIME)) 2 else 1
        val sigma = when (style) { OIL -> 52f - amount * 22f; WATERCOLOR -> 76f - amount * 24f; PASTEL -> 90f - amount * 28f; ANIME -> 70f - amount * 25f; else -> 64f }
        val smooth = edgeAwareSmooth(source, width, height, radius, sigma)
        val levels = when (style) {
            OIL -> (13 - amount * 7).roundToInt().coerceAtLeast(5)
            WATERCOLOR -> (17 - amount * 6).roundToInt().coerceAtLeast(8)
            ANIME -> (11 - amount * 5).roundToInt().coerceAtLeast(5)
            PASTEL -> (20 - amount * 5).roundToInt().coerceAtLeast(10)
            else -> (18 - amount * 7).roundToInt().coerceAtLeast(8)
        }
        val output = IntArray(source.size)
        for (i in source.indices) {
            val original = source[i]
            val filtered = smooth[i]
            val mix = when (style) { OIL -> 0.35f + amount * 0.65f; WATERCOLOR -> 0.48f + amount * 0.48f; else -> 0.30f + amount * 0.65f }
            var r = channel(original, 16) * (1f - mix) + channel(filtered, 16) * mix
            var g = channel(original, 8) * (1f - mix) + channel(filtered, 8) * mix
            var b = channel(original, 0) * (1f - mix) + channel(filtered, 0) * mix
            r = quantize(r, levels); g = quantize(g, levels); b = quantize(b, levels)
            if (style == WATERCOLOR || style == PASTEL) {
                val paper = (((i * 1103515245L + 12345L) ushr 29).toInt() and 7) - 3
                val grain = paper * amount * if (style == WATERCOLOR) 0.9f else 0.45f
                r = (r + grain).coerceIn(0f, 255f); g = (g + grain).coerceIn(0f, 255f); b = (b + grain).coerceIn(0f, 255f)
                if (style == PASTEL) {
                    val lift = amount * 0.12f
                    r = r * (1f - lift) + 255f * lift; g = g * (1f - lift) + 255f * lift; b = b * (1f - lift) + 255f * lift
                }
            } else if (style == OIL) {
                val texture = ((((i % width) * 13 + (i / width) * 7) % 11) - 5) * amount * 0.45f
                r = (r + texture).coerceIn(0f, 255f); g = (g + texture).coerceIn(0f, 255f); b = (b + texture).coerceIn(0f, 255f)
            } else if (style == ANIME) {
                val edge = edgeMagnitude(source, width, height, i % width, i / width) / 255f
                val ink = (edge * amount * 1.65f).coerceIn(0f, 0.78f)
                r *= 1f - ink; g *= 1f - ink; b *= 1f - ink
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

    private fun sketch(src: IntArray, width: Int, height: Int, amount: Float, charcoal: Boolean): IntArray {
        val gray = IntArray(src.size) { i ->
            val p = src[i]; (channel(p, 16) * 0.299f + channel(p, 8) * 0.587f + channel(p, 0) * 0.114f).roundToInt()
        }
        val out = IntArray(src.size)
        for (y in 0 until height) for (x in 0 until width) {
            fun at(dx: Int, dy: Int) = gray[(y + dy).coerceIn(0, height - 1) * width + (x + dx).coerceIn(0, width - 1)]
            val gx = -at(-1,-1) + at(1,-1) - 2*at(-1,0) + 2*at(1,0) - at(-1,1) + at(1,1)
            val gy = -at(-1,-1) - 2*at(0,-1) - at(1,-1) + at(-1,1) + 2*at(0,1) + at(1,1)
            val edge = (abs(gx) + abs(gy)) / 8f
            val paper = (if (charcoal) 238f else 248f) - gray[y * width + x] * (if (charcoal) 0.28f else 0.18f + 0.18f * amount)
            val grain = if (charcoal) ((((x * 17 + y * 29) % 13) - 6) * amount * 1.8f) else 0f
            val ink = (paper - edge * (if (charcoal) 0.85f else 0.42f + 0.58f * amount) + grain).roundToInt().coerceIn(12, 255)
            val p = src[y * width + x]
            out[y * width + x] = (p and -0x1000000) or (ink shl 16) or (ink shl 8) or ink
        }
        return out
    }

    private fun edgeMagnitude(src: IntArray, width: Int, height: Int, x: Int, y: Int): Float {
        fun lum(dx: Int, dy: Int): Float {
            val p = src[(y + dy).coerceIn(0, height - 1) * width + (x + dx).coerceIn(0, width - 1)]
            return channel(p, 16) * 0.299f + channel(p, 8) * 0.587f + channel(p, 0) * 0.114f
        }
        val gx = -lum(-1,-1) + lum(1,-1) - 2*lum(-1,0) + 2*lum(1,0) - lum(-1,1) + lum(1,1)
        val gy = -lum(-1,-1) - 2*lum(0,-1) - lum(1,-1) + lum(-1,1) + 2*lum(0,1) + lum(1,1)
        return (abs(gx) + abs(gy)) / 8f
    }

    private fun pixelArt(src: IntArray, width: Int, height: Int, amount: Float): IntArray {
        val block = (3 + amount * 10).roundToInt().coerceIn(3, 13)
        val levels = (12 - amount * 7).roundToInt().coerceAtLeast(5)
        val out = IntArray(src.size)
        for (top in 0 until height step block) for (left in 0 until width step block) {
            val right = min(width, left + block); val bottom = min(height, top + block)
            var a = 0L; var r = 0L; var g = 0L; var b = 0L; var count = 0
            for (y in top until bottom) for (x in left until right) {
                val p = src[y * width + x]; a += channel(p, 24); r += channel(p, 16); g += channel(p, 8); b += channel(p, 0); count++
            }
            val color = ((a / count).toInt() shl 24) or
                (quantize((r / count).toFloat(), levels).roundToInt() shl 16) or
                (quantize((g / count).toFloat(), levels).roundToInt() shl 8) or
                quantize((b / count).toFloat(), levels).roundToInt()
            for (y in top until bottom) for (x in left until right) out[y * width + x] = color
        }
        return out
    }

    private fun quantize(value: Float, levels: Int): Float {
        val step = 255f / (levels - 1)
        return (value.coerceIn(0f, 255f) / step).roundToInt() * step
    }
    private fun channel(color: Int, shift: Int) = (color ushr shift) and 0xFF
}
