package com.luo.apps

internal data class LuoConversionBitmapDecodePlan(
    val sampleSize: Int,
    val width: Int,
    val height: Int
) {
    val pixels: Long get() = width.toLong() * height.toLong()
}

/**
 * Calculates a power-of-two BitmapFactory sample size without overflowing pixel arithmetic.
 * Returns null rather than decoding above either configured working bound.
 */
internal fun calculateLuoConversionBitmapDecodePlan(
    sourceWidth: Int,
    sourceHeight: Int,
    maxEdge: Int = 2600,
    maxPixels: Long = 8_000_000L,
    maxSampleSize: Int = 64
): LuoConversionBitmapDecodePlan? {
    if (sourceWidth <= 0 || sourceHeight <= 0 || maxEdge <= 0 || maxPixels <= 0L || maxSampleSize < 1) return null

    var sample = 1
    while (true) {
        val width = (sourceWidth.toLong() + sample - 1L) / sample
        val height = (sourceHeight.toLong() + sample - 1L) / sample
        val pixels = width * height
        if (width <= maxEdge && height <= maxEdge && pixels <= maxPixels) {
            return LuoConversionBitmapDecodePlan(sample, width.toInt(), height.toInt())
        }
        if (sample > Int.MAX_VALUE / 2) return null
        val nextSample = sample * 2
        if (nextSample > maxSampleSize) return null
        sample = nextSample
    }
}
