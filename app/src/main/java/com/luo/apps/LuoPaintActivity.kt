package com.luo.apps

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.media.ExifInterface
import android.graphics.Matrix
import android.content.Intent
import android.graphics.Paint as NativePaint
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ArrowBack
import androidx.compose.material.icons.rounded.AddPhotoAlternate
import androidx.compose.material.icons.rounded.AutoFixHigh
import androidx.compose.material.icons.rounded.Layers
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.Redo
import androidx.compose.material.icons.rounded.SaveAlt
import androidx.compose.material.icons.rounded.Undo
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Brush as ComposeBrush
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.asAndroidPath
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private val PaintInk get() = LuoPalette.background
private val PaintPanel get() = LuoPalette.surface

private data class LuoPaintStroke(val path: Path, val color: Color, val width: Float, val isEraser: Boolean = false, val brushPreset: String = "Ink")
private class LuoPaintLayer(title: String) {
    var title by mutableStateOf(title)
    val strokes = mutableStateListOf<LuoPaintStroke>()
    val redo = mutableListOf<LuoPaintStroke>()
    var visible by mutableStateOf(true)
    var opacity by mutableFloatStateOf(1f)
}

class LuoPaintActivity : ComponentActivity() {
    companion object {
        const val EXTRA_PROJECT_URI = "com.luo.apps.paint.PROJECT_URI"
        const val EXTRA_SOURCE_IMAGE_URI = "com.luo.apps.paint.SOURCE_IMAGE_URI"
    }
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val projectUri = intent.getStringExtra(EXTRA_PROJECT_URI)?.let(Uri::parse)
        val imageUri = intent.getStringExtra(EXTRA_SOURCE_IMAGE_URI)?.let(Uri::parse)
            ?: intent.data.takeUnless { projectUri != null }
        setContent { LuoGlassBackdrop { LuoPaintScreen(onBack = ::finish, initialImageUri = imageUri, initialProjectUri = projectUri) } }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun LuoPaintScreen(onBack: () -> Unit, initialImageUri: Uri? = null, initialProjectUri: Uri? = null) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val scope = rememberCoroutineScope()
    val layers = remember { mutableStateListOf(LuoPaintLayer("Layer 1")) }
    var activeLayer by remember { mutableIntStateOf(0) }
    var showRenameLayer by remember { mutableStateOf(false) }
    var showDeleteLayer by remember { mutableStateOf(false) }
    var renameDraft by remember { mutableStateOf("") }
    var hue by remember { mutableFloatStateOf(215f) }
    var saturation by remember { mutableFloatStateOf(0.92f) }
    var brightness by remember { mutableFloatStateOf(0.96f) }
    var brushSize by remember { mutableFloatStateOf(8f) }
    var opacity by remember { mutableFloatStateOf(1f) }
    var strokeStabilizer by remember { mutableFloatStateOf(0.35f) }
    var hexColorText by remember { mutableStateOf("#FFF5F8FF") }
    var hexColorError by remember { mutableStateOf(false) }
    var eraser by remember { mutableStateOf(false) }
    var brushPreset by remember { mutableStateOf("Ink") }
    var showLayers by remember { mutableStateOf(false) }
    var exportBusy by remember { mutableStateOf(false) }
    var projectMessage by remember { mutableStateOf<String?>(null) }
    var drawingSize by remember { mutableStateOf(IntSize.Zero) }
    var sourcePhotoBitmap by remember { mutableStateOf<Bitmap?>(null) }
    var photoBitmap by remember { mutableStateOf<Bitmap?>(null) }
    var photoStyle by remember { mutableStateOf(LuoPhotoPaintingProcessor.OIL) }
    var photoStrength by remember { mutableFloatStateOf(0.78f) }
    var showPhotoStudio by remember { mutableStateOf(false) }
    var compareOriginal by remember { mutableStateOf(false) }
    var activeToolPanel by remember { mutableStateOf("Brush") }
    var photoBusy by remember { mutableStateOf(false) }
    val selectedColor = Color.hsv(hue, saturation, brightness).copy(alpha = opacity)

    fun importPhoto(uri: Uri) {
        if (photoBusy) return
        photoBusy = true
        scope.launch {
            try {
                val decoded = withContext(Dispatchers.IO) { decodePaintImage(context, uri) }
                sourcePhotoBitmap = decoded
                activeToolPanel = "Photo"
                val converted = withContext(Dispatchers.Default) { stylizePaintBitmap(decoded, photoStyle, photoStrength) }
                photoBitmap = converted
                compareOriginal = false
                showPhotoStudio = true
                projectMessage = "Photo converted to ${photoStyle.lowercase()} painting · refine the style or start drawing"
            } catch (error: Exception) {
                projectMessage = error.message ?: "Could not import this image"
            } finally { photoBusy = false }
        }
    }

    fun applyPhotoStyle() {
        val source = sourcePhotoBitmap ?: return
        if (photoBusy) return
        photoBusy = true
        scope.launch {
            try {
                photoBitmap = withContext(Dispatchers.Default) { stylizePaintBitmap(source, photoStyle, photoStrength) }
                compareOriginal = false
                projectMessage = "${photoStyle} painting applied"
                showPhotoStudio = false
            } catch (error: Exception) {
                projectMessage = error.message ?: "Painting conversion failed"
            } finally { photoBusy = false }
        }
    }

    val photoPickerLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            runCatching { context.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
            importPhoto(uri)
        }
    }

    LaunchedEffect(selectedColor) {
        hexColorText = String.format(java.util.Locale.ROOT, "#%08X", selectedColor.toArgb())
        hexColorError = false
    }
    val exportLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("image/png")) { uri ->
        if (uri != null) {
            exportBusy = true
            val snapshot = layers.map { layer -> Triple(layer.visible, layer.opacity, layer.strokes.toList()) }
            val sourceSize = drawingSize
            val backgroundSnapshot = photoBitmap
            scope.launch {
                try {
                    val result = withContext(Dispatchers.IO) {
                        runCatching {
                            val bitmap = Bitmap.createBitmap(1600, 2200, Bitmap.Config.ARGB_8888)
                            try {
                                val canvas = android.graphics.Canvas(bitmap)
                                canvas.drawColor(android.graphics.Color.WHITE)
                                backgroundSnapshot?.let { drawPaintBitmapFitted(canvas, it, 1600, 2200) }
                                snapshot.forEach { (visible, layerOpacity, strokes) ->
                                    if (visible && layerOpacity > 0f) {
                                        // Keep erasing local to this layer.
                                        val layerBitmap = Bitmap.createBitmap(1600, 2200, Bitmap.Config.ARGB_8888)
                                        try {
                                            val layerCanvas = android.graphics.Canvas(layerBitmap)
                                            if (sourceSize.width > 0 && sourceSize.height > 0) {
                                                val exportScale = minOf(1600f / sourceSize.width, 2200f / sourceSize.height)
                                                val offsetX = (1600f - sourceSize.width * exportScale) / 2f
                                                val offsetY = (2200f - sourceSize.height * exportScale) / 2f
                                                layerCanvas.translate(offsetX, offsetY)
                                                layerCanvas.scale(exportScale, exportScale)
                                            }
                                            strokes.forEach { stroke ->
                                                val paint = NativePaint(NativePaint.ANTI_ALIAS_FLAG).apply {
                                                    color = stroke.color.toArgb()
                                                    style = NativePaint.Style.STROKE
                                                    strokeWidth = stroke.width
                                                    strokeCap = NativePaint.Cap.ROUND
                                                    strokeJoin = NativePaint.Join.ROUND
                                                    if (stroke.isEraser) {
                                                        xfermode = PorterDuffXfermode(PorterDuff.Mode.CLEAR)
                                                    }
                                                }
                                                val nativePath = stroke.path.asAndroidPath()
                                                layerCanvas.drawPath(nativePath, paint)
                                                val bounds = android.graphics.RectF()
                                                nativePath.computeBounds(bounds, true)
                                                if (bounds.width() == 0f && bounds.height() == 0f) {
                                                    paint.style = NativePaint.Style.FILL
                                                    layerCanvas.drawCircle(bounds.centerX(), bounds.centerY(), paint.strokeWidth / 2f, paint)
                                                }
                                            }
                                            val compositePaint = NativePaint(NativePaint.ANTI_ALIAS_FLAG).apply { alpha = (layerOpacity.coerceIn(0f, 1f) * 255f).toInt() }
                                            canvas.drawBitmap(layerBitmap, 0f, 0f, compositePaint)
                                        } finally {
                                            layerBitmap.recycle()
                                        }
                                    }
                                }
                                context.contentResolver.openOutputStream(uri)?.use { output ->
                                    check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, output))
                                } ?: error("Unable to open export destination")
                            } finally {
                                bitmap.recycle()
                            }
                        }
                    }
                    projectMessage = result.fold({ "PNG exported · 1600 × 2200" }, { it.message ?: "Could not export PNG" })
                } finally {
                    exportBusy = false
                }
            }
        }
    }

    val saveProjectLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/vnd.luo.paint+json")
    ) { uri ->
        if (uri != null) {
            exportBusy = true
            val rasterSnapshot = photoBitmap
            val sourceRasterSnapshot = sourcePhotoBitmap
            val snapshot = LuoPaintProject(
                drawingSize.width.coerceAtLeast(1),
                drawingSize.height.coerceAtLeast(1),
                layers.map { layer ->
                    LuoPaintProjectLayer(layer.title, layer.visible, layer.strokes.map { stroke ->
                        val triples = stroke.path.asAndroidPath().approximate(0.5f).asList().chunked(3).filter { it.size == 3 }
                        val points = triples.map { LuoPaintProjectPoint(it[1], it[2]) }
                        val safePoints = if (points.size <= 5_000) points else {
                            val stride = (points.size + 4_998) / 4_999
                            points.filterIndexed { index, _ -> index % stride == 0 }.take(4_999) + points.last()
                        }
                        LuoPaintProjectStroke(stroke.color.toArgb(), stroke.width, stroke.isEraser, stroke.brushPreset, safePoints)
                    }, layer.opacity)
                },
                activeLayer = activeLayer.coerceIn(0, layers.lastIndex),
                brushSize = brushSize,
                opacity = opacity,
                selectedColorArgb = selectedColor.toArgb(),
                brushPreset = brushPreset,
                eraser = eraser,
                strokeStabilizer = strokeStabilizer
            )
            scope.launch {
                try {
                    withContext(Dispatchers.IO) {
                        fun encodeRaster(bitmap: Bitmap?): String? = bitmap?.let {
                            val output = java.io.ByteArrayOutputStream()
                            check(it.compress(Bitmap.CompressFormat.PNG, 100, output)) { "Could not encode raster artwork" }
                            java.util.Base64.getEncoder().encodeToString(output.toByteArray())
                        }
                        val rasterBase64 = encodeRaster(rasterSnapshot)
                        val sourceBase64 = encodeRaster(sourceRasterSnapshot)
                        val completeSnapshot = snapshot.copy(baseImagePngBase64 = rasterBase64, sourceImagePngBase64 = sourceBase64)
                        val bytes = LuoPaintProjectStore.encode(completeSnapshot)
                        context.contentResolver.openOutputStream(uri)?.use { it.write(bytes) }
                            ?: throw java.io.IOException("Unable to open project destination")
                    }
                    projectMessage = "Project saved"
                } catch (error: Exception) {
                    projectMessage = error.message ?: "Could not save project"
                } finally {
                    exportBusy = false
                }
            }
        }
    }
    val openProjectLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            exportBusy = true
            scope.launch {
                try {
                    val project = withContext(Dispatchers.IO) {
                        val bytes = context.contentResolver.openInputStream(uri)?.use { input ->
                            val output = java.io.ByteArrayOutputStream()
                            val buffer = ByteArray(8192)
                            var total = 0
                            while (true) {
                                val count = input.read(buffer)
                                if (count < 0) break
                                total += count
                                if (total > LuoPaintProjectStore.MAX_PROJECT_BYTES) throw java.io.IOException("Project exceeds 20 MB")
                                output.write(buffer, 0, count)
                            }
                            output.toByteArray()
                        } ?: throw java.io.IOException("Unable to read project")
                        LuoPaintProjectStore.decode(bytes)
                    }
                    val targetWidth = drawingSize.width.takeIf { it > 0 } ?: project.canvasWidth
                    val targetHeight = drawingSize.height.takeIf { it > 0 } ?: project.canvasHeight
                    val sx = targetWidth.toFloat() / project.canvasWidth
                    val sy = targetHeight.toFloat() / project.canvasHeight
                    val restored = project.layers.map { saved ->
                        LuoPaintLayer(saved.title).apply {
                            visible = saved.visible
                            opacity = saved.opacity
                            saved.strokes.forEach { item ->
                                val path = Path()
                                item.points.forEachIndexed { index, point ->
                                    val x = point.x * sx
                                    val y = point.y * sy
                                    if (index == 0) path.moveTo(x, y) else path.lineTo(x, y)
                                }
                                strokes.add(LuoPaintStroke(path, Color(item.colorArgb), item.width * ((sx + sy) / 2f), item.isEraser, item.brushPreset))
                            }
                        }
                    }
                    layers.clear()
                    layers.addAll(restored)
                    activeLayer = project.activeLayer.coerceIn(0, layers.lastIndex)
                    brushSize = project.brushSize
                    opacity = project.opacity
                    strokeStabilizer = project.strokeStabilizer
                    brushPreset = project.brushPreset
                    eraser = project.eraser
                    val restoredHsv = FloatArray(3)
                    android.graphics.Color.colorToHSV(project.selectedColorArgb, restoredHsv)
                    hue = restoredHsv[0]
                    saturation = restoredHsv[1]
                    brightness = restoredHsv[2]
                    photoBitmap = project.baseImagePngBase64?.let { encoded ->
                        val rasterBytes = java.util.Base64.getDecoder().decode(encoded)
                        decodeEmbeddedPaintImage(rasterBytes)
                    }
                    sourcePhotoBitmap = project.sourceImagePngBase64?.let { encoded ->
                        val rasterBytes = java.util.Base64.getDecoder().decode(encoded)
                        decodeEmbeddedPaintImage(rasterBytes)
                    } ?: photoBitmap
                    showLayers = false
                    projectMessage = "Project opened"
                } catch (error: Exception) {
                    projectMessage = error.message ?: "Could not open project"
                } finally {
                    exportBusy = false
                }
            }
        }
    }

    LaunchedEffect(initialImageUri) {
        initialImageUri?.let { importPhoto(it) }
    }
    LaunchedEffect(initialProjectUri) {
        val uri = initialProjectUri ?: return@LaunchedEffect
        exportBusy = true
        try {
            val project = withContext(Dispatchers.IO) {
                val bytes = context.contentResolver.openInputStream(uri)?.use { input ->
                    val output = java.io.ByteArrayOutputStream()
                    val buffer = ByteArray(8192)
                    var total = 0
                    while (true) {
                        val count = input.read(buffer)
                        if (count < 0) break
                        total += count
                        if (total > LuoPaintProjectStore.MAX_PROJECT_BYTES) throw java.io.IOException("Project exceeds 20 MB")
                        output.write(buffer, 0, count)
                    }
                    output.toByteArray()
                } ?: throw java.io.IOException("Unable to read project")
                LuoPaintProjectStore.decode(bytes)
            }
            val targetWidth = drawingSize.width.takeIf { it > 0 } ?: project.canvasWidth
            val targetHeight = drawingSize.height.takeIf { it > 0 } ?: project.canvasHeight
            val sx = targetWidth.toFloat() / project.canvasWidth
            val sy = targetHeight.toFloat() / project.canvasHeight
            val restored = project.layers.map { saved ->
                LuoPaintLayer(saved.title).apply {
                    visible = saved.visible
                    opacity = saved.opacity
                    saved.strokes.forEach { item ->
                        val path = Path()
                        item.points.forEachIndexed { index, point ->
                            val x = point.x * sx; val y = point.y * sy
                            if (index == 0) path.moveTo(x, y) else path.lineTo(x, y)
                        }
                        strokes.add(LuoPaintStroke(path, Color(item.colorArgb), item.width * ((sx + sy) / 2f), item.isEraser, item.brushPreset))
                    }
                }
            }
            layers.clear(); layers.addAll(restored)
            activeLayer = project.activeLayer.coerceIn(0, layers.lastIndex)
            brushSize = project.brushSize; opacity = project.opacity; strokeStabilizer = project.strokeStabilizer; brushPreset = project.brushPreset; eraser = project.eraser
            val hsv = FloatArray(3); android.graphics.Color.colorToHSV(project.selectedColorArgb, hsv)
            hue = hsv[0]; saturation = hsv[1]; brightness = hsv[2]
            photoBitmap = project.baseImagePngBase64?.let { encoded ->
                val bytes = java.util.Base64.getDecoder().decode(encoded)
                decodeEmbeddedPaintImage(bytes)
            }
            sourcePhotoBitmap = project.sourceImagePngBase64?.let { encoded ->
                val bytes = java.util.Base64.getDecoder().decode(encoded)
                decodeEmbeddedPaintImage(bytes)
            } ?: photoBitmap
            projectMessage = "Project opened · raster artwork and layers restored"
        } catch (error: Exception) {
            projectMessage = error.message ?: "Could not open project"
        } finally { exportBusy = false }
    }

    MaterialTheme(colorScheme = darkColorScheme(
        background = PaintInk, surface = PaintPanel, primary = LuoPalette.silverHighlight,
        onBackground = LuoPalette.text, onSurface = LuoPalette.text
    )) {
        Scaffold(
            containerColor = Color.Transparent,
            topBar = {
                TopAppBar(
                    title = {
                        Column {
                            Text("Luo Paint", style = MaterialTheme.typography.titleLarge)
                            Text("Digital studio", color = LuoThemeColor(Color(0xFFAEB1B8)), fontSize = 11.sp)
                        }
                    },
                    navigationIcon = {
                        IconButton(onClick = onBack) {
                            Icon(Icons.Rounded.ArrowBack, contentDescription = "Back")
                        }
                    },
                    actions = {
                        IconButton(onClick = { photoPickerLauncher.launch(arrayOf("image/*")) }, enabled = !exportBusy && !photoBusy) {
                            Icon(Icons.Rounded.AddPhotoAlternate, contentDescription = "Import photo from Luo Gallery")
                        }
                        IconButton(onClick = { showPhotoStudio = true }, enabled = sourcePhotoBitmap != null && !photoBusy) {
                            Icon(Icons.Rounded.AutoFixHigh, contentDescription = "Photo to painting studio")
                        }
                        IconButton(onClick = {
                            layers.getOrNull(activeLayer)?.strokes?.lastOrNull()?.let {
                                layers[activeLayer].strokes.removeAt(layers[activeLayer].strokes.lastIndex)
                                layers[activeLayer].redo.add(it)
                            }
                        }) { Icon(Icons.Rounded.Undo, contentDescription = "Undo") }
                        IconButton(onClick = {
                            layers.getOrNull(activeLayer)?.let { layer -> layer.redo.removeLastOrNull()?.let { layer.strokes.add(it) } }
                        }) { Icon(Icons.Rounded.Redo, contentDescription = "Redo") }
                        IconButton(onClick = { showLayers = true }) {
                            Icon(Icons.Rounded.Layers, contentDescription = "Layers")
                        }
                        IconButton(
                            onClick = { openProjectLauncher.launch(arrayOf("application/json", "application/vnd.luo.paint+json", "application/octet-stream")) },
                            enabled = !exportBusy
                        ) {
                            Icon(Icons.Rounded.FolderOpen, contentDescription = "Open project")
                        }
                        IconButton(
                            onClick = { saveProjectLauncher.launch("Luo-Paint-project.luopaint") },
                            enabled = !exportBusy
                        ) {
                            Icon(Icons.Rounded.SaveAlt, contentDescription = "Save project")
                        }
                        IconButton(onClick = { exportLauncher.launch("Luo-Paint-${System.currentTimeMillis()}.png") }, enabled = !exportBusy) {
                            Icon(Icons.Rounded.SaveAlt, contentDescription = "Export PNG")
                        }
                    },
                    colors = TopAppBarDefaults.topAppBarColors(containerColor = PaintInk)
                )
            },
            bottomBar = {
                Column(
                    Modifier.fillMaxWidth().heightIn(max = 340.dp).verticalScroll(rememberScrollState())
                        .background(PaintPanel).navigationBarsPadding().padding(horizontal = 14.dp, vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                        listOf("Brush", "Color", "Layers", "Photo").forEach { panel ->
                            FilterChip(selected = activeToolPanel == panel, onClick = { activeToolPanel = panel }, label = { Text(panel) })
                        }
                    }
                    when (activeToolPanel) {
                        "Brush" -> {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                FilterChip(selected = !eraser, onClick = { eraser = false }, label = { Text("Brush") })
                                FilterChip(selected = eraser, onClick = { eraser = true }, label = { Text("Eraser") })
                                Spacer(Modifier.weight(1f))
                                Box(Modifier.size(24.dp).clip(CircleShape).background(selectedColor).border(1.dp, Color.White, CircleShape))
                            }
                            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                listOf("Pencil", "Ink", "Marker", "Airbrush").forEach { preset ->
                                    FilterChip(selected = brushPreset == preset, onClick = { brushPreset = preset; eraser = false }, label = { Text(preset) })
                                }
                            }
                            Text("Brush size · ${brushSize.toInt()} px", color = LuoThemeColor(Color(0xFFC6C9CF)), style = MaterialTheme.typography.labelSmall)
                            Slider(value = brushSize, onValueChange = { brushSize = it }, valueRange = 1f..64f)
                            Text("Opacity · ${(opacity * 100).toInt()}%", color = LuoThemeColor(Color(0xFFC6C9CF)), style = MaterialTheme.typography.labelSmall)
                            Slider(value = opacity, onValueChange = { opacity = it }, valueRange = 0.05f..1f)
                            Text("Stroke stabilizer · ${(strokeStabilizer * 100).toInt()}%", color = LuoThemeColor(Color(0xFFC6C9CF)), style = MaterialTheme.typography.labelSmall)
                            Slider(value = strokeStabilizer, onValueChange = { strokeStabilizer = it }, valueRange = 0f..0.9f)
                        }
                        "Color" -> {
                            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                OutlinedTextField(value = hexColorText, onValueChange = { if (it.length <= 9) hexColorText = it; hexColorError = false }, modifier = Modifier.weight(1f), singleLine = true, label = { Text("HEX color") }, placeholder = { Text("#RRGGBB / #AARRGGBB") }, isError = hexColorError)
                                Button(onClick = {
                                    val candidate = hexColorText.trim().let { if (it.startsWith("#")) it else "#$it" }
                                    val valid = candidate.matches(Regex("#[0-9a-fA-F]{6}([0-9a-fA-F]{2})?"))
                                    val parsed = if (valid) runCatching { android.graphics.Color.parseColor(candidate) }.getOrNull() else null
                                    if (parsed == null) hexColorError = true else {
                                        val hsv = FloatArray(3); android.graphics.Color.colorToHSV(parsed, hsv)
                                        hue = hsv[0]; saturation = hsv[1]; brightness = hsv[2]
                                        opacity = android.graphics.Color.alpha(parsed) / 255f
                                        eraser = false; hexColorError = false
                                    }
                                }) { Text("Apply") }
                            }
                            if (hexColorError) Text("Enter a valid #RRGGBB or #AARRGGBB color.", color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.labelSmall)
                            Text("Quick palette · tap a color", color = LuoThemeColor(Color(0xFFC6C9CF)), style = MaterialTheme.typography.labelSmall)
                            val presetColors = listOf(
                                LuoThemeColor(Color(0xFF080A0E)), LuoThemeColor(Color(0xFF525866)), LuoThemeColor(Color(0xFF9DA4B0)), LuoThemeColor(Color(0xFFFFFFFF)),
                                LuoThemeColor(Color(0xFF7A1828)), LuoThemeColor(Color(0xFFE53955)), LuoThemeColor(Color(0xFFFF765E)), LuoThemeColor(Color(0xFFFF9B38)),
                                LuoThemeColor(Color(0xFFFFD54F)), LuoThemeColor(Color(0xFFB7D94B)), LuoThemeColor(Color(0xFF36A66A)), LuoThemeColor(Color(0xFF20B7A5)),
                                LuoThemeColor(Color(0xFF36B9D8)), LuoThemeColor(Color(0xFF3478D4)), LuoThemeColor(Color(0xFF4B4BC2)), LuoThemeColor(Color(0xFF8254C8)),
                                LuoThemeColor(Color(0xFFC34FA8)), LuoThemeColor(Color(0xFFF08BAF)), LuoThemeColor(Color(0xFF8B6048))
                            )
                            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                                presetColors.forEach { preset ->
                                    ColorSwatch(preset) {
                                        val hsv = FloatArray(3)
                                        android.graphics.Color.colorToHSV(preset.toArgb(), hsv)
                                        hue = hsv[0]; saturation = hsv[1]; brightness = hsv[2]
                                        opacity = 1f; eraser = false
                                    }
                                }
                            }
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                Text("Full spectrum · hue", color = LuoThemeColor(Color(0xFFC6C9CF)), style = MaterialTheme.typography.labelSmall)
                                Text("${hue.toInt()}°", color = LuoThemeColor(Color(0xFFC6C9CF)), style = MaterialTheme.typography.labelSmall)
                            }
                            Canvas(Modifier.fillMaxWidth().height(22.dp).clip(RoundedCornerShape(11.dp)).pointerInput(Unit) {
                                detectDragGestures(
                                    onDragStart = { hue = (it.x / size.width * 360f).coerceIn(0f, 360f) },
                                    onDrag = { change, _ -> change.consume(); hue = (change.position.x / size.width * 360f).coerceIn(0f, 360f) }
                                )
                            }) {
                                drawRect(brush = ComposeBrush.horizontalGradient(listOf(Color.Red, Color.Yellow, Color.Green, Color.Cyan, Color.Blue, Color.Magenta, Color.Red)))
                                val markerX = size.width * (hue / 360f)
                                drawCircle(Color.White, radius = 8.dp.toPx(), center = androidx.compose.ui.geometry.Offset(markerX, size.height / 2), style = Stroke(width = 2.dp.toPx()))
                            }
                            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                listOf(0.18f, 0.32f, 0.48f, 0.64f, 0.80f, 0.94f, 1f).forEach { shade -> ColorSwatch(Color.hsv(hue, saturation, shade)) { brightness = shade; eraser = false } }
                                listOf(0.25f, 0.45f, 0.65f, 0.82f, 1f).forEach { sat -> ColorSwatch(Color.hsv(hue, sat, brightness)) { saturation = sat; eraser = false } }
                            }
                        }
                        "Layers" -> {
                            Text("${layers.size} layers · ${layers.sumOf { it.strokes.size }} strokes", color = LuoThemeColor(Color(0xFFC6C9CF)), style = MaterialTheme.typography.bodySmall)
                            Button(onClick = { showLayers = true }, modifier = Modifier.fillMaxWidth()) { Text("Open layer manager") }
                        }
                        "Photo" -> {
                            Text(if (sourcePhotoBitmap == null) "Import a photo from Luo Gallery to turn it into a painting." else "${photoStyle} finish · original photo preserved" , color = LuoThemeColor(Color(0xFFC6C9CF)), style = MaterialTheme.typography.bodySmall)
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                OutlinedButton(onClick = { photoPickerLauncher.launch(arrayOf("image/*")) }, enabled = !photoBusy, modifier = Modifier.weight(1f)) { Text("Import photo") }
                                Button(onClick = { showPhotoStudio = true }, enabled = sourcePhotoBitmap != null && !photoBusy, modifier = Modifier.weight(1f)) { Text("Painting studio") }
                            }
                        }
                    }
                }
            },
        ) { padding ->
            Column(Modifier.fillMaxSize().padding(padding).padding(horizontal = 12.dp, vertical = 8.dp)) {
                projectMessage?.let { message ->
                    Text(message, color = LuoThemeColor(Color(0xFFC6C9CF)), style = MaterialTheme.typography.labelSmall)
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text("CANVAS · 1600 × 2200 export", color = LuoThemeColor(Color(0xFF9DA1A9)), style = MaterialTheme.typography.labelSmall)
                    Text(layers.getOrNull(activeLayer)?.title ?: "Layer", color = LuoThemeColor(Color(0xFFB9C8DA)), style = MaterialTheme.typography.labelSmall)
                }
                Spacer(Modifier.height(8.dp))
                Box(
                    Modifier.fillMaxWidth().weight(1f).clip(RoundedCornerShape(18.dp))
                        .background(Color.White).border(1.dp, LuoThemeColor(Color(0x55AEB2BA)), RoundedCornerShape(18.dp))
                ) {
                    Canvas(
                        Modifier.fillMaxSize().onSizeChanged { drawingSize = it }.pointerInput(activeLayer, selectedColor, brushSize, eraser, brushPreset, strokeStabilizer) {
                            awaitEachGesture {
                                val down = awaitFirstDown(requireUnconsumed = false)
                                val targetLayer = activeLayer
                                if (targetLayer !in layers.indices) return@awaitEachGesture

                                val presetWidth = when (brushPreset) {
                                    "Pencil" -> brushSize * 0.55f
                                    "Marker" -> brushSize * 2f
                                    "Airbrush" -> brushSize * 3f
                                    else -> brushSize
                                }
                                val presetAlpha = when (brushPreset) {
                                    "Pencil" -> 0.62f
                                    "Marker" -> 0.34f
                                    "Airbrush" -> 0.12f
                                    else -> 1f
                                }
                                var currentPath = Path().apply { moveTo(down.position.x, down.position.y) }
                                var filteredPoint = LuoPaintTouchPoint(down.position.x, down.position.y)
                                var lastRawPoint = filteredPoint
                                val stroke = LuoPaintStroke(
                                    currentPath,
                                    if (eraser) Color.Transparent else selectedColor.copy(alpha = selectedColor.alpha * presetAlpha),
                                    if (eraser) brushSize * 2.4f else presetWidth,
                                    eraser,
                                    brushPreset
                                )
                                val targetStrokes = layers[targetLayer].strokes
                                targetStrokes.add(stroke)
                                val strokeIndex = targetStrokes.lastIndex
                                var activeStroke = stroke
                                layers[targetLayer].redo.clear()
                                down.consume()

                                do {
                                    val event = awaitPointerEvent()
                                    val change = event.changes.firstOrNull { it.id == down.id } ?: break
                                    // Undo, layer deletion, or a replacement stroke may mutate this
                                    // list while the pointer is still down. Never overwrite that edit.
                                    if (targetStrokes.getOrNull(strokeIndex) !== activeStroke) break
                                    if (change.position != change.previousPosition) {
                                        lastRawPoint = LuoPaintTouchPoint(change.position.x, change.position.y)
                                        filteredPoint = LuoPaintStrokeStabilizer.advance(filteredPoint, lastRawPoint, strokeStabilizer)
                                        currentPath = Path().apply {
                                            addPath(currentPath)
                                            lineTo(filteredPoint.x, filteredPoint.y)
                                        }
                                        val updatedStroke = activeStroke.copy(path = currentPath)
                                        targetStrokes[strokeIndex] = updatedStroke
                                        activeStroke = updatedStroke
                                        change.consume()
                                    }
                                    if (!change.pressed) {
                                        currentPath = Path().apply { addPath(currentPath); lineTo(lastRawPoint.x, lastRawPoint.y) }
                                        val finishedStroke = activeStroke.copy(path = currentPath)
                                        if (targetStrokes.getOrNull(strokeIndex) === activeStroke) targetStrokes[strokeIndex] = finishedStroke
                                        break
                                    }
                                } while (true)
                            }
                        }
                    ) {
                        photoBitmap?.let { bitmap ->
                            val image = bitmap.asImageBitmap()
                            val scale = minOf(size.width / bitmap.width.toFloat(), size.height / bitmap.height.toFloat())
                            val dstWidth = (bitmap.width * scale).toInt().coerceAtLeast(1)
                            val dstHeight = (bitmap.height * scale).toInt().coerceAtLeast(1)
                            drawImage(image, dstOffset = IntOffset((size.width.toInt() - dstWidth) / 2, (size.height.toInt() - dstHeight) / 2), dstSize = IntSize(dstWidth, dstHeight))
                        }
                        layers.filter { it.visible }.forEach { layer ->
                            // An isolated offscreen layer makes BlendMode.Clear local to this
                            // paint layer rather than erasing the canvas or lower layers.
                            drawContext.canvas.saveLayer(Rect(Offset.Zero, size), Paint().apply { alpha = layer.opacity.coerceIn(0f, 1f) })
                            layer.strokes.forEach { stroke ->
                                drawPath(
                                    stroke.path,
                                    stroke.color,
                                    style = Stroke(width = stroke.width, cap = StrokeCap.Round, join = StrokeJoin.Round),
                                    blendMode = if (stroke.isEraser) BlendMode.Clear else BlendMode.SrcOver
                                )
                                val strokeBounds = stroke.path.getBounds()
                                if (strokeBounds.width == 0f && strokeBounds.height == 0f) {
                                    drawCircle(
                                        color = stroke.color,
                                        radius = stroke.width / 2f,
                                        center = strokeBounds.center,
                                        blendMode = if (stroke.isEraser) BlendMode.Clear else BlendMode.SrcOver
                                    )
                                }
                            }
                            drawContext.canvas.restore()
                        }
                    }
                }
                Spacer(Modifier.height(8.dp))
                Text("Touch or stylus · Pencil, ink, marker and airbrush starting brush profiles", color = LuoThemeColor(Color(0xFF92969E)), style = MaterialTheme.typography.labelSmall)
            }
        }

        if (showPhotoStudio) {
            AlertDialog(
                onDismissRequest = { if (!photoBusy) showPhotoStudio = false },
                title = { Text("Photo to Painting Studio") },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text("Choose a painterly finish. Your original photo stays untouched.", color = LuoThemeColor(Color(0xFFC6C9CF)), style = MaterialTheme.typography.bodySmall)
                        (if (compareOriginal) sourcePhotoBitmap else photoBitmap)?.let { preview ->
                            Image(bitmap = preview.asImageBitmap(), contentDescription = if (compareOriginal) "Original photo preview" else "Painting preview", modifier = Modifier.fillMaxWidth().height(150.dp).clip(RoundedCornerShape(14.dp)), contentScale = ContentScale.Fit)
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            FilterChip(selected = compareOriginal, onClick = { compareOriginal = true }, label = { Text("Original") })
                            FilterChip(selected = !compareOriginal, onClick = { compareOriginal = false }, label = { Text("Painting preview") })
                        }
                        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            LuoPhotoPaintingProcessor.styles.forEach { style ->
                                FilterChip(selected = photoStyle == style, onClick = { photoStyle = style; compareOriginal = false }, enabled = !photoBusy, label = { Text(style) })
                            }
                        }
                        Text("Painting strength · ${(photoStrength * 100).toInt()}%", color = LuoThemeColor(Color(0xFFC6C9CF)), style = MaterialTheme.typography.labelMedium)
                        Slider(value = photoStrength, onValueChange = { photoStrength = it }, valueRange = 0.15f..1f, enabled = !photoBusy)
                        if (photoBusy) {
                            LinearProgressIndicator(Modifier.fillMaxWidth())
                            Text("Creating your painting on this device…", color = LuoThemeColor(Color(0xFFC6C9CF)), style = MaterialTheme.typography.labelSmall)
                        }
                    }
                },
                confirmButton = {
                    TextButton(enabled = sourcePhotoBitmap != null && !photoBusy, onClick = { applyPhotoStyle() }) { Text("Apply painting") }
                },
                dismissButton = {
                    Row {
                        TextButton(enabled = sourcePhotoBitmap != null && !photoBusy, onClick = { photoBitmap = sourcePhotoBitmap; showPhotoStudio = false }) { Text("Use original") }
                        TextButton(enabled = !photoBusy, onClick = { showPhotoStudio = false }) { Text("Close") }
                    }
                },
                containerColor = PaintPanel
            )
        }

        if (showLayers) {
            AlertDialog(
                onDismissRequest = { showLayers = false },
                title = { Text("Layer manager") },
                text = {
                    Column(Modifier.fillMaxWidth().heightIn(max = 420.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("The last layer in the list is the topmost layer.", color = LuoThemeColor(Color(0xFFAEB1B8)), style = MaterialTheme.typography.bodySmall)
                        layers.forEachIndexed { index, layer ->
                            Surface(color = if (activeLayer == index) LuoThemeColor(Color(0xFF293647)) else LuoThemeColor(Color(0xFF202833)), shape = RoundedCornerShape(12.dp)) {
                                Column(Modifier.fillMaxWidth().padding(8.dp)) {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        RadioButton(selected = activeLayer == index, onClick = { activeLayer = index })
                                        Column(Modifier.weight(1f)) {
                                            Text(layer.title, style = MaterialTheme.typography.bodyMedium)
                                            Text("${(layer.opacity * 100).toInt()}% opacity · ${layer.strokes.size} strokes", color = LuoThemeColor(Color(0xFFAEB1B8)), style = MaterialTheme.typography.labelSmall)
                                        }
                                        Checkbox(checked = layer.visible, onCheckedChange = { layer.visible = it })
                                    }
                                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                        Text("Opacity", color = LuoThemeColor(Color(0xFFAEB1B8)), style = MaterialTheme.typography.labelSmall)
                                        Slider(value = layer.opacity, onValueChange = { layer.opacity = it }, valueRange = 0f..1f, modifier = Modifier.weight(1f))
                                        Text("${(layer.opacity * 100).toInt()}%", color = LuoThemeColor(Color(0xFFC6C9CF)), style = MaterialTheme.typography.labelSmall)
                                    }
                                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
                                        TextButton(enabled = index < layers.lastIndex, onClick = {
                                            val selected = layers.getOrNull(activeLayer)
                                            val moved = layers.removeAt(index)
                                            layers.add(index + 1, moved)
                                            activeLayer = selected?.let { layers.indexOf(it) }?.coerceAtLeast(0) ?: 0
                                        }) { Text("Up") }
                                        TextButton(enabled = index > 0, onClick = {
                                            val selected = layers.getOrNull(activeLayer)
                                            val moved = layers.removeAt(index)
                                            layers.add(index - 1, moved)
                                            activeLayer = selected?.let { layers.indexOf(it) }?.coerceAtLeast(0) ?: 0
                                        }) { Text("Down") }
                                        TextButton(onClick = { activeLayer = index; renameDraft = layer.title; showRenameLayer = true }) { Text("Rename") }
                                        Spacer(Modifier.weight(1f))
                                        TextButton(enabled = layers.size > 1, onClick = { activeLayer = index; showDeleteLayer = true }, colors = ButtonDefaults.textButtonColors(contentColor = LuoThemeColor(Color(0xFFFF8D8D)))) { Text("Delete") }
                                    }
                                }
                            }
                        }
                    }
                },
                confirmButton = { TextButton(onClick = { layers.add(LuoPaintLayer("Layer ${layers.size + 1}")); activeLayer = layers.lastIndex }) { Text("Add layer") } },
                dismissButton = { TextButton(onClick = { showLayers = false }) { Text("Close") } },
                containerColor = PaintPanel
            )
        }

        if (showRenameLayer) {
            AlertDialog(onDismissRequest = { showRenameLayer = false }, title = { Text("Rename layer") },
                text = { OutlinedTextField(value = renameDraft, onValueChange = { renameDraft = it.take(48) }, singleLine = true, label = { Text("Layer name") }) },
                confirmButton = { TextButton(enabled = renameDraft.trim().isNotEmpty(), onClick = { layers.getOrNull(activeLayer)?.title = renameDraft.trim(); showRenameLayer = false }) { Text("Save name") } },
                dismissButton = { TextButton(onClick = { showRenameLayer = false }) { Text("Cancel") } }, containerColor = PaintPanel)
        }

        if (showDeleteLayer) {
            AlertDialog(onDismissRequest = { showDeleteLayer = false }, title = { Text("Delete layer?") },
                text = { Text("This permanently removes the selected layer and its strokes. This action cannot be undone.") },
                confirmButton = { TextButton(onClick = { if (layers.size > 1 && activeLayer in layers.indices) { layers.removeAt(activeLayer); activeLayer = activeLayer.coerceAtMost(layers.lastIndex) }; showDeleteLayer = false }, colors = ButtonDefaults.textButtonColors(contentColor = LuoThemeColor(Color(0xFFFF8D8D)))) { Text("Delete layer") } },
                dismissButton = { TextButton(onClick = { showDeleteLayer = false }) { Text("Keep layer") } }, containerColor = PaintPanel)
        }
    }
}

@Composable
private fun ColorSwatch(color: Color, onClick: () -> Unit) {
    Surface(
        onClick = onClick,
        modifier = Modifier.size(30.dp),
        shape = CircleShape,
        color = color,
        border = androidx.compose.foundation.BorderStroke(1.dp, LuoThemeColor(Color(0x88FFFFFF)))
    ) {}
}


private fun decodePaintImage(context: android.content.Context, uri: Uri): Bitmap {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    val boundsStream = context.contentResolver.openInputStream(uri)
        ?: throw java.io.IOException("Unable to open selected photo")
    boundsStream.use { BitmapFactory.decodeStream(it, null, bounds) }
    if (bounds.outWidth <= 0 || bounds.outHeight <= 0) throw java.io.IOException("Selected file is not a supported image")
    var sample = 1
    while (bounds.outWidth / sample > 1600 || bounds.outHeight / sample > 1600 ||
        (bounds.outWidth.toLong() / sample) * (bounds.outHeight.toLong() / sample) > LuoPhotoPaintingProcessor.MAX_PIXELS) sample *= 2
    val options = BitmapFactory.Options().apply { inSampleSize = sample; inPreferredConfig = Bitmap.Config.ARGB_8888 }
    val decoded = context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, options) }
        ?: throw java.io.IOException("Could not decode selected photo")
    val orientation = runCatching {
        context.contentResolver.openInputStream(uri)?.use { ExifInterface(it).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL) }
            ?: ExifInterface.ORIENTATION_NORMAL
    }.getOrDefault(ExifInterface.ORIENTATION_NORMAL)
    val matrix = Matrix()
    when (orientation) {
        ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> matrix.setScale(-1f, 1f)
        ExifInterface.ORIENTATION_ROTATE_180 -> matrix.setRotate(180f)
        ExifInterface.ORIENTATION_FLIP_VERTICAL -> matrix.setScale(1f, -1f)
        ExifInterface.ORIENTATION_TRANSPOSE -> { matrix.setRotate(90f); matrix.postScale(-1f, 1f) }
        ExifInterface.ORIENTATION_ROTATE_90 -> matrix.setRotate(90f)
        ExifInterface.ORIENTATION_TRANSVERSE -> { matrix.setRotate(-90f); matrix.postScale(-1f, 1f) }
        ExifInterface.ORIENTATION_ROTATE_270 -> matrix.setRotate(270f)
        else -> return decoded
    }
    return Bitmap.createBitmap(decoded, 0, 0, decoded.width, decoded.height, matrix, true).also { if (it !== decoded) decoded.recycle() }
}

private fun stylizePaintBitmap(source: Bitmap, style: String, strength: Float): Bitmap {
    val pixels = IntArray(source.width * source.height)
    source.getPixels(pixels, 0, source.width, 0, 0, source.width, source.height)
    val result = LuoPhotoPaintingProcessor.process(pixels, source.width, source.height, style, strength)
    return Bitmap.createBitmap(result, source.width, source.height, Bitmap.Config.ARGB_8888)
}

private fun decodeEmbeddedPaintImage(bytes: ByteArray): Bitmap {
    if (bytes.isEmpty() || bytes.size > 12 * 1024 * 1024) throw java.io.IOException("Embedded painting image is too large")
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
    if (bounds.outWidth <= 0 || bounds.outHeight <= 0 ||
        bounds.outWidth.toLong() * bounds.outHeight.toLong() > LuoPhotoPaintingProcessor.MAX_PIXELS ||
        bounds.outWidth > 1600 || bounds.outHeight > 1600) {
        throw java.io.IOException("Embedded painting image dimensions are invalid")
    }
    return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inPreferredConfig = Bitmap.Config.ARGB_8888 })
        ?: throw java.io.IOException("Embedded painting image is corrupt")
}

private fun drawPaintBitmapFitted(canvas: android.graphics.Canvas, bitmap: Bitmap, width: Int, height: Int) {
    val scale = minOf(width.toFloat() / bitmap.width, height.toFloat() / bitmap.height)
    val targetWidth = bitmap.width * scale; val targetHeight = bitmap.height * scale
    val left = (width - targetWidth) / 2f; val top = (height - targetHeight) / 2f
    val paint = NativePaint(NativePaint.FILTER_BITMAP_FLAG or NativePaint.ANTI_ALIAS_FLAG)
    canvas.drawBitmap(bitmap, null, android.graphics.RectF(left, top, left + targetWidth, top + targetHeight), paint)
}
