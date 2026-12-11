package com.luo.apps

/**
 * Conservative guard for full-resolution camera-profile rendering.
 *
 * The decoded ARGB bitmap is the dominant allocation. Reserve two thirds of the
 * app heap for the camera pipeline, Compose, decoder/compressor internals and
 * other live objects; include scanline scratch space and a small fixed margin.
 */
internal fun cameraEmulationFitsMemory(width: Int, height: Int, maxHeapBytes: Long): Boolean {
    if (width <= 0 || height <= 0 || maxHeapBytes <= 0L) return false
    val pixels = width.toLong() * height.toLong()
    if (pixels > Long.MAX_VALUE / 4L) return false
    val bitmapBytes = pixels * 4L
    val scratchBytes = width.toLong() * 16L
    val overheadBytes = 8L * 1024L * 1024L
    if (bitmapBytes > Long.MAX_VALUE - scratchBytes - overheadBytes) return false
    val requiredBytes = bitmapBytes + scratchBytes + overheadBytes
    return requiredBytes <= maxHeapBytes / 3L
}
