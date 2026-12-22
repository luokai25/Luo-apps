package com.luo.apps

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

internal enum class GalleryGestureDropTarget { GROUP, FAVORITES, ALBUMS, VAULT, PEOPLE }

internal fun galleryGestureDropTarget(x: Float, y: Float, width: Float, height: Float): GalleryGestureDropTarget? {
    if (width <= 0f || height <= 0f || y < height * 0.68f) return null
    val slot = (x / width * 5f).toInt().coerceIn(0, 4)
    return GalleryGestureDropTarget.entries[slot]
}

internal fun saveGalleryGesturePersonTag(context: Context, uri: String, name: String) {
    val clean = name.trim().replace(Regex("\\s+"), " ").take(48)
    if (clean.isBlank()) return
    val prefs = context.getSharedPreferences("luo_gallery_people", Context.MODE_PRIVATE)
    val root = runCatching { JSONObject(prefs.getString("tags", "{}").orEmpty()) }.getOrDefault(JSONObject())
    val names = root.optJSONArray(uri) ?: JSONArray()
    val existing = (0 until names.length()).mapNotNull { names.optString(it).takeIf(String::isNotBlank) }
    if (clean !in existing && existing.size < 20) names.put(clean)
    root.put(uri, names)
    prefs.edit().putString("tags", root.toString()).apply()
}
