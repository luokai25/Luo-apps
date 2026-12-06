package com.luo.apps

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Matrix
import android.graphics.ColorMatrix as AndroidColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.RotateRight
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

private val EditorBackground = Color(0xFF090B0F)
private val EditorSilver = Color(0xFFE8EDF5)
private val EditorMuted = Color(0xFF9AA3B1)

class EditorActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val source = intent.data
        if (source == null) {
            finish()
            return
        }
        setContent {
            MaterialTheme(colorScheme = darkColorScheme(background = EditorBackground, surface = Color(0xFF171B22), primary = EditorSilver)) {
                LuoEditorScreen(
                    source = source,
                    onBack = { finish() },
                    onSave = { bitmap, rotation, filter ->
                        val output = withContext(Dispatchers.IO) {
                            exportEditedImage(bitmap, rotation, filter)
                        }
                        val result = android.content.Intent().apply {
                            data = FileProvider.getUriForFile(this@EditorActivity, "$packageName.provider", output)
                            addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION)
                        }
                        setResult(RESULT_OK, result)
                        finish()
                    }
                )
            }
        }
    }

    private fun exportEditedImage(source: Bitmap, rotation: Float, filter: Int): File {
        val matrix = Matrix().apply { postRotate(rotation) }
        val rotated = Bitmap.createBitmap(source, 0, 0, source.width, source.height, matrix, true)
        val output = Bitmap.createBitmap(rotated.width, rotated.height, Bitmap.Config.ARGB_8888)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        when (filter) {
            1 -> paint.colorFilter = ColorMatrixColorFilter(AndroidColorMatrix().apply { setSaturation(0f) })
            2 -> paint.colorFilter = ColorMatrixColorFilter(AndroidColorMatrix(floatArrayOf(
                1.08f, 0.08f, 0.02f, 0f, 8f,
                0.04f, 1.00f, 0.02f, 0f, 3f,
                0.00f, 0.06f, 0.86f, 0f, -4f,
                0f, 0f, 0f, 1f, 0f
            )))
        }
        Canvas(output).drawBitmap(rotated, 0f, 0f, paint)
        if (rotated !== source && rotated !== output) rotated.recycle()
        val folder = File(cacheDir, "updates").apply { mkdirs() }
        val file = File(folder, "Luo-Edited-${System.currentTimeMillis()}.jpg")
        file.outputStream().use { output.compress(Bitmap.CompressFormat.JPEG, 94, it) }
        return file
    }
}

@Composable
private fun LuoEditorScreen(
    source: Uri,
    onBack: () -> Unit,
    onSave: suspend (Bitmap, Float, Int) -> Unit
) {
    var bitmap by remember { mutableStateOf<Bitmap?>(null) }
    var rotation by remember { mutableFloatStateOf(0f) }
    var filter by remember { mutableIntStateOf(0) }
    var saving by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()

    LaunchedEffect(source) {
        bitmap = withContext(Dispatchers.IO) {
            try {
                source.let { uri ->
                    // Decode a display-sized bitmap to keep editing responsive on phones.
                    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                    // The resolver is supplied by the current Activity through LocalContext.
                    val context = androidx.compose.ui.platform.LocalContext.current
                    null
                }
            } catch (_: Exception) { null }
        }
    }

    val context = androidx.compose.ui.platform.LocalContext.current
    LaunchedEffect(source, context) {
        bitmap = withContext(Dispatchers.IO) {
            runCatching {
                context.contentResolver.openInputStream(source)?.use { BitmapFactory.decodeStream(it) }
            }.getOrNull()
        }
        if (bitmap == null) error = "This image could not be opened."
    }

    Column(Modifier.fillMaxSize().background(EditorBackground).statusBarsPadding().navigationBarsPadding().padding(horizontal = 18.dp)) {
        Row(Modifier.fillMaxWidth().padding(vertical = 14.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) { Icon(Icons.Rounded.ArrowBack, contentDescription = "Back", tint = EditorSilver) }
            Column(Modifier.weight(1f)) {
                Text("LUO EDITOR", color = EditorSilver, fontSize = 12.sp, fontWeight = FontWeight.Bold, letterSpacing = 3.sp)
                Text("Make it yours.", color = EditorMuted, fontSize = 11.sp)
            }
            TextButton(onClick = { rotation = 0f; filter = 0 }) { Text("Reset", color = EditorMuted) }
        }
        Box(Modifier.weight(1f).fillMaxWidth().clip(RoundedCornerShape(26.dp)).background(Color(0xFF171B22)), contentAlignment = Alignment.Center) {
            val image = bitmap
            if (image != null) {
                val matrix = when (filter) {
                    1 -> ColorMatrix().apply { setToSaturation(0f) }
                    2 -> ColorMatrix(floatArrayOf(
                        1.08f, 0.08f, 0.02f, 0f, 8f,
                        0.04f, 1.00f, 0.02f, 0f, 3f,
                        0.00f, 0.06f, 0.86f, 0f, -4f,
                        0f, 0f, 0f, 1f, 0f
                    ))
                    else -> null
                }
                androidx.compose.foundation.Image(
                    bitmap = image.asImageBitmap(),
                    contentDescription = "Image being edited",
                    contentScale = ContentScale.Fit,
                    colorFilter = matrix?.let { ColorFilter.colorMatrix(it) },
                    modifier = Modifier.fillMaxSize().padding(12.dp).graphicsLayer(rotationZ = rotation)
                )
            } else if (error != null) {
                Text(error!!, color = EditorMuted)
            } else {
                CircularProgressIndicator(color = EditorSilver)
            }
        }
        Spacer(Modifier.height(18.dp))
        Text("FILTERS", color = EditorMuted, fontSize = 10.sp, letterSpacing = 2.sp)
        Row(Modifier.fillMaxWidth().padding(top = 10.dp), horizontalArrangement = Arrangement.spacedBy(9.dp)) {
            listOf("Original", "Mono", "Warm").forEachIndexed { index, name ->
                FilterChip(selected = filter == index, onClick = { filter = index }, label = { Text(name) })
            }
            Spacer(Modifier.weight(1f))
            IconButton(onClick = { rotation = (rotation + 90f) % 360f }) {
                Icon(Icons.Rounded.RotateRight, contentDescription = "Rotate image", tint = EditorSilver)
            }
        }
        Spacer(Modifier.height(12.dp))
        Button(
            onClick = {
                val image = bitmap ?: return@Button
                saving = true
                error = null
                scope.launch {
                    runCatching { onSave(image, rotation, filter) }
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
        Spacer(Modifier.height(14.dp))
    }
}
