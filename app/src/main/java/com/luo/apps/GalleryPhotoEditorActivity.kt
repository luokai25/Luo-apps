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

private val EditorBackground = Color(0xFF090B0F)
private val EditorSilver = Color(0xFFE8EDF5)
private val EditorMuted = Color(0xFF9AA3B1)

private data class EditState(
    val rotation: Float = 0f,
    val filter: Int = 0,
    val exposure: Float = 0f,
    val contrast: Float = 1f,
    val saturation: Float = 1f,
    val temperature: Float = 0f,
    val tint: Float = 0f,
    val cropRatio: Float? = null,
    val cropX: Float = 0.5f,
    val cropY: Float = 0.5f
)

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
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val source = intent.data
        if (source == null) {
            finish()
            return
        }
        setContent {
            MaterialTheme(colorScheme = darkColorScheme(background = EditorBackground, surface = Color(0xFF171B22), primary = EditorSilver)) {
                LuoGlassBackdrop {
                LuoEditorScreen(
                    source = source,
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
    onBack: () -> Unit,
    onSave: suspend (EditState) -> Unit
) {
    var bitmap by remember { mutableStateOf<Bitmap?>(null) }
    var edit by remember { mutableStateOf(EditState()) }
    var saving by remember { mutableStateOf(false) }
    var compareOriginal by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val history = remember { mutableStateListOf(EditState()) }
    var historyIndex by remember { mutableIntStateOf(0) }
    val scope = rememberCoroutineScope()
    val context = androidx.compose.ui.platform.LocalContext.current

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

    Column(
        Modifier.fillMaxSize().background(EditorBackground).statusBarsPadding().navigationBarsPadding()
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
            Modifier.fillMaxWidth().height(300.dp).clip(RoundedCornerShape(26.dp)).background(Color(0xFF171B22))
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
                .pointerInput(compareOriginal) {
                    detectTapGestures(onPress = {
                        compareOriginal = true
                        try { tryAwaitRelease() } finally { compareOriginal = false }
                    })
                },
            contentAlignment = Alignment.Center
        ) {
            val image = bitmap
            if (image != null) {
                val matrix = ColorMatrix(adjustmentMatrix(edit))
                Image(
                    bitmap = image.asImageBitmap(),
                    contentDescription = "Image being edited",
                    contentScale = ContentScale.Fit,
                    colorFilter = if (compareOriginal) null else ColorFilter.colorMatrix(matrix),
                    modifier = Modifier.fillMaxSize().padding(12.dp).graphicsLayer(rotationZ = if (compareOriginal) 0f else edit.rotation)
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
            if (compareOriginal && bitmap != null) {
                Text("ORIGINAL", color = Color.White, fontSize = 10.sp, fontWeight = FontWeight.Bold,
                    modifier = Modifier.align(Alignment.TopEnd).padding(16.dp).background(Color(0xAA090B0F), RoundedCornerShape(20.dp)).padding(horizontal = 10.dp, vertical = 6.dp))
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
        if (error != null) Text(error!!, color = Color(0xFFFFB4AB), fontSize = 12.sp, modifier = Modifier.padding(top = 8.dp))
        Spacer(Modifier.height(18.dp))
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
