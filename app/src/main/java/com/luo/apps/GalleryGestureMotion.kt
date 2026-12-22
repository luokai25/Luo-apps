package com.luo.apps

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

internal enum class GalleryGestureDropTarget { GROUP, FAVORITES, ALBUMS, VAULT, PEOPLE }

internal fun galleryGestureDropTarget(x: Float, y: Float, width: Float, height: Float): GalleryGestureDropTarget? {
    if (!x.isFinite() || !y.isFinite() || !width.isFinite() || !height.isFinite()) return null
    if (width <= 0f || height <= 0f || x < 0f || x >= width || y < height * 0.68f || y > height) return null
    val slot = (x / width * 5f).toInt().coerceIn(0, 4)
    return GalleryGestureDropTarget.values()[slot]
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

internal fun galleryGestureParameterName(index: Int): String = when (index.floorMod(9)) {
    0 -> "Exposure"
    1 -> "Contrast"
    2 -> "Saturation"
    3 -> "Temperature"
    4 -> "Tint"
    5 -> "Hue"
    6 -> "Shadow curve"
    7 -> "Midtone curve"
    else -> "Highlight curve"
}

internal fun galleryGestureParameterValue(state: EditState, index: Int): Float = when (index.floorMod(9)) {
    0 -> state.exposure
    1 -> state.contrast
    2 -> state.saturation
    3 -> state.temperature
    4 -> state.tint
    5 -> state.hueShift
    6 -> state.curveShadows
    7 -> state.curveMidtones
    else -> state.curveHighlights
}

internal fun applyGalleryGestureParameter(state: EditState, index: Int, delta: Float): EditState {
    val d = delta.coerceIn(-0.18f, 0.18f)
    return when (index.floorMod(9)) {
        0 -> state.copy(exposure = (state.exposure + d * 2f).coerceIn(-1f, 1f))
        1 -> state.copy(contrast = (state.contrast + d * 1.3f).coerceIn(0.5f, 1.8f))
        2 -> state.copy(saturation = (state.saturation + d * 2f).coerceIn(0f, 2f))
        3 -> state.copy(temperature = (state.temperature + d * 2f).coerceIn(-1f, 1f))
        4 -> state.copy(tint = (state.tint + d * 2f).coerceIn(-1f, 1f))
        5 -> state.copy(hueShift = (state.hueShift + d * 180f).coerceIn(-180f, 180f))
        6 -> state.copy(curveShadows = (state.curveShadows + d * 2f).coerceIn(-1f, 1f))
        7 -> state.copy(curveMidtones = (state.curveMidtones + d * 2f).coerceIn(-1f, 1f))
        else -> state.copy(curveHighlights = (state.curveHighlights + d * 2f).coerceIn(-1f, 1f))
    }
}

internal fun Int.floorMod(modulus: Int): Int = ((this % modulus) + modulus) % modulus
