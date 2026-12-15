package com.luo.apps

/** Returns the next photo index for a wrapping slideshow, or null when no photos exist. */
internal fun galleryNextSlideshowIndex(currentIndex: Int, itemCount: Int): Int? = when {
    itemCount <= 0 -> null
    currentIndex < 0 -> 0
    else -> (currentIndex + 1) % itemCount
}
/** Maps a completed horizontal viewer swipe to its adjacent item. Left advances; right goes back. */
internal fun galleryViewerSwipeNextIndex(currentIndex: Int, itemCount: Int, deltaX: Float): Int? {
    if (itemCount <= 0 || currentIndex !in 0 until itemCount || !deltaX.isFinite() || deltaX == 0f) return null
    val target = if (deltaX < 0f) currentIndex + 1 else currentIndex - 1
    return target.takeIf { it in 0 until itemCount }
}
