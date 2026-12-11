package com.luo.apps

import android.graphics.Bitmap
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * Applies a camera profile to an already-decoded capture.
 *
 * The renderer mutates the supplied bitmap in place and uses only scanline-sized
 * scratch buffers. Call from a worker thread, never from the camera/Compose main thread.
 */
internal object CameraEmulationRenderer {
    fun render(bitmap: Bitmap, profile: CameraEmulationProfile, seed: Long = 0x4C554F43414DL) {
        require(!bitmap.isRecycled) { "Cannot render a recycled bitmap." }
        require(bitmap.config != Bitmap.Config.HARDWARE) { "Hardware bitmaps must be copied to software first." }
        val width = bitmap.width
        val height = bitmap.height
        if (width <= 0 || height <= 0) return

        val above = IntArray(width)
        val center = IntArray(width)
        val below = IntArray(width)
        val output = IntArray(width)
        bitmap.getPixels(center, 0, width, 0, 0, width, 1)
        center.copyInto(above)
        if (height > 1) bitmap.getPixels(below, 0, width, 0, 1, width, 1)
        else center.copyInto(below)

        val maxRadius = sqrt(width.toDouble() * width + height.toDouble() * height).toFloat() * 0.5f
        val safeRadius = max(1f, maxRadius)
        val blur = (profile.softness * 0.28f).coerceIn(0f, 0.28f)

        for (y in 0 until height) {
            if (y > 0) {
                center.copyInto(above)
                below.copyInto(center)
                if (y + 1 < height) bitmap.getPixels(below, 0, width, 0, y + 1, width, 1)
                else center.copyInto(below)
            }
            val ny = (y - (height - 1) / 2f) / safeRadius
            for (x in 0 until width) {
                val source = center[x]
                val base = if (blur > 0f) {
                    mixPixel(source, average4(center[max(0, x - 1)], center[min(width - 1, x + 1)], above[x], below[x]), blur)
                } else source
                val nx = (x - (width - 1) / 2f) / safeRadius
                val distance = (nx * nx + ny * ny).coerceIn(0f, 1f)
                val grain = noise(seed, x, y) * profile.grain * 18f
                output[x] = transformPixel(
                    base, profile.saturation, profile.contrast, profile.warmth,
                    profile.vignette, profile.halation, distance, grain,
                    profile.highlightRollOff
                )
            }
            bitmap.setPixels(output, 0, width, 0, y, width, 1)
        }
    }

    internal fun transformPixel(
        argb: Int,
        saturation: Float,
        contrast: Float,
        warmth: Float,
        vignette: Float,
        halation: Float,
        normalizedDistanceSquared: Float,
        grainNoise: Float,
        highlightRollOff: Float = 0.16f
    ): Int {
        var r = ((argb ushr 16) and 0xFF).toFloat()
        var g = ((argb ushr 8) and 0xFF).toFloat()
        var b = (argb and 0xFF).toFloat()
        val luma = 0.2126f * r + 0.7152f * g + 0.0722f * b

        r = luma + (r - luma) * saturation
        g = luma + (g - luma) * saturation
        b = luma + (b - luma) * saturation

        r = (r - 127.5f) * contrast + 127.5f + warmth * 13f
        g = (g - 127.5f) * contrast + 127.5f + warmth * 3f
        b = (b - 127.5f) * contrast + 127.5f - warmth * 11f

        val highlight = ((luma - 190f) / 65f).coerceIn(0f, 1f)
        val glow = highlight * halation
        r += glow * 18f
        g += glow * 7f

        // A gentle film-like shoulder retains highlight separation instead of clipping
        // every bright channel abruptly at white. Midtones and shadows are untouched.
        val shoulder = highlight * highlight * highlightRollOff.coerceIn(0f, 1f) * 35f
        r -= shoulder
        g -= shoulder
        b -= shoulder

        val edgeShade = (1f - vignette * normalizedDistanceSquared.coerceIn(0f, 1f)).coerceIn(0f, 1f)
        r = r * edgeShade + grainNoise
        g = g * edgeShade + grainNoise
        b = b * edgeShade + grainNoise

        val alpha = argb ushr 24
        return (alpha shl 24) or
            (r.toInt().coerceIn(0, 255) shl 16) or
            (g.toInt().coerceIn(0, 255) shl 8) or
            b.toInt().coerceIn(0, 255)
    }

    private fun average4(a: Int, b: Int, c: Int, d: Int): Int {
        val alpha = (((a ushr 24) and 255) + ((b ushr 24) and 255) + ((c ushr 24) and 255) + ((d ushr 24) and 255)) / 4
        val red = (((a ushr 16) and 255) + ((b ushr 16) and 255) + ((c ushr 16) and 255) + ((d ushr 16) and 255)) / 4
        val green = (((a ushr 8) and 255) + ((b ushr 8) and 255) + ((c ushr 8) and 255) + ((d ushr 8) and 255)) / 4
        val blue = ((a and 255) + (b and 255) + (c and 255) + (d and 255)) / 4
        return (alpha shl 24) or (red shl 16) or (green shl 8) or blue
    }

    private fun mixPixel(a: Int, b: Int, amount: Float): Int {
        val t = amount.coerceIn(0f, 1f)
        fun channel(shift: Int) = ((((a ushr shift) and 255) * (1f - t)) + (((b ushr shift) and 255) * t)).toInt().coerceIn(0, 255)
        return (channel(24) shl 24) or (channel(16) shl 16) or (channel(8) shl 8) or channel(0)
    }

    private fun noise(seed: Long, x: Int, y: Int): Float {
        var value = seed xor (x.toLong() * -7046029254386353131L) xor (y.toLong() * -4658895280553007687L)
        value = (value xor (value ushr 30)) * -4658895280553007687L
        value = (value xor (value ushr 27)) * -7723592293110705685L
        value = value xor (value ushr 31)
        return (((value ushr 40) and 0xFFFF).toFloat() / 65535f - 0.5f) * 2f
    }
}
