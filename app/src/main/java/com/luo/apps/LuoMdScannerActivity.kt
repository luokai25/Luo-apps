package com.luo.apps

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color as AndroidColor
import android.graphics.Matrix
import android.content.Context
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ArrowBack
import androidx.compose.material.icons.rounded.ArrowDownward
import androidx.compose.material.icons.rounded.ArrowUpward
import androidx.compose.material.icons.rounded.CameraAlt
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material.icons.rounded.SaveAlt
import androidx.compose.material.icons.rounded.TextSnippet
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.FileProvider
import androidx.exifinterface.media.ExifInterface
import com.google.android.gms.tasks.Tasks
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import com.googlecode.tesseract.android.TessBaseAPI
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import coil.compose.AsyncImage

private val MdBg = Color(0xFF080A0F)
private val MdPanel = Color(0xFF171D27)
private val MdText = Color(0xFFEAF0F8)
private val MdMuted = Color(0xFF8D9AAF)
private val MdBlue = Color(0xFF82B9FF)
private const val MD_SCANNER_MAX_PAGES = 300

class LuoMdScannerActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.statusBarColor = AndroidColor.rgb(8, 10, 15)
        window.navigationBarColor = AndroidColor.rgb(8, 10, 15)
        setContent {
            MaterialTheme(colorScheme = androidx.compose.material3.darkColorScheme(
                background = MdBg,
                surface = MdPanel,
                primary = MdBlue,
                onBackground = MdText,
                onSurface = MdText
            )) {
                LuoMdScannerScreen(onClose = ::finish)
            }
        }
    }
}

@Composable
private fun LuoMdScannerScreen(onClose: () -> Unit) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val scope = rememberCoroutineScope()
    val pages = remember { mutableStateListOf<Uri>() }
    var markdown by remember { mutableStateOf("") }
    var status by remember { mutableStateOf("Capture pages or import up to 300 images.") }
    var isProcessing by remember { mutableStateOf(false) }
    var useArabicOcr by remember { mutableStateOf(true) }
    var progress by remember { mutableStateOf(0) }
    var processingTotal by remember { mutableStateOf(0) }
    val pageResults = remember { mutableStateListOf<String?>() }
    val failedPages = remember { mutableStateListOf<Int>() }
    var failureDetails by remember { mutableStateOf<Map<Int, String>>(emptyMap()) }
    var pendingCameraUri by remember { mutableStateOf<Uri?>(null) }
    var pendingCameraFile by remember { mutableStateOf<File?>(null) }

    fun invalidateOcrResults() {
        markdown = ""
        pageResults.clear()
        failedPages.clear()
        failureDetails = emptyMap()
    }

    val picker = rememberLauncherForActivityResult(
        ActivityResultContracts.PickMultipleVisualMedia()
    ) { selected ->
        val accepted = selected.distinct().take((MD_SCANNER_MAX_PAGES - pages.size).coerceAtLeast(0))
        pages.addAll(accepted)
        if (accepted.isNotEmpty()) invalidateOcrResults()
        status = if (selected.size > accepted.size) {
            "Added ${accepted.size} pages. The 300-page limit was reached."
        } else {
            "Added ${accepted.size} page(s)."
        }
    }

    val camera = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { saved ->
        val uri = pendingCameraUri
        if (saved && uri != null && pages.size < MD_SCANNER_MAX_PAGES) {
            pages.add(uri)
            invalidateOcrResults()
            status = "Captured page ${pages.size}."
        } else {
            pendingCameraFile?.delete()
            status = if (saved) "The document reached its 300-page limit." else "Capture cancelled."
        }
        pendingCameraUri = null
        pendingCameraFile = null
    }

    val saveMarkdown = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("text/markdown")
    ) { destination ->
        if (destination != null) {
            val document = markdown
            scope.launch {
                val saved = withContext(Dispatchers.IO) {
                    runCatching {
                        context.contentResolver.openOutputStream(destination, "wt")?.bufferedWriter()?.use {
                            it.write(document)
                        } ?: throw IOException("Could not open the selected destination.")
                    }
                }
                status = if (saved.isSuccess) {
                    "Markdown file saved."
                } else {
                    "Save failed: ${saved.exceptionOrNull()?.message ?: "unknown error"}"
                }
            }
        }
    }

    fun capturePage() {
        if (pages.size >= MD_SCANNER_MAX_PAGES) {
            status = "This document already has 300 pages."
            return
        }
        runCatching {
            val directory = File(context.cacheDir, "md-scanner").apply { mkdirs() }
            val file = File.createTempFile("luo-md-page-", ".jpg", directory)
            pendingCameraFile = file
            FileProvider.getUriForFile(context, "${context.packageName}.provider", file)
        }.onSuccess { uri ->
            pendingCameraUri = uri
            camera.launch(uri)
        }.onFailure {
            pendingCameraFile?.delete()
            pendingCameraFile = null
            status = "Could not start the camera: ${it.message ?: "unknown error"}"
        }
    }

    fun recognizePages(retryOnly: Boolean = false) {
        if (pages.isEmpty() || isProcessing) return
        val pageSnapshot = pages.toList()
        val targets = if (retryOnly) failedPages.toList() else pageSnapshot.indices.map { it + 1 }
        if (targets.isEmpty()) { status = "There are no failed pages to retry."; return }
        isProcessing = true
        progress = 0
        processingTotal = targets.size
        if (!retryOnly) {
            markdown = ""
            pageResults.clear()
            repeat(pageSnapshot.size) { pageResults.add(null) }
            failedPages.clear()
            failureDetails = emptyMap()
        }
        status = if (useArabicOcr) "Preparing offline Arabic + English recognition…" else "Preparing fast English recognition…"
        val selectedArabicOcr = useArabicOcr
        val existingResults = pageResults.toList()
        scope.launch {
            val result = runCatching {
                withContext(Dispatchers.IO) {
                    val results = existingResults.toMutableList().apply { while (size < pageSnapshot.size) add(null) }
                    val errors = linkedMapOf<Int, String>()
                    if (selectedArabicOcr) {
                        val dataPath = prepareLuoTesseractData(context)
                        val tess = TessBaseAPI()
                        if (!tess.init(dataPath, "ara+eng")) {
                            tess.recycle()
                            throw IOException("The Arabic/English OCR engine could not load its language data. Check the bundled models.")
                        }
                        try {
                            targets.forEachIndexed { position, pageNumber ->
                                val extracted = runCatching { recognizeTesseractPage(context, tess, pageSnapshot[pageNumber - 1]) }
                                val text = extracted.getOrNull().orEmpty()
                                if (extracted.isSuccess && text.isNotBlank()) results[pageNumber - 1] = text
                                else errors[pageNumber] = extracted.exceptionOrNull()?.let(::describeOcrError)
                                    ?: "No readable text detected. Improve focus, lighting or contrast, then retry."
                                withContext(Dispatchers.Main) {
                                    progress = position + 1
                                    status = "Reading page $pageNumber (${position + 1}/${targets.size}) with Arabic + English OCR…"
                                }
                            }
                        } finally { tess.recycle() }
                    } else {
                        val recognizer = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
                        try {
                            targets.forEachIndexed { position, pageNumber ->
                                val extracted = runCatching {
                                    val bitmap = decodeLuoScannerBitmap(context, pageSnapshot[pageNumber - 1])
                                    try { Tasks.await(recognizer.process(InputImage.fromBitmap(bitmap, 0))).text.trim() }
                                    finally { bitmap.recycle() }
                                }
                                val text = extracted.getOrNull().orEmpty()
                                if (extracted.isSuccess && text.isNotBlank()) results[pageNumber - 1] = text
                                else errors[pageNumber] = extracted.exceptionOrNull()?.let(::describeOcrError)
                                    ?: "No readable text detected. Improve focus, lighting or contrast, then retry."
                                withContext(Dispatchers.Main) {
                                    progress = position + 1
                                    status = "Reading page $pageNumber (${position + 1}/${targets.size})…"
                                }
                            }
                        } finally { recognizer.close() }
                    }
                    Triple(buildLuoMarkdown(results), results, errors)
                }
            }
            result.onSuccess { (document, results, errors) ->
                pageResults.clear()
                pageResults.addAll(results)
                failedPages.clear()
                failedPages.addAll(errors.keys.sorted())
                failureDetails = errors
                markdown = document.trim()
                status = if (errors.isEmpty()) "All ${pageSnapshot.size} pages processed. Review the text before exporting."
                    else "${pageSnapshot.size - errors.size} pages processed. ${errors.size} page(s) need retry: ${errors.keys.sorted().joinToString()}."
            }.onFailure { error -> status = "OCR setup failed: ${describeOcrError(error)}" }
            isProcessing = false
            processingTotal = 0
        }
    }

    Column(
        Modifier.fillMaxSize()
            .background(MdBg)
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 18.dp, vertical = 14.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Surface(
                Modifier.size(42.dp).clickable(onClick = onClose),
                CircleShape,
                color = Color(0x22FFFFFF)
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(Icons.Rounded.ArrowBack, "Back", tint = MdText)
                }
            }
            Column(Modifier.weight(1f).padding(start = 12.dp)) {
                Text("LUO MD SCANNER", color = MdText, fontSize = 13.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.8.sp)
                Text("Turn pages into editable Markdown", color = MdMuted, fontSize = 11.sp)
            }
            Icon(Icons.Rounded.Description, null, tint = MdBlue, modifier = Modifier.size(25.dp))
        }

        Spacer(Modifier.height(24.dp))
        Surface(color = MdPanel, shape = RoundedCornerShape(24.dp), modifier = Modifier.fillMaxWidth()) {
            Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("ONE DOCUMENT. UP TO 300 PAGES.", color = MdMuted, fontSize = 10.sp, letterSpacing = 1.4.sp)
                Text("${pages.size} / $MD_SCANNER_MAX_PAGES", color = MdText, fontSize = 34.sp, fontWeight = FontWeight.Light)
                Text("Capture pages in order or import photos in batches until you reach 300. Your originals stay untouched.", color = MdMuted, fontSize = 12.sp)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    MdAction(Icons.Rounded.CameraAlt, "Capture", Modifier.weight(1f), enabled = !isProcessing, onClick = ::capturePage)
                    MdAction(Icons.Rounded.Image, "Import", Modifier.weight(1f), enabled = !isProcessing, onClick = {
                        picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                    })
                }
                Text("OCR LANGUAGE", color = MdMuted, fontSize = 10.sp, letterSpacing = 1.2.sp)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Surface(
                        modifier = Modifier.weight(1f).clickable(enabled = !isProcessing) { useArabicOcr = true },
                        color = if (useArabicOcr) Color(0xFF29476A) else Color(0xFF202630),
                        shape = RoundedCornerShape(12.dp)
                    ) {
                        Text("عربي + English", color = MdText, fontSize = 12.sp, modifier = Modifier.padding(horizontal = 10.dp, vertical = 11.dp))
                    }
                    Surface(
                        modifier = Modifier.weight(1f).clickable(enabled = !isProcessing) { useArabicOcr = false },
                        color = if (!useArabicOcr) Color(0xFF29476A) else Color(0xFF202630),
                        shape = RoundedCornerShape(12.dp)
                    ) {
                        Text("English · Fast", color = MdText, fontSize = 12.sp, modifier = Modifier.padding(horizontal = 10.dp, vertical = 11.dp))
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    MdAction(Icons.Rounded.TextSnippet, "Extract text", Modifier.weight(1f), enabled = pages.isNotEmpty() && !isProcessing, onClick = { recognizePages(false) })
                    MdAction(Icons.Rounded.SaveAlt, "Export .md", Modifier.weight(1f), enabled = markdown.isNotBlank() && !isProcessing, onClick = {
                        saveMarkdown.launch("Luo-Scan-${System.currentTimeMillis()}.md")
                    })
                }
                if (failedPages.isNotEmpty() && !isProcessing) {
                    MdAction(Icons.Rounded.TextSnippet, "Retry ${failedPages.size} failed page(s)", Modifier.fillMaxWidth(), enabled = true, onClick = { recognizePages(true) })
                }
                if (isProcessing) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp, color = MdBlue)
                        Text("Reading $progress / $processingTotal pages on this device…", color = MdBlue, fontSize = 12.sp)
                    }
                }
            }
        }

        Spacer(Modifier.height(14.dp))
        Text(status, color = MdMuted, fontSize = 12.sp, modifier = Modifier.padding(horizontal = 4.dp))
        if (failureDetails.isNotEmpty()) {
            Spacer(Modifier.height(6.dp))
            failureDetails.toSortedMap().forEach { (page, reason) ->
                Text("Page $page: $reason", color = Color(0xFFFFB4AB), fontSize = 11.sp, modifier = Modifier.padding(horizontal = 4.dp))
            }
        }
        if (pages.isNotEmpty()) {
            Spacer(Modifier.height(12.dp))
            Text("PAGE ORDER", color = MdMuted, fontSize = 10.sp, letterSpacing = 1.4.sp)
            LazyColumn(
                Modifier.fillMaxWidth().height(174.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                itemsIndexed(pages) { index, _ ->
                    Surface(color = MdPanel, shape = RoundedCornerShape(12.dp), modifier = Modifier.fillMaxWidth()) {
                        Row(
                            Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            AsyncImage(
                                model = pages[index],
                                contentDescription = "Preview of page ${index + 1}",
                                modifier = Modifier.size(42.dp).clip(RoundedCornerShape(8.dp)),
                                contentScale = ContentScale.Crop
                            )
                            Spacer(Modifier.size(10.dp))
                            Text("Page ${index + 1}", color = MdText, fontSize = 12.sp, modifier = Modifier.weight(1f))
                            Icon(
                                Icons.Rounded.ArrowUpward,
                                "Move page up",
                                tint = if (index > 0) MdBlue else MdMuted.copy(alpha = 0.3f),
                                modifier = Modifier.size(18.dp).clickable(enabled = index > 0 && !isProcessing) {
                                    val item = pages.removeAt(index)
                                    pages.add(index - 1, item)
                                    invalidateOcrResults()
                                }
                            )
                            Spacer(Modifier.size(12.dp))
                            Icon(
                                Icons.Rounded.ArrowDownward,
                                "Move page down",
                                tint = if (index < pages.lastIndex) MdBlue else MdMuted.copy(alpha = 0.3f),
                                modifier = Modifier.size(18.dp).clickable(enabled = index < pages.lastIndex && !isProcessing) {
                                    val item = pages.removeAt(index)
                                    pages.add(index + 1, item)
                                    invalidateOcrResults()
                                }
                            )
                            Spacer(Modifier.size(12.dp))
                            Icon(
                                Icons.Rounded.Close,
                                "Remove page",
                                tint = MdMuted,
                                modifier = Modifier.size(18.dp).clickable(enabled = !isProcessing) {
                                    pages.removeAt(index)
                                    invalidateOcrResults()
                                }
                            )
                        }
                    }
                }
            }
        }

        Spacer(Modifier.height(14.dp))
        Text("EDITABLE MARKDOWN", color = MdMuted, fontSize = 10.sp, letterSpacing = 1.4.sp)
        Spacer(Modifier.height(8.dp))
        OutlinedTextField(
            value = markdown,
            onValueChange = { markdown = it },
            modifier = Modifier.fillMaxWidth().height(330.dp),
            enabled = !isProcessing,
            placeholder = { Text("Your extracted text will appear here, separated by page headings.", color = MdMuted) },
            shape = RoundedCornerShape(18.dp),
            textStyle = MaterialTheme.typography.bodyMedium.copy(color = MdText, lineHeight = 22.sp)
        )
        Spacer(Modifier.height(12.dp))
        Text(
            "Arabic + English uses bundled offline OCR models. English Fast uses ML Kit. Recognition is processed one page at a time to limit memory use.",
            color = MdMuted,
            fontSize = 11.sp,
            lineHeight = 16.sp
        )
        Spacer(Modifier.height(20.dp))
    }
}

private fun recognizeTesseractPage(context: Context, tess: TessBaseAPI, uri: Uri): String {
    val source = decodeLuoScannerBitmap(context, uri)
    var enhanced: Bitmap? = null
    try {
        if (source.width < 80 || source.height < 80) {
            throw IOException("Image is too small for reliable text recognition.")
        }

        // Try multiple page layouts on the original scan. Textbooks and documents
        // are not always a single uniform block (columns, headers, footnotes).
        val candidates = mutableListOf<Pair<String, Int>>()
        val pageModes = intArrayOf(
            TessBaseAPI.PageSegMode.PSM_AUTO,
            TessBaseAPI.PageSegMode.PSM_SINGLE_BLOCK,
            TessBaseAPI.PageSegMode.PSM_SPARSE_TEXT
        )

        fun recognizeVariant(bitmap: Bitmap) {
            pageModes.forEach { mode ->
                tess.setPageSegMode(mode)
                tess.setImage(bitmap)
                val text = tess.getUTF8Text().orEmpty().trim()
                if (text.isNotBlank()) {
                    val confidence = runCatching { tess.meanConfidence() }.getOrDefault(0).coerceIn(0, 100)
                    val usefulCharacters = text.count { it.isLetterOrDigit() || it in '\u0600'..'\u06FF' }
                    candidates += text to (confidence * 1000 + usefulCharacters.coerceAtMost(999))
                }
            }
        }

        recognizeVariant(source)

        // Always perform a second pass on grayscale + contrast-normalized pixels,
        // not only when the first OCR pass is completely empty.
        enhanced = Bitmap.createBitmap(source.width, source.height, Bitmap.Config.ARGB_8888)
        val pixels = IntArray(source.width * source.height)
        source.getPixels(pixels, 0, source.width, 0, 0, source.width, source.height)
        for (i in pixels.indices) {
            val color = pixels[i]
            val luminance = ((AndroidColor.red(color) * 299) +
                (AndroidColor.green(color) * 587) +
                (AndroidColor.blue(color) * 114)) / 1000
            val adjusted = (((luminance - 128) * 1.45f) + 128).toInt().coerceIn(0, 255)
            pixels[i] = AndroidColor.rgb(adjusted, adjusted, adjusted)
        }
        enhanced.setPixels(pixels, 0, source.width, 0, 0, source.width, source.height)
        recognizeVariant(enhanced)

        return candidates.maxByOrNull { it.second }?.first
            ?: throw IOException("OCR could not detect readable text in this image.")
    } finally {
        enhanced?.recycle()
        source.recycle()
    }
}

private fun describeOcrError(error: Throwable): String {
    val root = generateSequence(error) { it.cause }.last()
    return (root.message ?: root.javaClass.simpleName).take(180)
}

private fun decodeLuoScannerBitmap(context: Context, uri: Uri): Bitmap {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    context.contentResolver.openInputStream(uri)?.use { input ->
        BitmapFactory.decodeStream(input, null, bounds)
    } ?: throw IOException("Could not open page image.")
    if (bounds.outWidth <= 0 || bounds.outHeight <= 0) throw IOException("Unsupported or damaged image.")

    var sampleSize = 1
    val longestSide = maxOf(bounds.outWidth, bounds.outHeight)
    while (longestSide / sampleSize > 2560) sampleSize *= 2
    val options = BitmapFactory.Options().apply { inSampleSize = sampleSize }
    val decoded = context.contentResolver.openInputStream(uri)?.use { input ->
        BitmapFactory.decodeStream(input, null, options)
    } ?: throw IOException("Could not decode page image.")

    val rotation = runCatching {
        context.contentResolver.openInputStream(uri)?.use { input -> ExifInterface(input).rotationDegrees } ?: 0
    }.getOrDefault(0)
    if (rotation == 0) return decoded
    val matrix = Matrix().apply { postRotate(rotation.toFloat()) }
    val corrected = Bitmap.createBitmap(decoded, 0, 0, decoded.width, decoded.height, matrix, true)
    if (corrected !== decoded) decoded.recycle()
    return corrected
}

internal fun prepareLuoTesseractData(context: Context): String {
    val root = File(context.filesDir, "luo-md-tesseract")
    val tessdata = File(root, "tessdata").apply { mkdirs() }
    val arabicModel = File(tessdata, "ara.traineddata")
    if (!arabicModel.exists() || arabicModel.length() < 100_000L) {
        context.assets.open("tessdata/ara.traineddata").use { input ->
            arabicModel.outputStream().use { output -> input.copyTo(output) }
        }
    }

    if (!arabicModel.exists() || arabicModel.length() < 100_000L) throw IOException("Arabic OCR model is missing or incomplete.")

    // Keep the 4 MB English model in small Git blobs; reassemble it once in app-private storage.
    val englishModel = File(tessdata, "eng.traineddata")
    if (!englishModel.exists() || englishModel.length() != 4_113_088L) {
        val temporary = File(tessdata, "eng.traineddata.tmp")
        runCatching {
            FileOutputStream(temporary).use { output ->
                (1..9).forEach { part ->
                    val assetName = "tessdata/eng.traineddata.part${part.toString().padStart(2, '0')}"
                    context.assets.open(assetName).use { input -> input.copyTo(output) }
                }
                output.fd.sync()
            }
            if (temporary.length() != 4_113_088L) {
                throw IOException("English OCR model assembly failed validation.")
            }
            temporary.copyTo(englishModel, overwrite = true)
            temporary.delete()
        }.onFailure {
            temporary.delete()
            throw it
        }
    }
    // Tesseract4Android requires the parent data path to end with "/". Without
    // this separator it strips the app-private directory name and cannot find tessdata.
    return root.absolutePath.trimEnd(File.separatorChar) + File.separator
}

@Composable
private fun MdAction(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    onClick: () -> Unit
) {
    Surface(
        modifier = modifier.height(46.dp).clickable(enabled = enabled, onClick = onClick),
        shape = RoundedCornerShape(15.dp),
        color = if (enabled) Color(0xFF24364B) else Color(0xFF202630)
    ) {
        Row(horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
            Icon(icon, null, tint = if (enabled) MdBlue else MdMuted, modifier = Modifier.size(17.dp))
            Spacer(Modifier.size(7.dp))
            Text(label, color = if (enabled) MdText else MdMuted, fontSize = 12.sp, fontWeight = FontWeight.Medium)
        }
    }
}
