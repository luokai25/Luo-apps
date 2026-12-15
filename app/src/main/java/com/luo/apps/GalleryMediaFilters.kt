package com.luo.apps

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
    val searchableLocation = album.lowercase()
    val searchableName = name.lowercase()
    return when (filter) {
        "PHOTOS" -> !isVideo
        "VIDEOS" -> isVideo
        "FAVOURITES" -> isFavourite
        "SCREENSHOTS" -> searchableLocation.contains("screenshot") || searchableName.contains("screenshot")
        "DOWNLOADS" -> searchableLocation.contains("download")
        "RECENT" -> dateSeconds > 0L && dateSeconds >= nowSeconds - 30L * 24L * 60L * 60L
        else -> true
    }
}
