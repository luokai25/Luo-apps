package com.luo.apps

import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.io.IOException
import java.util.Base64

internal data class LuoPaintProjectPoint(val x: Float, val y: Float)
internal data class LuoPaintProjectStroke(val colorArgb: Int, val width: Float, val isEraser: Boolean, val brushPreset: String, val points: List<LuoPaintProjectPoint>)
internal data class LuoPaintProjectLayer(val title: String, val visible: Boolean, val strokes: List<LuoPaintProjectStroke>, val opacity: Float = 1f)
internal data class LuoPaintProject(
    val canvasWidth: Int,
    val canvasHeight: Int,
    val layers: List<LuoPaintProjectLayer>,
    val activeLayer: Int = 0,
    val brushSize: Float = 8f,
    val opacity: Float = 1f,
    val selectedColorArgb: Int = 0xFFF5F8FF.toInt(),
    val brushPreset: String = "Ink",
    val eraser: Boolean = false,
    val baseImagePngBase64: String? = null,
    val sourceImagePngBase64: String? = null,
    val strokeStabilizer: Float = 0.35f
)

/** Versioned, bounded JSON format. Uses explicit fields, never object deserialization. */
internal object LuoPaintProjectStore {
    const val MAX_PROJECT_BYTES = 20 * 1024 * 1024
    private const val FORMAT = "LuoPaint"
    private const val VERSION = 5
    private const val MAX_LAYERS = 100
    private const val MAX_STROKES = 50_000
    private const val MAX_POINTS_PER_STROKE = 5_000
    private const val MAX_TOTAL_POINTS = 250_000
    private val presets = setOf("Pencil", "Ink", "Marker", "Airbrush")

    fun encode(project: LuoPaintProject): ByteArray {
        validate(project)
        val root = JSONObject()
            .put("format", FORMAT)
            .put("version", VERSION)
            .put("canvas", JSONObject().put("width", project.canvasWidth).put("height", project.canvasHeight))
            .put("settings", JSONObject()
                .put("activeLayer", project.activeLayer)
                .put("brushSize", project.brushSize.toDouble())
                .put("opacity", project.opacity.toDouble())
                .put("selectedColorArgb", project.selectedColorArgb)
                .put("brushPreset", project.brushPreset)
                .put("eraser", project.eraser)
                .put("strokeStabilizer", project.strokeStabilizer.toDouble()))
        val layerArray = JSONArray()
        project.layers.forEach { layer ->
            val strokes = JSONArray()
            layer.strokes.forEach { stroke ->
                val points = JSONArray()
                stroke.points.forEach { points.put(JSONArray().put(it.x.toDouble()).put(it.y.toDouble())) }
                strokes.put(JSONObject().put("colorArgb", stroke.colorArgb).put("width", stroke.width.toDouble())
                    .put("eraser", stroke.isEraser).put("brush", stroke.brushPreset).put("points", points))
            }
            layerArray.put(JSONObject().put("name", layer.title).put("visible", layer.visible).put("opacity", layer.opacity.toDouble()).put("strokes", strokes))
        }
        project.baseImagePngBase64?.let { root.put("rasterBase64", it) }
        project.sourceImagePngBase64?.let { root.put("sourceRasterBase64", it) }
        val bytes = root.put("layers", layerArray).toString().toByteArray(Charsets.UTF_8)
        if (bytes.size > MAX_PROJECT_BYTES) throw IOException("Project exceeds 20 MB")
        return bytes
    }

    fun decode(bytes: ByteArray): LuoPaintProject {
        if (bytes.isEmpty() || bytes.size > MAX_PROJECT_BYTES) throw IOException("Invalid project size")
        try {
            val root = JSONObject(String(bytes, Charsets.UTF_8))
            if (requiredString(root, "format") != FORMAT) throw IOException("Unsupported project format")
            val version = requiredInt(root, "version")
            if (version !in 1..VERSION) throw IOException("Unsupported project version")
            val canvas = root.optJSONObject("canvas") ?: throw IOException("Canvas is missing")
            val array = root.optJSONArray("layers") ?: throw IOException("Layers are missing")
            if (array.length() !in 1..MAX_LAYERS) throw IOException("Invalid layer count")
            var strokeCount = 0
            var pointCount = 0
            val layers = (0 until array.length()).map { li ->
                val item = array.optJSONObject(li) ?: throw IOException("Invalid layer")
                val name = requiredString(item, "name")
                if (name.isBlank() || name.length > 48) throw IOException("Invalid layer name")
                val strokeArray = item.optJSONArray("strokes") ?: throw IOException("Missing strokes")
                strokeCount += strokeArray.length()
                if (strokeCount > MAX_STROKES) throw IOException("Too many strokes")
                val strokes = (0 until strokeArray.length()).map { si ->
                    val s = strokeArray.optJSONObject(si) ?: throw IOException("Invalid stroke")
                    val width = requiredNumber(s, "width").toFloat()
                    val brush = s.optString("brush", "")
                    if (!width.isFinite() || width !in 0.1f..256f || brush !in presets) throw IOException("Invalid brush")
                    val pts = s.optJSONArray("points") ?: throw IOException("Missing points")
                    if (pts.length() !in 1..MAX_POINTS_PER_STROKE) throw IOException("Invalid point count")
                    pointCount += pts.length()
                    if (pointCount > MAX_TOTAL_POINTS) throw IOException("Too many points")
                    val points = (0 until pts.length()).map { pi ->
                        val pair = pts.optJSONArray(pi) ?: throw IOException("Invalid point")
                        if (pair.length() != 2) throw IOException("Invalid point pair")
                        val x = requiredNumber(pair, 0).toFloat()
                        val y = requiredNumber(pair, 1).toFloat()
                        if (!x.isFinite() || !y.isFinite() || x !in -32768f..32768f || y !in -32768f..32768f) throw IOException("Point outside bounds")
                        LuoPaintProjectPoint(x, y)
                    }
                    LuoPaintProjectStroke(requiredInt(s, "colorArgb"), width, requiredBoolean(s, "eraser"), brush, points)
                }
                val layerOpacity = if (item.has("opacity")) requiredNumber(item, "opacity").toFloat() else 1f
                LuoPaintProjectLayer(name, requiredBoolean(item, "visible"), strokes, layerOpacity)
            }
            val settings = root.optJSONObject("settings")
            val project = if (version == 1) {
                LuoPaintProject(requiredInt(canvas, "width"), requiredInt(canvas, "height"), layers)
            } else {
                val savedSettings = settings ?: throw IOException("Project settings are missing")
                LuoPaintProject(
                    requiredInt(canvas, "width"), requiredInt(canvas, "height"), layers,
                    requiredInt(savedSettings, "activeLayer"),
                    requiredNumber(savedSettings, "brushSize").toFloat(),
                    requiredNumber(savedSettings, "opacity").toFloat(),
                    requiredInt(savedSettings, "selectedColorArgb"),
                    requiredString(savedSettings, "brushPreset"),
                    requiredBoolean(savedSettings, "eraser"),
                    if (version >= 3) root.optString("rasterBase64", "").takeIf { it.isNotEmpty() } else null,
                    if (version >= 3) root.optString("sourceRasterBase64", "").takeIf { it.isNotEmpty() } else null,
                    if (version >= 5) requiredNumber(savedSettings, "strokeStabilizer").toFloat() else 0.35f
                )
            }
            return project.also(::validate)
        } catch (e: IOException) {
            throw e
        } catch (e: JSONException) {
            throw IOException("Malformed Luo Paint project", e)
        } catch (e: RuntimeException) {
            throw IOException("Malformed Luo Paint project", e)
        }
    }

    private fun requiredNumber(array: JSONArray, index: Int): Double {
        val value = array.opt(index)
        val number = value as? Number ?: throw IOException("Missing or invalid point coordinate")
        return number.toDouble().takeIf { it.isFinite() } ?: throw IOException("Invalid point coordinate")
    }

    private fun requiredString(obj: JSONObject, key: String): String {
        val value = obj.opt(key)
        return value as? String ?: throw IOException("Missing or invalid $key")
    }

    private fun requiredBoolean(obj: JSONObject, key: String): Boolean {
        val value = obj.opt(key)
        return value as? Boolean ?: throw IOException("Missing or invalid $key")
    }

    private fun requiredNumber(obj: JSONObject, key: String): Double {
        val value = obj.opt(key)
        val number = value as? Number ?: throw IOException("Missing or invalid $key")
        return number.toDouble().takeIf { it.isFinite() } ?: throw IOException("Invalid $key")
    }

    private fun requiredInt(obj: JSONObject, key: String): Int {
        val number = requiredNumber(obj, key)
        if (number % 1.0 != 0.0 || number < Int.MIN_VALUE || number > Int.MAX_VALUE) {
            throw IOException("Invalid $key")
        }
        return number.toInt()
    }

    private fun validate(project: LuoPaintProject) {
        if (project.canvasWidth !in 1..16_384 || project.canvasHeight !in 1..16_384) throw IOException("Invalid canvas dimensions")
        if (project.layers.size !in 1..MAX_LAYERS) throw IOException("Invalid layer count")
        if (project.activeLayer !in project.layers.indices) throw IOException("Invalid active layer")
        if (!project.brushSize.isFinite() || project.brushSize !in 1f..64f) throw IOException("Invalid brush size")
        if (!project.opacity.isFinite() || project.opacity !in 0.05f..1f) throw IOException("Invalid opacity")
        if (project.brushPreset !in presets) throw IOException("Invalid brush preset")
        if (!project.strokeStabilizer.isFinite() || project.strokeStabilizer !in 0f..0.9f) throw IOException("Invalid stroke stabilizer")
        var embeddedRasterBytes = 0L
        listOfNotNull(project.baseImagePngBase64, project.sourceImagePngBase64).forEach { encoded ->
            if (encoded.isBlank() || encoded.length > 16_000_000) throw IOException("Embedded painting image is too large")
            val decoded = try { Base64.getDecoder().decode(encoded) } catch (_: IllegalArgumentException) { throw IOException("Invalid embedded painting image") }
            if (decoded.size < 8 || !decoded.copyOfRange(0, 8).contentEquals(byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A))) {
                throw IOException("Embedded artwork is not a valid PNG")
            }
            embeddedRasterBytes += decoded.size
            if (embeddedRasterBytes > 12L * 1024 * 1024) throw IOException("Combined embedded artwork exceeds 12 MB")
        }
        var strokes = 0
        var points = 0
        project.layers.forEach { layer ->
            if (layer.title.isBlank() || layer.title.length > 48) throw IOException("Invalid layer name")
            if (!layer.opacity.isFinite() || layer.opacity !in 0f..1f) throw IOException("Invalid layer opacity")
            strokes += layer.strokes.size
            if (strokes > MAX_STROKES) throw IOException("Too many strokes")
            layer.strokes.forEach { stroke ->
                if (!stroke.width.isFinite() || stroke.width !in 0.1f..256f || stroke.brushPreset !in presets) throw IOException("Invalid brush")
                if (stroke.points.isEmpty() || stroke.points.size > MAX_POINTS_PER_STROKE) throw IOException("Invalid point count")
                points += stroke.points.size
                if (points > MAX_TOTAL_POINTS) throw IOException("Too many points")
                stroke.points.forEach { point ->
                    if (!point.x.isFinite() || !point.y.isFinite() || point.x !in -32768f..32768f || point.y !in -32768f..32768f) throw IOException("Point outside bounds")
                }
            }
        }
    }
}
