package com.luo.apps

import android.content.ContentValues
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.pdf.PdfDocument
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.provider.MediaStore
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.*
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageAnalysis
import android.util.Size
import android.os.SystemClock
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import androidx.camera.core.Preview
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.ImageCapture.OutputFileOptions
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color as ComposeColor
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.lifecycle.compose.LocalLifecycleOwner
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

internal const val LUO_SCAN_MAX_TOTAL_PIXELS = 24_000_000L
internal const val LUO_SCANNER_HANDOFF = "com.luo.apps.extra.SCANNER_HANDOFF"
internal const val LUO_SCANNER_HANDOFF_PAGES = "com.luo.apps.extra.SCANNER_HANDOFF_PAGES"
private const val LUO_SCAN_MAX_PAGE_PIXELS = 4_000_000L
private const val LUO_SCAN_MAX_EDGE = 2200

internal data class LuoScanOutputSize(val width: Int, val height: Int) {
    val pixels: Long get() = width.toLong() * height.toLong()
}

internal fun calculateLuoScanOutputSize(sourceWidth: Int, sourceHeight: Int): LuoScanOutputSize {
    require(sourceWidth > 0 && sourceHeight > 0) { "Invalid scan page dimensions." }
    val edgeScale = minOf(1.0, LUO_SCAN_MAX_EDGE.toDouble() / maxOf(sourceWidth, sourceHeight))
    val pixelScale = minOf(1.0, kotlin.math.sqrt(LUO_SCAN_MAX_PAGE_PIXELS.toDouble() / (sourceWidth.toDouble() * sourceHeight)))
    val scale = minOf(edgeScale, pixelScale)
    return LuoScanOutputSize(
        (sourceWidth * scale).toInt().coerceAtLeast(1),
        (sourceHeight * scale).toInt().coerceAtLeast(1)
    )
}

internal fun <T> moveLuoScanItem(items: MutableList<T>, fromIndex: Int, toIndex: Int): Boolean {
    if (fromIndex !in items.indices || toIndex !in items.indices) return false
    if (fromIndex == toIndex) return true
    val moved = items.removeAt(fromIndex)
    items.add(toIndex, moved)
    return true
}

private val ScanBg = LuoPalette.background
private val ScanText = LuoPalette.text
private val ScanMuted = LuoPalette.muted

class DocumentScanActivity : ComponentActivity() {
    companion object {
        const val EXTRA_SCANNER_HANDOFF = LUO_SCANNER_HANDOFF
        const val EXTRA_SCANNER_HANDOFF_PAGES = LUO_SCANNER_HANDOFF_PAGES
    }
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.statusBarColor = Color.BLACK
        window.navigationBarColor = Color.BLACK
        val handoff = intent.getBooleanExtra(EXTRA_SCANNER_HANDOFF, false)
        setContent {
            MaterialTheme(colorScheme = darkColorScheme(background = ScanBg, surface = LuoPalette.surface, primary = ScanText)) {
                LuoGlassBackdrop { LuoDocumentScanScreen(
                    onClose = { finish() },
                    handoffMode = handoff,
                    onSendToScanner = { bitmaps ->
                        runCatching {
                            val directory = File(filesDir, "md-scanner-documents").apply { check(exists() || mkdirs()) }
                            val uris = ArrayList<String>()
                            bitmaps.forEachIndexed { index, bitmap ->
                                val file = File.createTempFile("luo-studio-${index + 1}-", ".jpg", directory)
                                FileOutputStream(file).use { output ->
                                    check(bitmap.compress(Bitmap.CompressFormat.JPEG, 92, output)) { "Could not encode processed page." }
                                    output.fd.sync()
                                }
                                uris += FileProvider.getUriForFile(this@DocumentScanActivity, "${packageName}.provider", file).toString()
                            }
                            setResult(RESULT_OK, Intent().putStringArrayListExtra(EXTRA_SCANNER_HANDOFF_PAGES, uris))
                            finish()
                        }.onFailure { Toast.makeText(this@DocumentScanActivity, "Could not send pages: ${it.localizedMessage}", Toast.LENGTH_LONG).show() }
                    }
                ) }
            }
        }
    }
}

private fun decodeScanBitmap(context: android.content.Context, uri: Uri, maxEdge: Int = 2200): Bitmap? {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) } ?: return null
    if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
    var sample = 1
    while (maxOf(bounds.outWidth / sample, bounds.outHeight / sample) > maxEdge ||
        (bounds.outWidth.toLong() / sample) * (bounds.outHeight.toLong() / sample) > 6_000_000L) {
        if (sample >= 64) break
        sample *= 2
    }
    val options = BitmapFactory.Options().apply {
        inSampleSize = sample
        inPreferredConfig = Bitmap.Config.ARGB_8888
    }
    return context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, options) }
}

private fun decodeScanFile(file: File, maxEdge: Int = 2200): Bitmap? {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeFile(file.absolutePath, bounds)
    if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
    var sample = 1
    while (maxOf(bounds.outWidth / sample, bounds.outHeight / sample) > maxEdge ||
        (bounds.outWidth.toLong() / sample) * (bounds.outHeight.toLong() / sample) > 6_000_000L) {
        if (sample >= 64) break
        sample *= 2
    }
    return BitmapFactory.decodeFile(file.absolutePath, BitmapFactory.Options().apply {
        inSampleSize = sample
        inPreferredConfig = Bitmap.Config.ARGB_8888
    })
}

@Composable
private fun LuoDocumentScanScreen(onClose: () -> Unit, handoffMode: Boolean, onSendToScanner: (List<Bitmap>) -> Unit) {
    val context = LocalContext.current
    val owner = LocalLifecycleOwner.current
    val executor = remember(context) { ContextCompat.getMainExecutor(context) }
    var permitted by remember { mutableStateOf(ContextCompat.checkSelfPermission(context, android.Manifest.permission.CAMERA) == android.content.pm.PackageManager.PERMISSION_GRANTED) }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { permitted = it }
    var previewView by remember { mutableStateOf<PreviewView?>(null) }
    var liveCorners by remember { mutableStateOf(listOf(Offset(.08f,.08f), Offset(.92f,.08f), Offset(.92f,.92f), Offset(.08f,.92f))) }
    var liveEdgeFound by remember { mutableStateOf(false) }
    val liveDetecting = remember { AtomicBoolean(false) }
    val lastLiveDetectionAt = remember { AtomicLong(0L) }
    val lastLiveEdgeAt = remember { AtomicLong(0L) }
    val analysisExecutor = remember { Executors.newSingleThreadExecutor() }
    DisposableEffect(analysisExecutor) { onDispose { analysisExecutor.shutdown() } }
    var imageCapture by remember { mutableStateOf<ImageCapture?>(null) }
    var currentBitmap by remember { mutableStateOf<Bitmap?>(null) }
    val pages = remember { mutableStateListOf<Bitmap>() }
    var corners by remember { mutableStateOf(listOf(Offset(.04f,.04f), Offset(.96f,.04f), Offset(.96f,.96f), Offset(.04f,.96f))) }
    var filter by remember { mutableStateOf("magic") }
    var capturing by remember { mutableStateOf(false) }
    var detecting by remember { mutableStateOf(false) }
    var processing by remember { mutableStateOf(false) }
    var saving by remember { mutableStateOf(false) }
    var cameraError by remember { mutableStateOf<String?>(null) }
    var sharpness by remember { mutableStateOf<LuoScanSharpness.Result?>(null) }
    var processedPreview by remember { mutableStateOf<Bitmap?>(null) }
    var previewShowOriginal by remember { mutableStateOf(false) }
    var previewBusy by remember { mutableStateOf(false) }
    val livePreviewState = rememberUpdatedState(currentBitmap == null && !capturing && !processing)
    val scope = rememberCoroutineScope()

    fun analyzeSharpness(source: Bitmap) {
        sharpness = null
        scope.launch(Dispatchers.Default) {
            val result = runCatching { LuoScanSharpness.analyzeBitmap(source) }.getOrNull()
            withContext(Dispatchers.Main) {
                if (currentBitmap === source) sharpness = result
            }
        }
    }
    BackHandler(enabled = processing || saving) { }

    fun autoDetect(source: Bitmap? = currentBitmap) {
        if (source == null || detecting) return
        detecting = true
        scope.launch(Dispatchers.Default) {
            val result = runCatching { LuoDocumentEdgeDetector.detect(source) }.getOrNull()
            withContext(Dispatchers.Main) {
                if (currentBitmap === source) {
                    if (result != null) {
                        corners = result.corners.map { Offset(it.first, it.second) }
                        Toast.makeText(context, "Paper edges detected", Toast.LENGTH_SHORT).show()
                    } else {
                        Toast.makeText(context, "No clear page edges found. Adjust the corners manually.", Toast.LENGTH_SHORT).show()
                    }
                }
                detecting = false
            }
        }
    }

    val importImage = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri: Uri? ->
        if (uri != null) scope.launch(Dispatchers.IO) {
            val decoded = runCatching { decodeScanBitmap(context, uri) }.getOrNull()
            withContext(Dispatchers.Main) {
                if (decoded != null) { currentBitmap?.recycle(); currentBitmap = decoded; sharpness = null; corners = listOf(Offset(.04f,.04f),Offset(.96f,.04f),Offset(.96f,.96f),Offset(.04f,.96f)); analyzeSharpness(decoded); autoDetect(decoded) }
                else Toast.makeText(context, "This image could not be opened.", Toast.LENGTH_SHORT).show()
            }
        }
    }

    LaunchedEffect(permitted, previewView) {
        val view = previewView
        if (permitted && view != null) {
            val future = ProcessCameraProvider.getInstance(context)
            future.addListener({
                runCatching {
                    val provider = future.get()
                    val preview = Preview.Builder().build().also { it.setSurfaceProvider(view.surfaceProvider) }
                    val capture = ImageCapture.Builder().setCaptureMode(ImageCapture.CAPTURE_MODE_MAXIMIZE_QUALITY).build()
                    val analysis = ImageAnalysis.Builder()
                        .setTargetResolution(Size(640, 480))
                        .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                        .build()
                    analysis.setAnalyzer(analysisExecutor) { frame ->
                        val now = SystemClock.elapsedRealtime()
                        if (!livePreviewState.value || now - lastLiveDetectionAt.get() < 650L || !liveDetecting.compareAndSet(false, true)) {
                            frame.close()
                        } else {
                            lastLiveDetectionAt.set(now)
                            try {
                                val plane = frame.planes.firstOrNull()
                                if (plane != null) {
                                    val width = frame.width
                                    val height = frame.height
                                    val buffer = plane.buffer.duplicate()
                                    val rowStride = plane.rowStride
                                    val pixelStride = plane.pixelStride
                                    val pixels = IntArray(width * height)
                                    for (y in 0 until height) for (x in 0 until width) {
                                        val luminance = buffer.get(y * rowStride + x * pixelStride).toInt() and 0xFF
                                        pixels[y * width + x] = android.graphics.Color.rgb(luminance, luminance, luminance)
                                    }
                                    var frameBitmap = Bitmap.createBitmap(pixels, width, height, Bitmap.Config.ARGB_8888)
                                    pixels.fill(0)
                                    val rotation = frame.imageInfo.rotationDegrees
                                    if (rotation != 0) {
                                        val matrix = Matrix().apply { postRotate(rotation.toFloat()) }
                                        val upright = Bitmap.createBitmap(frameBitmap, 0, 0, frameBitmap.width, frameBitmap.height, matrix, true)
                                        frameBitmap.recycle()
                                        frameBitmap = upright
                                    }
                                    val detected = runCatching { LuoDocumentEdgeDetector.detect(frameBitmap, coarseSide = 160, refineSide = 480) }.getOrNull()
                                    frameBitmap.recycle()
                                    if (detected != null && detected.score >= 0.22f) {
                                        lastLiveEdgeAt.set(now)
                                        val points = detected.corners.map { Offset(it.first, it.second) }
                                        executor.execute {
                                            if (livePreviewState.value) {
                                                val previous = liveCorners
                                                liveCorners = if (liveEdgeFound) points.mapIndexed { index, point ->
                                                    Offset(previous[index].x * .58f + point.x * .42f, previous[index].y * .58f + point.y * .42f)
                                                } else points
                                                liveEdgeFound = true
                                            }
                                        }
                                    } else if (now - lastLiveEdgeAt.get() > 1800L) {
                                        executor.execute { if (livePreviewState.value) liveEdgeFound = false }
                                    }
                                }
                            } catch (_: Throwable) {
                                // A dropped/unsupported camera frame must never interrupt capture.
                            } finally {
                                frame.close()
                                liveDetecting.set(false)
                            }
                        }
                    }
                    provider.unbindAll()
                    provider.bindToLifecycle(owner, CameraSelector.DEFAULT_BACK_CAMERA, preview, capture, analysis)
                    imageCapture = capture
                    cameraError = null
                }.onFailure { cameraError = it.localizedMessage ?: "Camera unavailable" }
            }, executor)
        }
    }

    fun capturePage() {
        val capture = imageCapture ?: return
        if (capturing) return
        capturing = true
        val file = File(context.cacheDir, "luo-scan-${System.nanoTime()}.jpg")
        capture.takePicture(OutputFileOptions.Builder(file).build(), executor, object : ImageCapture.OnImageSavedCallback {
            override fun onImageSaved(output: ImageCapture.OutputFileResults) {
                val bitmap = runCatching { decodeScanFile(file) }.getOrNull()
                file.delete()
                currentBitmap?.recycle()
                currentBitmap = bitmap
                sharpness = null
                corners = listOf(Offset(.04f,.04f),Offset(.96f,.04f),Offset(.96f,.96f),Offset(.04f,.96f))
                capturing = false
                if (bitmap != null) {
                    analyzeSharpness(bitmap)
                    autoDetect(bitmap)
                }
                if (bitmap == null) Toast.makeText(context, "Couldn't read captured image.", Toast.LENGTH_SHORT).show()
            }
            override fun onError(exception: ImageCaptureException) {
                file.delete(); capturing = false
                Toast.makeText(context, exception.localizedMessage ?: "Capture failed", Toast.LENGTH_LONG).show()
            }
        })
    }

    fun addPage() {
        val source = currentBitmap ?: return
        if (saving || processing || detecting) return
        if (pages.size >= 12) { Toast.makeText(context, "A scan can contain up to 12 pages. Export this PDF, then start another scan.", Toast.LENGTH_LONG).show(); return }
        val cornerSnapshot = corners.toList()
        val filterSnapshot = filter
        processing = true
        scope.launch {
            val result = withContext(Dispatchers.Default) {
                runCatching { perspectiveCrop(source, cornerSnapshot, filterSnapshot) }
            }
            processing = false
            if (currentBitmap !== source) {
                result.getOrNull()?.recycle()
                return@launch
            }
            val processed = result.getOrNull()
            if (processed == null) {
                Toast.makeText(context, "Couldn't process this page. Adjust the corners and retry.", Toast.LENGTH_LONG).show()
                return@launch
            }
            val usedPixels = pages.sumOf { it.width.toLong() * it.height.toLong() }
            val nextPixels = processed.width.toLong() * processed.height.toLong()
            if (usedPixels + nextPixels > LUO_SCAN_MAX_TOTAL_PIXELS) {
                processed.recycle()
                Toast.makeText(context, "This scan has reached its memory-safe page quality limit. Export the PDF before starting another scan.", Toast.LENGTH_LONG).show()
                return@launch
            }
            pages.add(processed)
            source.recycle()
            currentBitmap = null
            sharpness = null
            corners = listOf(Offset(.04f,.04f),Offset(.96f,.04f),Offset(.96f,.96f),Offset(.04f,.96f))
            Toast.makeText(context, "Page added · ${pages.size} total", Toast.LENGTH_SHORT).show()
        }
    }

    fun exportPdf() {
        if (pages.isEmpty() || saving) return
        saving = true
        val snapshot = pages.toList()
        scope.launch {
            val result = withContext(Dispatchers.IO) { runCatching { saveScanPdf(context, snapshot) } }
            saving = false
            result.onSuccess { uri ->
                Toast.makeText(context, "PDF saved to Documents/Luo Apps/Scans", Toast.LENGTH_LONG).show()
                pages.forEach { runCatching { it.recycle() } }
                pages.clear()
                runCatching { context.startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW).apply { setDataAndType(uri, "application/pdf"); addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION) }) }
            }.onFailure { Toast.makeText(context, "PDF export failed: ${it.localizedMessage ?: "unknown error"}", Toast.LENGTH_LONG).show() }
        }
    }

    val guideTransition = rememberInfiniteTransition(label = "liquidScanGuide")
    val guidePosition by guideTransition.animateFloat(
        initialValue = 0.12f,
        targetValue = 0.88f,
        animationSpec = infiniteRepeatable(tween(2400, easing = LinearEasing), RepeatMode.Reverse),
        label = "scanGuidePosition"
    )

    Column(Modifier.fillMaxSize().background(ComposeColor.Transparent).statusBarsPadding().navigationBarsPadding().padding(horizontal = 16.dp)) {
        Row(Modifier.fillMaxWidth().padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = { if (!saving) { currentBitmap?.recycle(); pages.forEach { runCatching { it.recycle() } }; onClose() } }, enabled = !saving && !processing && !previewBusy) { Icon(Icons.Rounded.ArrowBack, "Back", tint = ScanText) }
            Column(Modifier.weight(1f)) {
                Text(if (handoffMode) "LUO SCAN STUDIO" else "DOCUMENT SCAN", color = ScanText, fontSize = 12.sp, letterSpacing = 1.8.sp)
                Text(if (currentBitmap == null) if (liveEdgeFound) "Page detected · corners tracking live" else "Move the camera over a page" else "Adjust the four page corners", color = if (liveEdgeFound && currentBitmap == null) ComposeLuoThemeColor(Color(0xFF9BCBFF)) else ScanMuted, fontSize = 11.sp)
            }
            Text("${pages.size} PAGES", color = ScanMuted, fontSize = 10.sp)
        }
        if (currentBitmap == null) {
            Box(Modifier.weight(1f).fillMaxWidth().clip(RoundedCornerShape(26.dp)).background(ComposeLuoThemeColor(Color(0xFF121720))), contentAlignment = Alignment.Center) {
                if (permitted) {
                    AndroidView(factory = { ctx -> PreviewView(ctx).also { it.scaleType = PreviewView.ScaleType.FILL_CENTER; previewView = it } }, modifier = Modifier.fillMaxSize())
                    val cornerPulse by rememberInfiniteTransition(label = "live-corner-pulse").animateFloat(
                        initialValue = 0.72f, targetValue = 1f,
                        animationSpec = infiniteRepeatable(tween(850, easing = FastOutSlowInEasing), RepeatMode.Reverse),
                        label = "corner-pulse"
                    )
                    Canvas(Modifier.fillMaxSize()) {
                        val left = size.width * 0.12f
                        val right = size.width * 0.88f
                        val top = size.height * 0.10f
                        val bottom = size.height * 0.90f
                        val arm = size.width * 0.09f
                        val color = ComposeLuoThemeColor(Color(0xFF82B9FF))
                        val stroke = 3.dp.toPx()
                        drawLine(color, Offset(left, top), Offset(left + arm, top), stroke)
                        drawLine(color, Offset(left, top), Offset(left, top + arm), stroke)
                        drawLine(color, Offset(right, top), Offset(right - arm, top), stroke)
                        drawLine(color, Offset(right, top), Offset(right, top + arm), stroke)
                        drawLine(color, Offset(left, bottom), Offset(left + arm, bottom), stroke)
                        drawLine(color, Offset(left, bottom), Offset(left, bottom - arm), stroke)
                        drawLine(color, Offset(right, bottom), Offset(right - arm, bottom), stroke)
                        drawLine(color, Offset(right, bottom), Offset(right, bottom - arm), stroke)
                        val scanY = size.height * guidePosition
                        drawLine(ComposeLuoThemeColor(Color(0x6682B9FF)), Offset(left, scanY), Offset(right, scanY), 5.dp.toPx())
                        drawLine(ComposeLuoThemeColor(Color(0xFFB7D7FF)), Offset(left, scanY), Offset(right, scanY), 1.dp.toPx())
                        if (liveEdgeFound) {
                            val tracked = liveCorners.map { Offset(it.x * size.width, it.y * size.height) }
                            val trackedPath = Path().apply {
                                moveTo(tracked[0].x, tracked[0].y)
                                for (index in 1..3) lineTo(tracked[index].x, tracked[index].y)
                                close()
                            }
                            drawPath(trackedPath, ComposeLuoThemeColor(Color(0xFF8CC8FF)).copy(alpha = cornerPulse), style = Stroke(width = 3.dp.toPx()))
                            tracked.forEach { point ->
                                drawCircle(ComposeLuoThemeColor(Color(0x6682B9FF)), radius = 13.dp.toPx() * cornerPulse, center = point)
                                drawCircle(ComposeLuoThemeColor(Color(0xFFEAF5FF)), radius = 5.dp.toPx(), center = point)
                            }
                        }
                    }
                } else Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Icon(Icons.Rounded.CameraAlt, null, tint = ScanMuted, modifier = Modifier.size(48.dp))
                    Text("Camera access is needed to scan", color = ScanText, modifier = Modifier.padding(12.dp))
                    Button(onClick = { permission.launch(android.Manifest.permission.CAMERA) }) { Text("Allow camera") }
                }
                cameraError?.let { Text(it, color = ComposeLuoThemeColor(Color(0xFFFFA0A0)), modifier = Modifier.align(Alignment.BottomCenter).padding(12.dp)) }
                if (pages.isNotEmpty()) Surface(Modifier.align(Alignment.TopEnd).padding(12.dp), color = ComposeLuoThemeColor(Color(0xCC080A0E)), shape = CircleShape) { Text("${pages.size} saved", color = ScanText, modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp), fontSize = 11.sp) }
            }
            Row(Modifier.fillMaxWidth().padding(top = 14.dp, bottom = 10.dp), horizontalArrangement = Arrangement.SpaceEvenly, verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = { importImage.launch("image/*") }) { Icon(Icons.Rounded.PhotoLibrary, "Import image", tint = ScanText) }
                Box(Modifier.size(76.dp).border(3.dp, ScanText, CircleShape).padding(6.dp).clip(CircleShape).background(ScanText).clickable(enabled = !capturing && permitted) { capturePage() }, contentAlignment = Alignment.Center) {
                    if (capturing) CircularProgressIndicator(color = ScanBg, modifier = Modifier.size(26.dp)) else Icon(Icons.Rounded.DocumentScanner, "Capture page", tint = ScanBg, modifier = Modifier.size(30.dp))
                }
                IconButton(onClick = { if (pages.isNotEmpty()) exportPdf() else Toast.makeText(context, "Capture or import a page first.", Toast.LENGTH_SHORT).show() }) { Icon(Icons.Rounded.PictureAsPdf, "Create PDF", tint = ScanText) }
            }
        } else {
            Column(Modifier.weight(1f).verticalScroll(rememberScrollState()), horizontalAlignment = Alignment.CenterHorizontally) {
                val bitmap = currentBitmap!!
                val latestCorners = rememberUpdatedState(corners)
                var activeCorner by remember(bitmap) { mutableIntStateOf(0) }
                Box(Modifier.fillMaxWidth().aspectRatio(bitmap.width.toFloat() / bitmap.height.toFloat()).clip(RoundedCornerShape(16.dp)).background(ComposeLuoThemeColor(Color(0xFF171B22)))) {
                    Image(bitmap.asImageBitmap(), contentDescription = "Captured page", modifier = Modifier.fillMaxSize())
                    Canvas(Modifier.fillMaxSize().pointerInput(bitmap) {
                        detectDragGestures(onDragStart = { pos ->
                            val current = latestCorners.value
                            activeCorner = current.indices.minByOrNull { hypot((current[it].x * size.width - pos.x), (current[it].y * size.height - pos.y)) } ?: 0
                        }, onDrag = { change, drag ->
                            change.consume()
                            val index = activeCorner
                            corners = latestCorners.value.toMutableList().also { list -> list[index] = Offset((list[index].x + drag.x / size.width).coerceIn(0f,1f), (list[index].y + drag.y / size.height).coerceIn(0f,1f)) }
                        })
                    }) {
                        val pts = corners.map { Offset(it.x * size.width, it.y * size.height) }
                        val path = Path().apply { moveTo(pts[0].x,pts[0].y); for (i in 1..3) lineTo(pts[i].x,pts[i].y); close() }
                        drawPath(path, ComposeLuoThemeColor(Color(0xFFE9EDF4)), style = Stroke(width = 3.dp.toPx()))
                        pts.forEach { drawCircle(ComposeLuoThemeColor(Color(0xFFE9EDF4)), radius = 9.dp.toPx(), center = it); drawCircle(ComposeLuoThemeColor(Color(0xFF101319)), radius = 4.dp.toPx(), center = it) }
                    }
                }
                Row(Modifier.fillMaxWidth().padding(top = 8.dp), horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
                    OutlinedButton(onClick = { autoDetect() }, enabled = !detecting) {
                        if (detecting) CircularProgressIndicator(Modifier.size(15.dp), strokeWidth = 2.dp)
                        else Icon(Icons.Rounded.CropFree, null, modifier = Modifier.size(17.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(if (detecting) "Detecting…" else "Auto detect")
                    }
                    Spacer(Modifier.width(8.dp))
                    TextButton(onClick = { corners = listOf(Offset(.04f,.04f),Offset(.96f,.04f),Offset(.96f,.96f),Offset(.04f,.96f)) }, enabled = !detecting) { Text("Reset") }
                }
                if (sharpness?.known == true && sharpness?.blurry == true) {
                    Surface(
                        modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                        color = ComposeLuoThemeColor(Color(0xFF35291B)),
                        shape = RoundedCornerShape(12.dp)
                    ) {
                        Row(
                            Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(Icons.Rounded.WarningAmber, null, tint = ComposeLuoThemeColor(Color(0xFFFFC477)), modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(8.dp))
                            Text(
                                "This photo may be blurry. Retaking it could improve the PDF.",
                                color = ComposeLuoThemeColor(Color(0xFFFFD9A6)),
                                fontSize = 12.sp
                            )
                        }
                    }
                }
                Text("Drag a corner for precise adjustment", color = ScanMuted, fontSize = 11.sp, modifier = Modifier.padding(6.dp))
                Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.Center) {
                    listOf("orig" to "Original", "magic" to "Magic", "paper" to "Paper", "gray" to "Gray", "bw" to "B&W", "adaptive" to "Adaptive").forEach { (id,label) ->
                        FilterChip(selected = filter == id, onClick = { filter = id }, label = { Text(label) }, modifier = Modifier.padding(horizontal = 3.dp))
                    }
                }
                OutlinedButton(
                    onClick = {
                        val source = currentBitmap
                        if (source != null && !previewBusy) {
                            previewBusy = true
                            val cornerSnapshot = corners.toList()
                            val filterSnapshot = filter
                            scope.launch {
                                val result = withContext(Dispatchers.Default) {
                                    runCatching { perspectiveCrop(source, cornerSnapshot, filterSnapshot) }
                                }
                                previewBusy = false
                                if (currentBitmap === source) {
                                    processedPreview?.recycle()
                                    processedPreview = result.getOrNull()
                                    previewShowOriginal = false
                                    if (processedPreview == null) {
                                        Toast.makeText(context, "Couldn't generate the processed preview.", Toast.LENGTH_LONG).show()
                                    }
                                } else {
                                    result.getOrNull()?.recycle()
                                }
                            }
                        }
                    },
                    enabled = !previewBusy && !detecting && !saving && !processing,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    if (previewBusy) CircularProgressIndicator(Modifier.size(15.dp), strokeWidth = 2.dp)
                    else Icon(Icons.Rounded.Visibility, null)
                    Spacer(Modifier.width(7.dp))
                    Text(if (previewBusy) "Preparing preview…" else "Preview processed page")
                }
                Row(Modifier.fillMaxWidth().padding(vertical = 14.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = { processedPreview?.recycle(); processedPreview = null; currentBitmap?.recycle(); currentBitmap = null; sharpness = null }, enabled = !detecting && !saving && !processing && !previewBusy, modifier = Modifier.weight(1f)) { Text("Retake") }
                    Button(onClick = { addPage() }, enabled = !detecting && !saving && !processing && !previewBusy, modifier = Modifier.weight(1f), colors = ButtonDefaults.buttonColors(containerColor = ScanText, contentColor = ScanBg)) {
                        if (processing) CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp) else Icon(Icons.Rounded.Add, null)
                        Spacer(Modifier.width(6.dp))
                        Text(if (processing) "Processing…" else "Add page")
                    }
                }
            }
        }
        if (pages.isNotEmpty()) Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(top = 6.dp, bottom = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            pages.forEachIndexed { index, page ->
                Column(Modifier.width(124.dp).clip(RoundedCornerShape(12.dp)).background(ComposeLuoThemeColor(Color(0xFF171B22))).padding(6.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Image(page.asImageBitmap(), contentDescription = "Scanned page ${index + 1}", modifier = Modifier.fillMaxWidth().height(76.dp).clip(RoundedCornerShape(7.dp)))
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                        IconButton(
                            onClick = {
                                moveLuoScanItem(pages, index, index - 1)
                            },
                            enabled = !saving && !processing && index > 0,
                            modifier = Modifier.size(28.dp)
                        ) { Icon(Icons.Rounded.ArrowBack, "Move page ${index + 1} left", tint = ScanMuted, modifier = Modifier.size(14.dp)) }
                        Text("${index + 1}", color = ScanText, fontSize = 11.sp, modifier = Modifier.weight(1f), textAlign = androidx.compose.ui.text.style.TextAlign.Center)
                        IconButton(
                            onClick = {
                                moveLuoScanItem(pages, index, index + 1)
                            },
                            enabled = !saving && !processing && index < pages.lastIndex,
                            modifier = Modifier.size(28.dp)
                        ) { Icon(Icons.Rounded.ArrowForward, "Move page ${index + 1} right", tint = ScanMuted, modifier = Modifier.size(14.dp)) }
                        IconButton(onClick = { if (!saving) pages.removeAt(index).recycle() }, enabled = !saving && !processing, modifier = Modifier.size(28.dp)) {
                            Icon(Icons.Rounded.Close, "Remove page ${index + 1}", tint = ScanMuted, modifier = Modifier.size(14.dp))
                        }
                    }
                }
            }
        }
        if (pages.isNotEmpty()) Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("${pages.size} page(s) ready", color = ScanMuted, modifier = Modifier.weight(1f))
            TextButton(onClick = { if (!saving) { pages.forEach { runCatching { it.recycle() } }; pages.clear() } }, enabled = !saving && !processing) { Text("Clear") }
            if (handoffMode) {
                Button(onClick = { onSendToScanner(pages.toList()) }, enabled = !saving && !processing && pages.isNotEmpty(), colors = ButtonDefaults.buttonColors(containerColor = ScanText, contentColor = ScanBg)) {
                    Icon(Icons.Rounded.Check, null)
                    Spacer(Modifier.width(6.dp))
                    Text("Use in Luo Scanner")
                }
            } else {
                Button(onClick = { exportPdf() }, enabled = !saving && !processing, colors = ButtonDefaults.buttonColors(containerColor = ScanText, contentColor = ScanBg)) { if (saving) CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp) else Icon(Icons.Rounded.PictureAsPdf, null); Spacer(Modifier.width(6.dp)); Text(if (saving) "Creating…" else "Create PDF") }
            }
        }
    }
    processedPreview?.let { preview ->
        AlertDialog(
            onDismissRequest = {
                preview.recycle()
                processedPreview = null
                previewShowOriginal = false
            },
            title = { Text("Compare original and processed") },
            text = {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilterChip(
                            selected = previewShowOriginal,
                            onClick = { previewShowOriginal = true },
                            label = { Text("Original") }
                        )
                        FilterChip(
                            selected = !previewShowOriginal,
                            onClick = { previewShowOriginal = false },
                            label = { Text("Processed") }
                        )
                    }
                    val comparisonBitmap = if (previewShowOriginal) currentBitmap ?: preview else preview
                    Image(
                        comparisonBitmap.asImageBitmap(),
                        contentDescription = if (previewShowOriginal) "Original document page" else "Processed document page preview",
                        modifier = Modifier.fillMaxWidth().heightIn(max = 460.dp)
                    )
                    Text(
                        if (previewShowOriginal) "Original capture before perspective and filter processing."
                        else "This is how the page will look in the PDF.",
                        color = ScanMuted,
                        fontSize = 11.sp,
                        modifier = Modifier.padding(top = 8.dp)
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    preview.recycle()
                    processedPreview = null
                    previewShowOriginal = false
                }) { Text("Back to editing") }
            }
        )
    }
}


private fun perspectiveCrop(source: Bitmap, normalized: List<Offset>, filter: String): Bitmap {
    val src = FloatArray(8)
    normalized.forEachIndexed { i, p -> src[i * 2] = p.x * source.width; src[i * 2 + 1] = p.y * source.height }
    fun distance(a: Int, b: Int): Float = hypot(src[a*2] - src[b*2], src[a*2+1] - src[b*2+1])
    val rawW = max(distance(0,1), distance(2,3))
    val rawH = max(distance(1,2), distance(3,0))
    val dimensions = calculateLuoScanOutputSize(rawW.toInt().coerceAtLeast(1), rawH.toInt().coerceAtLeast(1))
    val outW = dimensions.width
    val outH = dimensions.height
    val dst = floatArrayOf(0f,0f,outW.toFloat(),0f,outW.toFloat(),outH.toFloat(),0f,outH.toFloat())
    val matrix = Matrix()
    check(matrix.setPolyToPoly(src, 0, dst, 0, 4)) { "Invalid page corners" }
    val warped = Bitmap.createBitmap(outW, outH, Bitmap.Config.RGB_565)
    Canvas(warped).drawBitmap(source, matrix, Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG))
    if (filter == "orig") return warped
    val pixels = IntArray(outW * outH)
    warped.getPixels(pixels,0,outW,0,0,outW,outH)
    if (filter == "paper") {
        enhanceLuoPaperPixels(pixels, outW, outH)
    } else if (filter == "gray" || filter == "bw" || filter == "adaptive") {
        val luminance = IntArray(pixels.size)
        for (i in pixels.indices) {
            val c = pixels[i]
            luminance[i] = (Color.red(c) * 77 + Color.green(c) * 150 + Color.blue(c) * 29) shr 8
        }
        if (filter == "adaptive") {
            // Integral image enables a fast local threshold that adapts to shadows and uneven lighting.
            val stride = outW + 1
            val integral = IntArray(stride * (outH + 1))
            for (y in 1..outH) {
                var rowSum = 0
                val srcRow = (y - 1) * outW
                val dstRow = y * stride
                val prevRow = (y - 1) * stride
                for (x in 1..outW) {
                    rowSum += luminance[srcRow + x - 1]
                    integral[dstRow + x] = integral[prevRow + x] + rowSum
                }
            }
            val radius = 12
            for (y in 0 until outH) {
                val top = (y - radius).coerceAtLeast(0)
                val bottom = (y + radius + 1).coerceAtMost(outH)
                for (x in 0 until outW) {
                    val left = (x - radius).coerceAtLeast(0)
                    val right = (x + radius + 1).coerceAtMost(outW)
                    val sum = integral[bottom * stride + right] - integral[top * stride + right] - integral[bottom * stride + left] + integral[top * stride + left]
                    val mean = sum / ((right - left) * (bottom - top))
                    val v = if (luminance[y * outW + x] < mean - 10) 0 else 255
                    pixels[y * outW + x] = Color.rgb(v, v, v)
                }
            }
        } else {
            for (i in pixels.indices) {
                val lum = luminance[i]
                val v = if (filter == "bw") if (lum < 168) 0 else 255 else lum
                pixels[i] = Color.rgb(v, v, v)
            }
        }
    } else {
        for (i in pixels.indices) {
            val c = pixels[i]
            val r = (Color.red(c) * 1.12f + 10f).toInt().coerceIn(0,255)
            val g = (Color.green(c) * 1.12f + 10f).toInt().coerceIn(0,255)
            val b = (Color.blue(c) * 1.12f + 10f).toInt().coerceIn(0,255)
            pixels[i] = Color.rgb(r,g,b)
        }
    }
    warped.setPixels(pixels,0,outW,0,0,outW,outH)
    return warped
}

private fun saveScanPdf(context: android.content.Context, pages: List<Bitmap>): Uri {
    val document = PdfDocument()
    try {
        pages.forEachIndexed { index, bitmap ->
            val landscape = bitmap.width > bitmap.height
            val pageWidth = if (landscape) 842 else 595
            val pageHeight = if (landscape) 595 else 842
            val info = PdfDocument.PageInfo.Builder(pageWidth,pageHeight,index+1).create()
            val page = document.startPage(info)
            val scale = minOf(pageWidth.toFloat()/bitmap.width, pageHeight.toFloat()/bitmap.height)
            val w = bitmap.width * scale; val h = bitmap.height * scale
            val left = (pageWidth - w)/2f; val top = (pageHeight - h)/2f
            page.canvas.drawColor(Color.WHITE)
            page.canvas.drawBitmap(bitmap,null,android.graphics.RectF(left,top,left+w,top+h),Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG))
            document.finishPage(page)
        }
        val name = "Luo-Scan-${System.currentTimeMillis()}.pdf"
        if (Build.VERSION.SDK_INT >= 29) {
            val values = ContentValues().apply { put(MediaStore.MediaColumns.DISPLAY_NAME,name); put(MediaStore.MediaColumns.MIME_TYPE,"application/pdf"); put(MediaStore.MediaColumns.RELATIVE_PATH,"Documents/Luo Apps/Scans"); put(MediaStore.MediaColumns.IS_PENDING,1) }
            val uri = context.contentResolver.insert(MediaStore.Files.getContentUri("external"),values) ?: error("Could not create PDF file")
            try {
                context.contentResolver.openOutputStream(uri)?.use { document.writeTo(it) } ?: error("Could not write PDF")
                context.contentResolver.update(uri,ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING,0) },null,null)
                return uri
            } catch (error: Exception) { context.contentResolver.delete(uri,null,null); throw error }
        } else {
            val dir = File(context.getExternalFilesDir(Environment.DIRECTORY_DOCUMENTS) ?: context.filesDir,"Luo Apps/Scans")
            check(dir.exists() || dir.mkdirs()) { "Cannot create scan folder" }
            val file = File(dir,name)
            FileOutputStream(file).use { document.writeTo(it) }
            return androidx.core.content.FileProvider.getUriForFile(context,"${context.packageName}.provider",file)
        }
    } finally { document.close() }
}
