package com.luo.apps

/** Returns the next photo index for a wrapping slideshow, or null when no photos exist. */
internal fun galleryNextSlideshowIndex(currentIndex: Int, itemCount: Int): Int? = when {
    itemCount <= 0 -> null
    currentIndex < 0 -> 0
    else -> (currentIndex + 1) % itemCount
}
