package com.luo.apps

internal data class GalleryPhotoLook(
    val saturationMultiplier: Float = 1f,
    val contrastMultiplier: Float = 1f,
    val exposureOffset: Float = 0f,
    val temperatureOffset: Float = 0f
)

/** Compact, deterministic look presets shared by preview and export rendering. */
internal fun galleryPhotoLook(filter: Int): GalleryPhotoLook = when (filter) {
    1 -> GalleryPhotoLook(saturationMultiplier = 0f)
    2 -> GalleryPhotoLook(temperatureOffset = 0.35f)
    3 -> GalleryPhotoLook(temperatureOffset = -0.35f)
    4 -> GalleryPhotoLook(saturationMultiplier = 1.25f, contrastMultiplier = 1.08f)
    5 -> GalleryPhotoLook(saturationMultiplier = 0.85f, contrastMultiplier = 0.82f, exposureOffset = 0.06f)
    else -> GalleryPhotoLook()
}
