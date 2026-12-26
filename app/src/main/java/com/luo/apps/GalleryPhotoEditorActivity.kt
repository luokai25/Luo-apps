package com.luo.apps

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Matrix
import android.media.ExifInterface
import android.graphics.ColorMatrix as AndroidColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.net.Uri
import android.os.Bundle
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.content.ContentValues
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitLongPressOrCancellation
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.gestures.rememberTransformableState
import androidx.compose.foundation.gestures.transformable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Redo
import androidx.compose.material.icons.rounded.RotateRight
import androidx.compose.material.icons.rounded.Undo
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.launch
import java.io.File
import org.json.JSONArray
import org.json.JSONObject
import kotlinx.coroutines.delay

private fun decodeOrientedBitmap(context: android.content.Context, uri: Uri, options: BitmapFactory.Options): Bitmap {
    val decoded = context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, options) }
        ?: throw IllegalStateException("Could not decode the original image")
    val orientation = runCatching {
        context.contentResolver.openInputStream(uri)?.use { stream ->
            ExifInterface(stream).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)
        } ?: ExifInterface.ORIENTATION_NORMAL
    }.getOrDefault(ExifInterface.ORIENTATION_NORMAL)
    val transform = Matrix()
    when (orientation) {
        ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> transform.setScale(-1f, 1f)
        ExifInterface.ORIENTATION_ROTATE_180 -> transform.setRotate(180f)
        ExifInterface.ORIENTATION_FLIP_VERTICAL -> transform.setScale(1f, -1f)
        ExifInterface.ORIENTATION_TRANSPOSE -> { transform.setRotate(90f); transform.postScale(-1f, 1f) }
        ExifInterface.ORIENTATION_ROTATE_90 -> transform.setRotate(90f)
        ExifInterface.ORIENTATION_TRANSVERSE -> { transform.setRotate(270f); transform.postScale(-1f, 1f) }
        ExifInterface.ORIENTATION_ROTATE_270 -> transform.setRotate(270f)
    }
    if (transform.isIdentity) return decoded
    val oriented = Bitmap.createBitmap(decoded, 0, 0, decoded.width, decoded.height, transform, true)
    if (oriented !== decoded) decoded.recycle()
    return oriented
}

private val EditorBackground get() = LuoPalette.background
private val EditorSilver get() = LuoPalette.text
private val EditorMuted get() = LuoPalette.muted

internal data class GalleryAdjustmentLayer(
    val id: String,
    val name: String,
    val visible: Boolean = true,
    val opacity: Float = 1f,
    val exposure: Float = 0f,
    val saturation: Float = 0f,
    val temperature: Float = 0f
)

internal data class EditState(
    val rotation: Float = 0f,
    val filter: Int = 0,
    val exposure: Float = 0f,
    val contrast: Float = 1f,
    val saturation: Float = 1f,
    val temperature: Float = 0f,
    val tint: Float = 0f,
    val cropRatio: Float? = null,
    val cropX: Float = 0.5f,
    val cropY: Float = 0.5f,
    val hueShift: Float = 0f,
    val redHue: Float = 0f, val redSaturation: Float = 0f, val redLuminance: Float = 0f,
    val greenHue: Float = 0f, val greenSaturation: Float = 0f, val greenLuminance: Float = 0f,
    val blueHue: Float = 0f, val blueSaturation: Float = 0f, val blueLuminance: Float = 0f,
    val curveShadows: Float = 0f, val curveMidtones: Float = 0f, val curveHighlights: Float = 0f,
    val maskEnabled: Boolean = false,
    val maskCenterX: Float = 0.5f, val maskCenterY: Float = 0.5f,
    val maskRadius: Float = 0.32f, val maskFeather: Float = 0.22f,
    val maskExposure: Float = 0.25f, val maskSaturation: Float = 0f,
    val layers: List<GalleryAdjustmentLayer> = emptyList()
)

internal fun encodeEditState(state: EditState): String {
    val json = JSONObject()
    json.put("rotation", state.rotation).put("filter", state.filter).put("exposure", state.exposure)
        .put("contrast", state.contrast).put("saturation", state.saturation).put("temperature", state.temperature)
        .put("tint", state.tint).put("cropRatio", state.cropRatio ?: JSONObject.NULL)
        .put("cropX", state.cropX).put("cropY", state.cropY).put("hueShift", state.hueShift)
    json.put("redHue", state.redHue).put("redSaturation", state.redSaturation).put("redLuminance", state.redLuminance)
        .put("greenHue", state.greenHue).put("greenSaturation", state.greenSaturation).put("greenLuminance", state.greenLuminance)
        .put("blueHue", state.blueHue).put("blueSaturation", state.blueSaturation).put("blueLuminance", state.blueLuminance)
    json.put("curveShadows", state.curveShadows).put("curveMidtones", state.curveMidtones).put("curveHighlights", state.curveHighlights)
        .put("maskEnabled", state.maskEnabled).put("maskCenterX", state.maskCenterX).put("maskCenterY", state.maskCenterY)
        .put("maskRadius", state.maskRadius).put("maskFeather", state.maskFeather)
        .put("maskExposure", state.maskExposure).put("maskSaturation", state.maskSaturation)
    val layers = JSONArray()
    state.layers.take(8).forEach { layer ->
        layers.put(JSONObject().put("id", layer.id).put("name", layer.name).put("visible", layer.visible)
            .put("opacity", layer.opacity).put("exposure", layer.exposure)
            .put("saturation", layer.saturation).put("temperature", layer.temperature))
    }
    json.put("layers", layers)
    return json.toString()
}

internal fun decodeEditState(raw: String?): EditState? = runCatching {
    if (raw.isNullOrBlank()) return@runCatching null
    val j = JSONObject(raw)
    val base = EditState()
    val layersJson = j.optJSONArray("layers") ?: JSONArray()
    val layers = (0 until minOf(layersJson.length(), 8)).mapNotNull { index ->
        val item = layersJson.optJSONObject(index) ?: return@mapNotNull null
        val id = item.optString("id").take(80)
        if (id.isBlank()) return@mapNotNull null
        GalleryAdjustmentLayer(id, item.optString("name", "Adjustment layer").take(40),
            item.optBoolean("visible", true), item.optDouble("opacity", 1.0).toFloat().coerceIn(0f, 1f),
            item.optDouble("exposure", 0.0).toFloat().coerceIn(-1f, 1f),
            item.optDouble("saturation", 0.0).toFloat().coerceIn(-1f, 1f),
            item.optDouble("temperature", 0.0).toFloat().coerceIn(-1f, 1f))
    }
    EditState(
        rotation = j.optDouble("rotation", base.rotation.toDouble()).toFloat(),
        filter = j.optInt("filter", base.filter).coerceIn(0, 5),
        exposure = j.optDouble("exposure", 0.0).toFloat().coerceIn(-1f, 1f),
        contrast = j.optDouble("contrast", 1.0).toFloat().coerceIn(0.5f, 1.8f),
        saturation = j.optDouble("saturation", 1.0).toFloat().coerceIn(0f, 2f),
        temperature = j.optDouble("temperature", 0.0).toFloat().coerceIn(-1f, 1f),
        tint = j.optDouble("tint", 0.0).toFloat().coerceIn(-1f, 1f),
        cropRatio = if (j.isNull("cropRatio")) null else j.optDouble("cropRatio").toFloat().takeIf { it in 0.1f..10f },
        cropX = j.optDouble("cropX", 0.5).toFloat().coerceIn(0f, 1f),
        cropY = j.optDouble("cropY", 0.5).toFloat().coerceIn(0f, 1f),
        hueShift = j.optDouble("hueShift", 0.0).toFloat().coerceIn(-180f, 180f),
        redHue = j.optDouble("redHue", 0.0).toFloat().coerceIn(-45f, 45f),
        redSaturation = j.optDouble("redSaturation", 0.0).toFloat().coerceIn(-1f, 1f),
        redLuminance = j.optDouble("redLuminance", 0.0).toFloat().coerceIn(-1f, 1f),
        greenHue = j.optDouble("greenHue", 0.0).toFloat().coerceIn(-45f, 45f),
        greenSaturation = j.optDouble("greenSaturation", 0.0).toFloat().coerceIn(-1f, 1f),
        greenLuminance = j.optDouble("greenLuminance", 0.0).toFloat().coerceIn(-1f, 1f),
        blueHue = j.optDouble("blueHue", 0.0).toFloat().coerceIn(-45f, 45f),
        blueSaturation = j.optDouble("blueSaturation", 0.0).toFloat().coerceIn(-1f, 1f),
        blueLuminance = j.optDouble("blueLuminance", 0.0).toFloat().coerceIn(-1f, 1f),
        curveShadows = j.optDouble("curveShadows", 0.0).toFloat().coerceIn(-1f, 1f),
        curveMidtones = j.optDouble("curveMidtones", 0.0).toFloat().coerceIn(-1f, 1f),
        curveHighlights = j.optDouble("curveHighlights", 0.0).toFloat().coerceIn(-1f, 1f),
        maskEnabled = j.optBoolean("maskEnabled", false),
        maskCenterX = j.optDouble("maskCenterX", 0.5).toFloat().coerceIn(0f, 1f),
        maskCenterY = j.optDouble("maskCenterY", 0.5).toFloat().coerceIn(0f, 1f),
        maskRadius = j.optDouble("maskRadius", 0.32).toFloat().coerceIn(0.05f, 0.9f),
        maskFeather = j.optDouble("maskFeather", 0.22).toFloat().coerceIn(0.01f, 0.8f),
        maskExposure = j.optDouble("maskExposure", 0.25).toFloat().coerceIn(-1f, 1f),
        maskSaturation = j.optDouble("maskSaturation", 0.0).toFloat().coerceIn(-1f, 1f),
        layers = layers
    )
}.getOrNull()

internal fun galleryCurveChannel(value: Float, state: EditState): Float {
    val x = value.coerceIn(0f, 1f)
    val xs = floatArrayOf(0f, 0.25f, 0.5f, 0.75f, 1f)
    val ys = floatArrayOf(
        0f,
        (0.25f + state.curveShadows * 0.18f).coerceIn(0f, 0.5f),
        (0.5f + state.curveMidtones * 0.18f).coerceIn(0.25f, 0.75f),
        (0.75f + state.curveHighlights * 0.18f).coerceIn(0.5f, 1f),
        1f
    ).let { values ->
        for (i in 1 until values.size) values[i] = maxOf(values[i], values[i - 1])
        values
    }
    val segment = (0 until 4).firstOrNull { x <= xs[it + 1] } ?: 3
    val fraction = (x - xs[segment]) / (xs[segment + 1] - xs[segment])
    return (ys[segment] + (ys[segment + 1] - ys[segment]) * fraction).coerceIn(0f, 1f)
}

private data class GalleryHsl(val hue: Float, val saturation: Float, val lightness: Float)

private fun rgbToGalleryHsl(red: Float, green: Float, blue: Float): GalleryHsl {
    val max = maxOf(red, green, blue)
    val min = minOf(red, green, blue)
    val delta = max - min
    val lightness = (max + min) / 2f
    if (delta <= 0.00001f) return GalleryHsl(0f, 0f, lightness)
    val saturation = delta / (1f - kotlin.math.abs(2f * lightness - 1f)).coerceAtLeast(0.00001f)
    val hue = when (max) {
        red -> 60f * (((green - blue) / delta) % 6f)
        green -> 60f * (((blue - red) / delta) + 2f)
        else -> 60f * (((red - green) / delta) + 4f)
    }
    return GalleryHsl((hue + 360f) % 360f, saturation, lightness)
}

private fun galleryHslToRgb(hsl: GalleryHsl): FloatArray {
    val chroma = (1f - kotlin.math.abs(2f * hsl.lightness - 1f)) * hsl.saturation
    val h = ((hsl.hue % 360f) + 360f) % 360f / 60f
    val x = chroma * (1f - kotlin.math.abs(h % 2f - 1f))
    val rgb = when (h.toInt()) {
        0 -> floatArrayOf(chroma, x, 0f)
        1 -> floatArrayOf(x, chroma, 0f)
        2 -> floatArrayOf(0f, chroma, x)
        3 -> floatArrayOf(0f, x, chroma)
        4 -> floatArrayOf(x, 0f, chroma)
        else -> floatArrayOf(chroma, 0f, x)
    }
    val m = hsl.lightness - chroma / 2f
    return floatArrayOf((rgb[0] + m).coerceIn(0f, 1f), (rgb[1] + m).coerceIn(0f, 1f), (rgb[2] + m).coerceIn(0f, 1f))
}

private fun hueWeight(hue: Float, center: Float): Float {
    val delta = kotlin.math.abs(((hue - center + 540f) % 360f) - 180f)
    return (1f - delta / 60f).coerceIn(0f, 1f)
}

internal fun galleryHslAdjust(red: Float, green: Float, blue: Float, state: EditState): FloatArray {
    val hsl = rgbToGalleryHsl(red.coerceIn(0f, 1f), green.coerceIn(0f, 1f), blue.coerceIn(0f, 1f))
    val wr = hueWeight(hsl.hue, 0f)
    val wg = hueWeight(hsl.hue, 120f)
    val wb = hueWeight(hsl.hue, 240f)
    val hue = hsl.hue + state.hueShift + wr * state.redHue + wg * state.greenHue + wb * state.blueHue
    val saturation = (hsl.saturation * (1f + wr * state.redSaturation + wg * state.greenSaturation + wb * state.blueSaturation)).coerceIn(0f, 1f)
    val lightness = (hsl.lightness + (wr * state.redLuminance + wg * state.greenLuminance + wb * state.blueLuminance) * 0.25f).coerceIn(0f, 1f)
    return galleryHslToRgb(GalleryHsl(hue, saturation, lightness))
}

private fun smoothMaskWeight(distance: Float, radius: Float, feather: Float): Float {
    val t = ((distance - radius) / feather.coerceAtLeast(0.001f)).coerceIn(0f, 1f)
    return 1f - t * t * (3f - 2f * t)
}

private fun applyGalleryAdvancedAdjustments(bitmap: Bitmap, state: EditState) {
    val hasHsl = state.hueShift != 0f || state.redHue != 0f || state.redSaturation != 0f || state.redLuminance != 0f ||
        state.greenHue != 0f || state.greenSaturation != 0f || state.greenLuminance != 0f ||
        state.blueHue != 0f || state.blueSaturation != 0f || state.blueLuminance != 0f
    val hasCurves = state.curveShadows != 0f || state.curveMidtones != 0f || state.curveHighlights != 0f
    val visibleLayers = state.layers.filter { it.visible }
    if (!hasHsl && !hasCurves && !state.maskEnabled && visibleLayers.isEmpty()) return
    val curve = if (hasCurves) IntArray(256) { index ->
        (galleryCurveChannel(index / 255f, state) * 255f).toInt().coerceIn(0, 255)
    } else IntArray(256) { it }
    val width = bitmap.width
    val height = bitmap.height
    val row = IntArray(width)
    for (y in 0 until height) {
        bitmap.getPixels(row, 0, width, 0, y, width, 1)
        for (x in 0 until width) {
            val color = row[x]
            var r = android.graphics.Color.red(color) / 255f
            var g = android.graphics.Color.green(color) / 255f
            var b = android.graphics.Color.blue(color) / 255f
            if (hasHsl) {
                val hsl = galleryHslAdjust(r, g, b, state)
                r = hsl[0]; g = hsl[1]; b = hsl[2]
            }
            if (state.maskEnabled) {
                val dx = x.toFloat() / width.coerceAtLeast(1) - state.maskCenterX
                val dy = y.toFloat() / height.coerceAtLeast(1) - state.maskCenterY
                val weight = smoothMaskWeight(kotlin.math.sqrt(dx * dx + dy * dy), state.maskRadius, state.maskFeather)
                val localExposure = Math.pow(2.0, (state.maskExposure * weight).toDouble()).toFloat()
                r = (r * localExposure).coerceIn(0f, 1f)
                g = (g * localExposure).coerceIn(0f, 1f)
                b = (b * localExposure).coerceIn(0f, 1f)
                if (state.maskSaturation != 0f) {
                    val local = rgbToGalleryHsl(r, g, b)
                    val adjusted = galleryHslToRgb(local.copy(saturation = (local.saturation * (1f + state.maskSaturation * weight)).coerceIn(0f, 1f)))
                    r = adjusted[0]; g = adjusted[1]; b = adjusted[2]
                }
            }
            visibleLayers.forEach { layer ->
                val opacity = layer.opacity.coerceIn(0f, 1f)
                val exposure = Math.pow(2.0, layer.exposure.toDouble()).toFloat()
                val beforeR = r; val beforeG = g; val beforeB = b
                val local = rgbToGalleryHsl(r, g, b)
                val adjusted = galleryHslToRgb(local.copy(saturation = (local.saturation * (1f + layer.saturation)).coerceIn(0f, 1f)))
                val targetR = (adjusted[0] * exposure * (1f + layer.temperature * 0.12f)).coerceIn(0f, 1f)
                val targetG = (adjusted[1] * exposure).coerceIn(0f, 1f)
                val targetB = (adjusted[2] * exposure * (1f - layer.temperature * 0.12f)).coerceIn(0f, 1f)
                r = beforeR + (targetR - beforeR) * opacity
                g = beforeG + (targetG - beforeG) * opacity
                b = beforeB + (targetB - beforeB) * opacity
            }
            r = curve[(r * 255f).toInt().coerceIn(0, 255)] / 255f
            g = curve[(g * 255f).toInt().coerceIn(0, 255)] / 255f
            b = curve[(b * 255f).toInt().coerceIn(0, 255)] / 255f
            row[x] = android.graphics.Color.argb(android.graphics.Color.alpha(color),
                (r * 255f).toInt().coerceIn(0, 255), (g * 255f).toInt().coerceIn(0, 255), (b * 255f).toInt().coerceIn(0, 255))
        }
        bitmap.setPixels(row, 0, width, 0, y, width, 1)
    }
}

private fun renderGalleryPreview(source: Bitmap, state: EditState): Bitmap {
    val output = Bitmap.createBitmap(source.width, source.height, Bitmap.Config.ARGB_8888)
    val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
        colorFilter = ColorMatrixColorFilter(AndroidColorMatrix(adjustmentMatrix(state)))
    }
    Canvas(output).drawBitmap(source, 0f, 0f, paint)
    applyGalleryAdvancedAdjustments(output, state)
    return output
}

private fun cropToRatio(source: Bitmap, ratio: Float?, cropX: Float, cropY: Float): Bitmap {
    if (ratio == null || ratio <= 0f) return source
    val sourceRatio = source.width.toFloat() / source.height.toFloat()
    val left: Int
    val top: Int
    val width: Int
    val height: Int
    if (sourceRatio > ratio) {
        height = source.height
        width = (height * ratio).toInt().coerceIn(1, source.width)
        left = ((source.width - width) * cropX.coerceIn(0f, 1f)).toInt()
        top = 0
    } else {
        width = source.width
        height = (width / ratio).toInt().coerceIn(1, source.height)
        left = 0
        top = ((source.height - height) * cropY.coerceIn(0f, 1f)).toInt()
    }
    if (width == source.width && height == source.height) return source
    return Bitmap.createBitmap(source, left, top, width, height)
}

private fun adjustmentMatrix(state: EditState): FloatArray {
    val look = galleryPhotoLook(state.filter)
    val saturation = state.saturation * look.saturationMultiplier
    val red = 0.213f * (1f - saturation)
    val green = 0.715f * (1f - saturation)
    val blue = 0.072f * (1f - saturation)
    val contrast = state.contrast * look.contrastMultiplier
    val offset = 128f * (1f - contrast) + (state.exposure + look.exposureOffset) * 255f
    val temperature = (state.temperature + look.temperatureOffset).coerceIn(-1f, 1f)
    val tint = state.tint.coerceIn(-1f, 1f)
    val redGain = 1f + temperature * 0.12f + tint * 0.035f
    val greenGain = 1f - tint * 0.10f
    val blueGain = 1f - temperature * 0.12f + tint * 0.035f
    return floatArrayOf(
        (red + saturation) * contrast * redGain, green * contrast * redGain, blue * contrast * redGain, 0f, offset + temperature * 28f + tint * 8f,
        red * contrast * greenGain, (green + saturation) * contrast * greenGain, blue * contrast * greenGain, 0f, offset - tint * 20f,
        red * contrast * blueGain, green * contrast * blueGain, (blue + saturation) * contrast * blueGain, 0f, offset - temperature * 28f + tint * 8f,
        0f, 0f, 0f, 1f, 0f
    )
}

class GalleryPhotoEditorActivity : ComponentActivity() {
    companion object { const val EXTRA_RECIPE_JSON = "luo_gallery_recipe_json" }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val source = intent.data
        if (source == null) {
            finish()
            return
        }
        setContent {
            MaterialTheme(colorScheme = darkColorScheme(background = EditorBackground, surface = LuoPalette.surface, primary = EditorSilver)) {
                LuoGlassBackdrop {
                LuoEditorScreen(
                    source = source,
                    initialRecipeJson = intent.getStringExtra(EXTRA_RECIPE_JSON),
                    onBack = { finish() },
                    onSave = { state ->
                        val output = withContext(Dispatchers.IO) {
                            val fullResolution = decodeExportBitmap(source)
                            try { exportEditedImage(fullResolution, state) } finally { fullResolution.recycle() }
                        }
                        val result = android.content.Intent().apply {
                            data = output
                            addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION)
                        }
                        setResult(RESULT_OK, result)
                        finish()
                    }
                )
                }
            }
        }
    }

    private fun decodeExportBitmap(uri: Uri): Bitmap {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        val boundsStream = contentResolver.openInputStream(uri)
            ?: throw IllegalStateException("Could not read the original image")
        boundsStream.use { BitmapFactory.decodeStream(it, null, bounds) }
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) throw IllegalStateException("Invalid original image")
        val memoryBudget = (Runtime.getRuntime().maxMemory() / 8L).coerceIn(12L * 1024L * 1024L, 32L * 1024L * 1024L)
        var sample = 1
        while (true) {
            val width = (bounds.outWidth / sample).coerceAtLeast(1)
            val height = (bounds.outHeight / sample).coerceAtLeast(1)
            val estimatedBytes = width.toLong() * height.toLong() * 4L
            if (maxOf(width, height) <= 4096 && estimatedBytes <= memoryBudget) break
            sample *= 2
        }
        val options = BitmapFactory.Options().apply { inSampleSize = sample; inPreferredConfig = Bitmap.Config.ARGB_8888 }
        return decodeOrientedBitmap(this, uri, options)
    }

    private fun exportEditedImage(source: Bitmap, state: EditState): Uri {
        val rotationMatrix = Matrix().apply { postRotate(state.rotation) }
        val rotated = Bitmap.createBitmap(source, 0, 0, source.width, source.height, rotationMatrix, true)
        val cropped = cropToRatio(rotated, state.cropRatio, state.cropX, state.cropY)
        var outputUri: Uri? = null
        var legacyFile: File? = null
        var rendered: Bitmap? = null
        try {
            val outputBitmap = Bitmap.createBitmap(cropped.width, cropped.height, Bitmap.Config.ARGB_8888)
            rendered = outputBitmap
            val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
                colorFilter = ColorMatrixColorFilter(AndroidColorMatrix(adjustmentMatrix(state)))
            }
            Canvas(outputBitmap).drawBitmap(cropped, 0f, 0f, paint)
            applyGalleryAdvancedAdjustments(outputBitmap, state)
            val outputStream = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val values = ContentValues().apply {
                    put(MediaStore.Images.Media.DISPLAY_NAME, "Luo-Edited-${System.currentTimeMillis()}.jpg")
                    put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
                    put(MediaStore.Images.Media.RELATIVE_PATH, Environment.DIRECTORY_PICTURES + "/Luo Apps")
                    put(MediaStore.Images.Media.IS_PENDING, 1)
                }
                val uri = contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
                    ?: throw IllegalStateException("Could not create the edited image")
                outputUri = uri
                contentResolver.openOutputStream(uri)
                    ?: throw IllegalStateException("Could not open the edited image")
            } else {
                val folder = File(getExternalFilesDir(Environment.DIRECTORY_PICTURES), "Luo Apps").apply { mkdirs() }
                val file = File(folder, "Luo-Edited-${System.currentTimeMillis()}.jpg")
                legacyFile = file
                outputUri = FileProvider.getUriForFile(this, "$packageName.provider", file)
                file.outputStream()
            }
            outputStream.use {
                if (!outputBitmap.compress(Bitmap.CompressFormat.JPEG, 95, it)) throw IllegalStateException("Image compression failed")
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val uri = outputUri ?: throw IllegalStateException("Missing output image")
                val published = contentResolver.update(uri, ContentValues().apply {
                    put(MediaStore.Images.Media.IS_PENDING, 0)
                }, null, null)
                if (published <= 0) throw IllegalStateException("Could not finish saving the edited image")
            }
            return outputUri ?: throw IllegalStateException("Missing output image")
        } catch (failure: Throwable) {
            outputUri?.let { uri -> runCatching { contentResolver.delete(uri, null, null) } }
            runCatching { legacyFile?.delete() }
            throw failure
        } finally {
            rendered?.recycle()
            if (cropped !== rotated) cropped.recycle()
            if (rotated !== source) rotated.recycle()
        }
    }
}

@Composable
private fun LuoEditorScreen(
    source: Uri,
    initialRecipeJson: String?,
    onBack: () -> Unit,
    onSave: suspend (EditState) -> Unit
) {
    var bitmap by remember { mutableStateOf<Bitmap?>(null) }
    var previewBitmap by remember { mutableStateOf<Bitmap?>(null) }
    var edit by remember(source) { mutableStateOf(decodeEditState(initialRecipeJson) ?: EditState()) }
    var selectedHslChannel by remember { mutableStateOf("Red") }
    var selectedLayerId by remember { mutableStateOf<String?>(null) }
    var showRecipeDialog by remember { mutableStateOf(false) }
    var recipeName by remember { mutableStateOf("") }
    var saving by remember { mutableStateOf(false) }
    var compareOriginal by remember { mutableStateOf(false) }
    var gestureActiveParameter by remember { mutableIntStateOf(0) }
    var gestureParameterHint by remember { mutableStateOf<String?>(null) }
    var canvasScale by remember(source) { mutableFloatStateOf(1f) }
    var canvasOffset by remember(source) { mutableStateOf(Offset.Zero) }
    var error by remember { mutableStateOf<String?>(null) }
    val history = remember { mutableStateListOf(EditState()) }
    var historyIndex by remember { mutableIntStateOf(0) }
    val scope = rememberCoroutineScope()
    val context = androidx.compose.ui.platform.LocalContext.current
    val currentEdit by rememberUpdatedState(edit)
    val currentGestureActiveParameter by rememberUpdatedState(gestureActiveParameter)
    val canvasTransformState = rememberTransformableState { zoomChange, panChange, _ ->
        canvasScale = (canvasScale * zoomChange).coerceIn(1f, 5f)
        if (canvasScale > 1f) canvasOffset += panChange else canvasOffset = Offset.Zero
    }

    fun pushEdit(next: EditState) {
        edit = next
        while (history.lastIndex > historyIndex) history.removeAt(history.lastIndex)
        if (history.lastOrNull() != next) history.add(next)
        historyIndex = history.lastIndex
    }

    LaunchedEffect(source, context) {
        bitmap = withContext(Dispatchers.IO) {
            runCatching {
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                context.contentResolver.openInputStream(source)?.use { BitmapFactory.decodeStream(it, null, bounds) }
                if (bounds.outWidth <= 0 || bounds.outHeight <= 0) error("Invalid image")
                val longestSide = maxOf(bounds.outWidth, bounds.outHeight)
                var sample = 1
                while (longestSide / sample > 2048) sample *= 2
                val options = BitmapFactory.Options().apply { inSampleSize = sample }
                decodeOrientedBitmap(context, source, options)
            }.getOrNull()
        }
        if (bitmap == null) error = "This image could not be opened."
    }

    LaunchedEffect(bitmap, edit) {
        val original = bitmap ?: return@LaunchedEffect
        delay(110)
        val next = withContext(Dispatchers.Default) { renderGalleryPreview(original, edit) }
        val previous = previewBitmap
        previewBitmap = next
        delay(120)
        if (previous != null && previous !== original && previous !== next) previous.recycle()
    }

    Column(
        Modifier.fillMaxSize().background(Color.Transparent).statusBarsPadding().navigationBarsPadding()
            .verticalScroll(rememberScrollState()).padding(horizontal = 18.dp)
    ) {
        Row(Modifier.fillMaxWidth().padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) { Icon(Icons.Rounded.ArrowBack, contentDescription = "Back", tint = EditorSilver) }
            Column(Modifier.weight(1f)) {
                Text("PHOTO STUDIO", color = EditorSilver, fontSize = 12.sp, fontWeight = FontWeight.Bold, letterSpacing = 3.sp)
                Text("Edit your moment", color = EditorMuted, fontSize = 11.sp)
            }
            IconButton(onClick = { if (historyIndex > 0) { historyIndex--; edit = history[historyIndex] } }, enabled = historyIndex > 0) {
                Icon(Icons.Rounded.Undo, contentDescription = "Undo", tint = if (historyIndex > 0) EditorSilver else EditorMuted)
            }
            IconButton(onClick = { if (historyIndex < history.lastIndex) { historyIndex++; edit = history[historyIndex] } }, enabled = historyIndex < history.lastIndex) {
                Icon(Icons.Rounded.Redo, contentDescription = "Redo", tint = if (historyIndex < history.lastIndex) EditorSilver else EditorMuted)
            }
        }

        Box(
            Modifier.fillMaxWidth().height(300.dp).clip(RoundedCornerShape(26.dp)).background(LuoThemeColor(Color(0xFF171B22)))
                .transformable(canvasTransformState)
                .pointerInput(edit.cropRatio, bitmap) {
                    if (edit.cropRatio != null && bitmap != null) {
                        detectDragGestures(
                            onDrag = { change, dragAmount ->
                                change.consume()
                                val ratio = edit.cropRatio ?: return@detectDragGestures
                                val sourceAspect = if (edit.rotation % 180f != 0f) {
                                    bitmap!!.height.toFloat() / bitmap!!.width
                                } else {
                                    bitmap!!.width.toFloat() / bitmap!!.height
                                }
                                if (sourceAspect > ratio) {
                                    val cropFraction = ratio / sourceAspect
                                    val travel = (size.width * (1f - cropFraction)).coerceAtLeast(1f)
                                    edit = edit.copy(cropX = (edit.cropX + dragAmount.x / travel).coerceIn(0f, 1f))
                                } else {
                                    val cropFraction = sourceAspect / ratio
                                    val travel = (size.height * (1f - cropFraction)).coerceAtLeast(1f)
                                    edit = edit.copy(cropY = (edit.cropY + dragAmount.y / travel).coerceIn(0f, 1f))
                                }
                            },
                            onDragEnd = { pushEdit(edit) }
                        )
                    }
                }
                .pointerInput(source) {
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false)
                        if (awaitLongPressOrCancellation(down.id) != null) {
                            compareOriginal = true
                            try { waitForUpOrCancellation() } finally { compareOriginal = false }
                        }
                    }
                }
                .pointerInput(canvasScale) {
                    detectTapGestures(onDoubleTap = { canvasScale = 1f; canvasOffset = Offset.Zero })
                }
                .pointerInput(historyIndex, history.lastIndex) {
                    awaitEachGesture {
                        awaitFirstDown(requireUnconsumed = false)
                        var maximumPointers = 1
                        var totalHorizontalTravel = 0f
                        do {
                            val event = awaitPointerEvent()
                            maximumPointers = maxOf(maximumPointers, event.changes.count { it.pressed })
                            event.changes.forEach { change ->
                                if (change.pressed) totalHorizontalTravel += change.position.x - change.previousPosition.x
                            }
                        } while (event.changes.any { it.pressed })
                        if (maximumPointers >= 3 && kotlin.math.abs(totalHorizontalTravel) > 90.dp.toPx()) {
                            if (totalHorizontalTravel < 0f && historyIndex > 0) {
                                historyIndex--
                                edit = history[historyIndex]
                                gestureParameterHint = "Undo"
                            } else if (totalHorizontalTravel > 0f && historyIndex < history.lastIndex) {
                                historyIndex++
                                edit = history[historyIndex]
                                gestureParameterHint = "Redo"
                            }
                        } else if (maximumPointers >= 3) {
                            gestureParameterHint = "Studio controls"
                            scope.launch { delay(900); gestureParameterHint = null }
                        }
                    }
                }
                .pointerInput(source, edit.cropRatio, bitmap != null) {
                    if (currentEdit.cropRatio == null && bitmap != null) {
                        var horizontalGestureTravel = 0f
                        detectDragGestures(
                            onDrag = { change, dragAmount ->
                                change.consume()
                                if (kotlin.math.abs(dragAmount.x) > kotlin.math.abs(dragAmount.y) * 1.2f) {
                                    horizontalGestureTravel += dragAmount.x
                                    if (kotlin.math.abs(horizontalGestureTravel) >= 30.dp.toPx()) {
                                        val direction = if (horizontalGestureTravel < 0f) 1 else -1
                                        gestureActiveParameter = (currentGestureActiveParameter + direction).floorMod(9)
                                        horizontalGestureTravel = 0f
                                        gestureParameterHint = galleryGestureParameterName(gestureActiveParameter)
                                    }
                                } else {
                                    val delta = (-dragAmount.y / size.height.coerceAtLeast(1))
                                    edit = applyGalleryGestureParameter(currentEdit, currentGestureActiveParameter, delta)
                                    gestureParameterHint = "${galleryGestureParameterName(currentGestureActiveParameter)} · ${"%.2f".format(java.util.Locale.US, galleryGestureParameterValue(edit, currentGestureActiveParameter))}"
                                }
                            },
                            onDragEnd = { pushEdit(edit); gestureParameterHint = null },
                            onDragCancel = { gestureParameterHint = null }
                        )
                    }
                },
            contentAlignment = Alignment.Center
        ) {
            val originalImage = bitmap
            val image = if (compareOriginal) originalImage else previewBitmap ?: originalImage
            if (image != null) {
                Image(
                    bitmap = image.asImageBitmap(),
                    contentDescription = "Image being edited",
                    contentScale = ContentScale.Fit,
                    modifier = Modifier.fillMaxSize().padding(12.dp).graphicsLayer {
                        rotationZ = if (compareOriginal) 0f else edit.rotation
                        scaleX = canvasScale
                        scaleY = canvasScale
                        translationX = canvasOffset.x
                        translationY = canvasOffset.y
                    }
                )
                edit.cropRatio?.takeIf { !compareOriginal }?.let { ratio ->
                    Canvas(Modifier.fillMaxSize().padding(12.dp)) {
                        val imageAspect = if (edit.rotation % 180f != 0f) {
                            image.height.toFloat() / image.width
                        } else image.width.toFloat() / image.height
                        val displayedWidth: Float
                        val displayedHeight: Float
                        if (imageAspect > size.width / size.height) {
                            displayedWidth = size.width
                            displayedHeight = size.width / imageAspect
                        } else {
                            displayedHeight = size.height
                            displayedWidth = size.height * imageAspect
                        }
                        val imageLeft = (size.width - displayedWidth) / 2f
                        val imageTop = (size.height - displayedHeight) / 2f
                        val cropWidth: Float
                        val cropHeight: Float
                        val cropLeft: Float
                        val cropTop: Float
                        if (imageAspect > ratio) {
                            cropHeight = displayedHeight
                            cropWidth = cropHeight * ratio
                            cropLeft = imageLeft + (displayedWidth - cropWidth) * edit.cropX
                            cropTop = imageTop
                        } else {
                            cropWidth = displayedWidth
                            cropHeight = cropWidth / ratio
                            cropLeft = imageLeft
                            cropTop = imageTop + (displayedHeight - cropHeight) * edit.cropY
                        }
                        val cropRight = cropLeft + cropWidth
                        val cropBottom = cropTop + cropHeight
                        val shade = Color.Black.copy(alpha = 0.52f)
                        drawRect(shade, Offset(0f, 0f), Size(size.width, cropTop))
                        drawRect(shade, Offset(0f, cropBottom), Size(size.width, size.height - cropBottom))
                        drawRect(shade, Offset(0f, cropTop), Size(cropLeft, cropHeight))
                        drawRect(shade, Offset(cropRight, cropTop), Size(size.width - cropRight, cropHeight))
                        drawRect(Color.White, Offset(cropLeft, cropTop), Size(cropWidth, cropHeight), style = Stroke(2.dp.toPx()))
                    }
                }
            } else if (error != null) Text(error!!, color = EditorMuted)
            else CircularProgressIndicator(color = EditorSilver)
            if (gestureParameterHint != null && !compareOriginal) {
                Text(gestureParameterHint!!, color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.align(Alignment.BottomCenter).padding(12.dp)
                        .background(LuoThemeColor(Color(0xD9151D28)), RoundedCornerShape(18.dp)).padding(horizontal = 12.dp, vertical = 7.dp))
            }
            if (compareOriginal && bitmap != null) {
                Text("ORIGINAL", color = Color.White, fontSize = 10.sp, fontWeight = FontWeight.Bold,
                    modifier = Modifier.align(Alignment.TopEnd).padding(16.dp).background(LuoThemeColor(Color(0xAA090B0F)), RoundedCornerShape(20.dp)).padding(horizontal = 10.dp, vertical = 6.dp))
            }
        }

        Text("Press and hold the preview to compare with the original.", color = EditorMuted, fontSize = 10.sp, modifier = Modifier.padding(top = 8.dp))
        Spacer(Modifier.height(18.dp))
        Text("LOOKS", color = EditorMuted, fontSize = 10.sp, letterSpacing = 2.sp)
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf("Original", "Mono", "Warm", "Cool", "Vivid", "Fade").forEachIndexed { index, name ->
                FilterChip(
                    selected = edit.filter == index,
                    onClick = { pushEdit(edit.copy(filter = index)) },
                    label = { Text(name) }
                )
            }
            IconButton(onClick = { pushEdit(edit.copy(rotation = (edit.rotation + 90f) % 360f)) }) {
                Icon(Icons.Rounded.RotateRight, contentDescription = "Rotate image", tint = EditorSilver)
            }
        }

        Spacer(Modifier.height(16.dp))
        Text("CROP & FRAME", color = EditorMuted, fontSize = 10.sp, letterSpacing = 2.sp)
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(7.dp)) {
            listOf<Pair<String, Float?>>("Original" to null, "1:1" to 1f, "4:5" to 0.8f, "3:4" to 0.75f, "2:3" to (2f / 3f), "9:16" to (9f / 16f), "4:3" to (4f / 3f), "3:2" to 1.5f, "16:9" to (16f / 9f)).forEach { (label, ratio) ->
                FilterChip(
                    selected = edit.cropRatio == ratio,
                    onClick = { pushEdit(edit.copy(cropRatio = ratio, cropX = 0.5f, cropY = 0.5f)) },
                    label = { Text(label) }
                )
            }
        }
        Text("Crop is applied to the exported image.", color = EditorMuted, fontSize = 10.sp, modifier = Modifier.padding(top = 3.dp))
        if (edit.cropRatio != null) {
            Text("FRAME POSITION", color = EditorMuted, fontSize = 10.sp, letterSpacing = 2.sp, modifier = Modifier.padding(top = 12.dp))
            val currentBitmap = bitmap
            val rotatedAspect = currentBitmap?.let {
                if (edit.rotation % 180f != 0f) it.height.toFloat() / it.width else it.width.toFloat() / it.height
            }
            if (rotatedAspect != null && rotatedAspect > edit.cropRatio!!) {
                AdjustmentSlider("Horizontal", edit.cropX, 0f, 1f, "0.50", { edit = edit.copy(cropX = it) }, { pushEdit(edit) })
            } else {
                AdjustmentSlider("Vertical", edit.cropY, 0f, 1f, "0.50", { edit = edit.copy(cropY = it) }, { pushEdit(edit) })
            }
        }

        Spacer(Modifier.height(12.dp))
        Text("LIGHT & COLOR", color = EditorMuted, fontSize = 10.sp, letterSpacing = 2.sp)
        AdjustmentSlider("Exposure", edit.exposure, -1f, 1f, "0.00", { edit = edit.copy(exposure = it) }, { pushEdit(edit) })
        AdjustmentSlider("Contrast", edit.contrast, 0.5f, 1.8f, "1.00", { edit = edit.copy(contrast = it) }, { pushEdit(edit) })
        AdjustmentSlider("Saturation", edit.saturation, 0f, 2f, "1.00", { edit = edit.copy(saturation = it) }, { pushEdit(edit) })
        AdjustmentSlider("Temperature", edit.temperature, -1f, 1f, "0.00", { edit = edit.copy(temperature = it) }, { pushEdit(edit) })
        AdjustmentSlider("Tint", edit.tint, -1f, 1f, "0.00", { edit = edit.copy(tint = it) }, { pushEdit(edit) })

        Spacer(Modifier.height(18.dp))
        Text("HSL COLOR MIXER", color = EditorMuted, fontSize = 10.sp, letterSpacing = 2.sp)
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.padding(top = 6.dp)) {
            listOf("Red", "Green", "Blue").forEach { channel ->
                FilterChip(selected = selectedHslChannel == channel, onClick = { selectedHslChannel = channel }, label = { Text(channel) })
            }
        }
        val channelHue = when (selectedHslChannel) { "Red" -> edit.redHue; "Green" -> edit.greenHue; else -> edit.blueHue }
        val channelSat = when (selectedHslChannel) { "Red" -> edit.redSaturation; "Green" -> edit.greenSaturation; else -> edit.blueSaturation }
        val channelLum = when (selectedHslChannel) { "Red" -> edit.redLuminance; "Green" -> edit.greenLuminance; else -> edit.blueLuminance }
        AdjustmentSlider("Hue", channelHue, -45f, 45f, "0.00", { value ->
            edit = when (selectedHslChannel) { "Red" -> edit.copy(redHue = value); "Green" -> edit.copy(greenHue = value); else -> edit.copy(blueHue = value) }
        }, { pushEdit(edit) })
        AdjustmentSlider("Saturation", channelSat, -1f, 1f, "0.00", { value ->
            edit = when (selectedHslChannel) { "Red" -> edit.copy(redSaturation = value); "Green" -> edit.copy(greenSaturation = value); else -> edit.copy(blueSaturation = value) }
        }, { pushEdit(edit) })
        AdjustmentSlider("Luminance", channelLum, -1f, 1f, "0.00", { value ->
            edit = when (selectedHslChannel) { "Red" -> edit.copy(redLuminance = value); "Green" -> edit.copy(greenLuminance = value); else -> edit.copy(blueLuminance = value) }
        }, { pushEdit(edit) })
        AdjustmentSlider("Global hue", edit.hueShift, -180f, 180f, "0.00", { edit = edit.copy(hueShift = it) }, { pushEdit(edit) })

        Spacer(Modifier.height(16.dp))
        Text("TONE CURVES", color = EditorMuted, fontSize = 10.sp, letterSpacing = 2.sp)
        Text("Four-point RGB master curve with editable shadow, midtone and highlight anchors.", color = EditorMuted, fontSize = 10.sp)
        AdjustmentSlider("Shadows", edit.curveShadows, -1f, 1f, "0.00", { edit = edit.copy(curveShadows = it) }, { pushEdit(edit) })
        AdjustmentSlider("Midtones", edit.curveMidtones, -1f, 1f, "0.00", { edit = edit.copy(curveMidtones = it) }, { pushEdit(edit) })
        AdjustmentSlider("Highlights", edit.curveHighlights, -1f, 1f, "0.00", { edit = edit.copy(curveHighlights = it) }, { pushEdit(edit) })

        Spacer(Modifier.height(16.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("RADIAL MASK", color = EditorMuted, fontSize = 10.sp, letterSpacing = 2.sp)
                Text("Feathered local exposure and saturation adjustment.", color = EditorMuted, fontSize = 10.sp)
            }
            Switch(checked = edit.maskEnabled, onCheckedChange = { pushEdit(edit.copy(maskEnabled = it)) })
        }
        if (edit.maskEnabled) {
            AdjustmentSlider("Mask center X", edit.maskCenterX, 0f, 1f, "0.50", { edit = edit.copy(maskCenterX = it) }, { pushEdit(edit) })
            AdjustmentSlider("Mask center Y", edit.maskCenterY, 0f, 1f, "0.50", { edit = edit.copy(maskCenterY = it) }, { pushEdit(edit) })
            AdjustmentSlider("Radius", edit.maskRadius, 0.05f, 0.9f, "0.32", { edit = edit.copy(maskRadius = it) }, { pushEdit(edit) })
            AdjustmentSlider("Feather", edit.maskFeather, 0.01f, 0.8f, "0.22", { edit = edit.copy(maskFeather = it) }, { pushEdit(edit) })
            AdjustmentSlider("Local exposure", edit.maskExposure, -1f, 1f, "0.25", { edit = edit.copy(maskExposure = it) }, { pushEdit(edit) })
            AdjustmentSlider("Local saturation", edit.maskSaturation, -1f, 1f, "0.00", { edit = edit.copy(maskSaturation = it) }, { pushEdit(edit) })
        }

        Spacer(Modifier.height(16.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("ADJUSTMENT LAYERS", color = EditorMuted, fontSize = 10.sp, letterSpacing = 2.sp)
                Text("Independent adjustment passes with visibility and opacity controls.", color = EditorMuted, fontSize = 10.sp)
            }
            TextButton(onClick = {
                if (edit.layers.size < 8) {
                    val layer = GalleryAdjustmentLayer(java.util.UUID.randomUUID().toString(), "Adjustment " + (edit.layers.size + 1))
                    pushEdit(edit.copy(layers = edit.layers + layer))
                    selectedLayerId = layer.id
                }
            }, enabled = edit.layers.size < 8) { Text("Add layer") }
        }
        edit.layers.forEach { layer ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Checkbox(checked = layer.visible, onCheckedChange = { checked ->
                    pushEdit(edit.copy(layers = edit.layers.map { if (it.id == layer.id) it.copy(visible = checked) else it }))
                })
                TextButton(onClick = { selectedLayerId = layer.id }, modifier = Modifier.weight(1f)) {
                    Text(layer.name + if (selectedLayerId == layer.id) " · selected" else "", color = EditorSilver)
                }
                IconButton(onClick = {
                    pushEdit(edit.copy(layers = edit.layers.filterNot { it.id == layer.id }))
                    if (selectedLayerId == layer.id) selectedLayerId = null
                }) { Icon(Icons.Rounded.DeleteOutline, "Delete layer", tint = EditorMuted) }
            }
        }
        edit.layers.firstOrNull { it.id == selectedLayerId }?.let { layer ->
            AdjustmentSlider("Layer opacity", layer.opacity, 0f, 1f, "1.00", { value ->
                edit = edit.copy(layers = edit.layers.map { if (it.id == layer.id) it.copy(opacity = value) else it })
            }, { pushEdit(edit) })
            AdjustmentSlider("Layer exposure", layer.exposure, -1f, 1f, "0.00", { value ->
                edit = edit.copy(layers = edit.layers.map { if (it.id == layer.id) it.copy(exposure = value) else it })
            }, { pushEdit(edit) })
            AdjustmentSlider("Layer saturation", layer.saturation, -1f, 1f, "0.00", { value ->
                edit = edit.copy(layers = edit.layers.map { if (it.id == layer.id) it.copy(saturation = value) else it })
            }, { pushEdit(edit) })
            AdjustmentSlider("Layer temperature", layer.temperature, -1f, 1f, "0.00", { value ->
                edit = edit.copy(layers = edit.layers.map { if (it.id == layer.id) it.copy(temperature = value) else it })
            }, { pushEdit(edit) })
        }

        TextButton(onClick = { showRecipeDialog = true }, modifier = Modifier.align(Alignment.End)) {
            Icon(Icons.Rounded.BookmarkAdd, null)
            Spacer(Modifier.width(5.dp))
            Text("Save recipe", color = EditorSilver)
        }
        TextButton(
            onClick = { pushEdit(EditState()) },
            modifier = Modifier.align(Alignment.End)
        ) { Text("Reset all adjustments", color = EditorMuted) }

        Text("Save Copy keeps the original untouched. A fresh JPEG is rendered without copying the source EXIF block, removing embedded GPS and camera metadata from this export.", color = EditorMuted, fontSize = 10.sp, lineHeight = 15.sp, modifier = Modifier.padding(vertical = 8.dp))

        Button(
            onClick = {
                val image = bitmap ?: return@Button
                saving = true
                error = null
                scope.launch {
                    runCatching { onSave(edit) }
                        .onFailure { error = "Could not save this edit. Please try again." }
                    saving = false
                }
            },
            enabled = bitmap != null && !saving,
            modifier = Modifier.fillMaxWidth().height(54.dp),
            shape = RoundedCornerShape(18.dp),
            colors = ButtonDefaults.buttonColors(containerColor = EditorSilver, contentColor = EditorBackground)
        ) {
            if (saving) CircularProgressIndicator(Modifier.size(19.dp), strokeWidth = 2.dp, color = EditorBackground)
            else {
                Icon(Icons.Rounded.Check, contentDescription = null)
                Spacer(Modifier.width(8.dp))
                Text("Save edited image", fontWeight = FontWeight.SemiBold)
            }
        }
        if (error != null) Text(error!!, color = LuoThemeColor(Color(0xFFFFB4AB)), fontSize = 12.sp, modifier = Modifier.padding(top = 8.dp))
        Spacer(Modifier.height(18.dp))
    }
    if (showRecipeDialog) {
        AlertDialog(
            onDismissRequest = { showRecipeDialog = false },
            title = { Text("Save editing recipe") },
            text = { OutlinedTextField(value = recipeName, onValueChange = { recipeName = it.take(40) }, singleLine = true, placeholder = { Text("Recipe name") }) },
            confirmButton = {
                TextButton(onClick = {
                    val clean = recipeName.trim()
                    if (clean.isNotBlank()) {
                        val prefs = context.getSharedPreferences("luo_gallery_recipes", android.content.Context.MODE_PRIVATE)
                        val recipes = runCatching { JSONObject(prefs.getString("recipes", "{}").orEmpty()) }.getOrDefault(JSONObject())
                        recipes.put(clean, encodeEditState(edit))
                        prefs.edit().putString("recipes", recipes.toString()).apply()
                        recipeName = ""
                        showRecipeDialog = false
                        error = "Recipe saved. It can now be applied to another photo from Gallery Studio."
                    }
                }) { Text("Save") }
            },
            dismissButton = { TextButton(onClick = { showRecipeDialog = false }) { Text("Cancel") } }
        )
    }
}

@Composable
private fun AdjustmentSlider(
    label: String,
    value: Float,
    minimum: Float,
    maximum: Float,
    defaultLabel: String,
    onValueChange: (Float) -> Unit,
    onValueChangeFinished: () -> Unit
) {
    Column(Modifier.fillMaxWidth().padding(top = 10.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(label, color = EditorSilver, fontSize = 12.sp, modifier = Modifier.weight(1f))
            Text(if (kotlin.math.abs(value - defaultLabel.toFloat()) < 0.005f) defaultLabel else "%.2f".format(value), color = EditorMuted, fontSize = 11.sp)
        }
        Slider(
            value = value.coerceIn(minimum, maximum),
            onValueChange = onValueChange,
            onValueChangeFinished = onValueChangeFinished,
            valueRange = minimum..maximum
        )
    }
}
