package com.luo.apps

import java.util.Locale

/** Pure category matching for the Gallery filter rail. DATE values are Unix seconds. */
internal fun galleryMatchesCategory(
    filter: String,
    name: String,
    album: String,
    isVideo: Boolean,
    isFavourite: Boolean,
    dateSeconds: Long,
    nowSeconds: Long
): Boolean {
    val searchableLocation = album.lowercase(Locale.ROOT)
    val searchableName = name.lowercase(Locale.ROOT)
    return when (filter) {
        "PHOTOS" -> !isVideo
        "VIDEOS" -> isVideo
        "FAVOURITES" -> isFavourite
        "SCREENSHOTS" -> searchableLocation.contains("screenshot") || searchableName.contains("screenshot")
        "DOWNLOADS" -> searchableLocation.contains("download")
        "RECENT" -> {
            val windowSeconds = 30L * 24L * 60L * 60L
            val cutoff = if (nowSeconds < Long.MIN_VALUE + windowSeconds) Long.MIN_VALUE
                else nowSeconds - windowSeconds
            dateSeconds > 0L && dateSeconds <= nowSeconds && dateSeconds >= cutoff
        }
        else -> true
    }
}
