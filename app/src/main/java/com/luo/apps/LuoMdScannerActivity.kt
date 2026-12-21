package com.luo.apps

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color as AndroidColor
import android.graphics.Matrix
import android.graphics.ImageDecoder
import android.content.Context
import android.net.Uri
import android.os.Bundle
import android.os.Build
import android.util.AtomicFile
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
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.SaveAlt
import androidx.compose.material.icons.rounded.TextSnippet
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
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
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import org.json.JSONArray
import coil.compose.AsyncImage

private val MdBg = Color(0xFF080A0F)
private val MdPanel = Color(0xFF171D27)
private val MdText = Color(0xFFEAF0F8)
private val MdMuted = Color(0xFF8D9AAF)
private val MdBlue = Color(0xFF82B9FF)
private const val MD_SCANNER_MAX_PAGES = 300
internal const val MD_SCANNER_MAX_PAGE_BYTES = 64L * 1024L * 1024L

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

private enum class LuoMdScannerRoute { Home, Pages, Editor, Export, Settings, PageDetail }

private const val MD_SCANNER_PREFS = "luo_md_scanner_session"
private const val MD_SCANNER_PAGES_KEY = "pages"
private const val MD_SCANNER_MARKDOWN_KEY = "markdown"

internal fun deleteLuoScannerPage(context: Context, page: Uri) {
    // Only delete files owned by this app's FileProvider; never touch external picker URIs.
    if (
        page.scheme != "content" ||
        page.authority != "${context.packageName}.provider" ||
        page.pathSegments.firstOrNull() != "mdScannerDocuments"
    ) return
    runCatching { context.contentResolver.delete(page, null, null) }
}

internal fun copyLuoScannerPageBounded(input: InputStream, output: OutputStream, maxBytes: Long): Long {
    require(maxBytes > 0L) { "Maximum page size must be positive." }
    val buffer = ByteArray(32 * 1024)
    var total = 0L
    while (true) {
        val count = readStreamChunkSafely(input, buffer)
        if (count < 0) break
        if (total > maxBytes - count.toLong()) {
            throw IOException("Selected image exceeds the ${maxBytes / (1024L * 1024L)} MB per-page import limit.")
        }
        output.write(buffer, 0, count)
        total += count
    }
    return total
}
internal fun persistLuoScannerPage(context: Context, source: Uri): Uri {
    val directory = File(context.filesDir, "md-scanner-documents").apply {
        if (!exists() && !mkdirs()) throw IOException("Could not create the document storage folder.")
    }
    val extension = when (context.contentResolver.getType(source)?.lowercase()) {
        "image/png" -> "png"
        "image/webp" -> "webp"
        "image/heic", "image/heif" -> "heic"
        else -> "jpg"
    }
    val destination = File.createTempFile("luo-page-", ".$extension", directory)
    try {
        val input = context.contentResolver.openInputStream(source) ?: throw IOException("Selected image is inaccessible.")
        input.use { stream -> FileOutputStream(destination).use { output -> copyLuoScannerPageBounded(stream, output, MD_SCANNER_MAX_PAGE_BYTES); output.fd.sync() } }
        if (destination.length() <= 0L) throw IOException("Selected image is empty.")
        return FileProvider.getUriForFile(context, "${context.packageName}.provider", destination)
    } catch (error: Throwable) {
        destination.delete()
        throw error
    }
}

private fun mdScannerStorageDirectory(context: Context): File =
    File(context.filesDir, "md-scanner-documents").apply { if (!exists()) mkdirs() }

private fun writeLuoScannerAtomicFile(file: File, text: String) {
    val atomic = AtomicFile(file)
    var output: FileOutputStream? = null
    try {
        output = atomic.startWrite()
        output.write(text.toByteArray(Charsets.UTF_8))
        output.fd.sync()
        atomic.finishWrite(output)
    } catch (error: Throwable) {
        output?.let { atomic.failWrite(it) }
        throw error
    }
}

internal fun saveLuoScannerMarkdown(context: Context, markdown: String) {
    val directory = mdScannerStorageDirectory(context)
    if (markdown.isEmpty()) File(directory, "ocr-page-checkpoints").deleteRecursively()
    writeLuoScannerAtomicFile(File(directory, "session.md"), markdown)
}

internal fun saveLuoScannerPageCheckpoint(context: Context, pageNumber: Int, text: String?) {
    val directory = File(mdScannerStorageDirectory(context), "ocr-page-checkpoints").apply { if (!exists()) mkdirs() }
    val prefix = "page-${pageNumber.toString().padStart(3, '0')}"
    val textFile = File(directory, "$prefix.txt")
    val failedFile = File(directory, "$prefix.failed")
    if (text == null) {
        textFile.delete()
        writeLuoScannerAtomicFile(failedFile, "failed")
    } else {
        failedFile.delete()
        writeLuoScannerAtomicFile(textFile, text)
    }
}

private fun loadLuoScannerPageCheckpoints(context: Context, pageCount: Int): String {
    val directory = File(mdScannerStorageDirectory(context), "ocr-page-checkpoints")
    if (!directory.exists()) return ""
    val lastPage = (1..pageCount).lastOrNull { page ->
        val prefix = "page-${page.toString().padStart(3, '0')}"
        File(directory, "$prefix.txt").exists() || File(directory, "$prefix.failed").exists()
    } ?: return ""
    val pageTexts = (1..lastPage).map { page ->
        val prefix = "page-${page.toString().padStart(3, '0')}"
        val textFile = File(directory, "$prefix.txt")
        val failedFile = File(directory, "$prefix.failed")
        when {
            failedFile.exists() -> null
            textFile.exists() -> runCatching { textFile.readText(Charsets.UTF_8) }.getOrNull()
            else -> null
        }
    }
    return buildLuoMarkdown(pageTexts)
}

internal fun saveLuoScannerSession(context: Context, pages: List<Uri>, markdown: String) {
    val encoded = JSONArray().apply { pages.forEach { put(it.toString()) } }.toString()
    context.getSharedPreferences(MD_SCANNER_PREFS, Context.MODE_PRIVATE).edit()
        .putString(MD_SCANNER_PAGES_KEY, encoded).remove(MD_SCANNER_MARKDOWN_KEY).apply()
    saveLuoScannerMarkdown(context, markdown)
}

internal fun loadLuoScannerSession(context: Context): Pair<List<Uri>, String> {
    val prefs = context.getSharedPreferences(MD_SCANNER_PREFS, Context.MODE_PRIVATE)
    val pages = runCatching {
        val array = JSONArray(prefs.getString(MD_SCANNER_PAGES_KEY, "[]") ?: "[]")
        (0 until array.length()).mapNotNull { i -> runCatching { Uri.parse(array.getString(i)) }.getOrNull() }
            .filter { uri -> runCatching { context.contentResolver.openInputStream(uri)?.use { true } ?: false }.getOrDefault(false) }
            .take(MD_SCANNER_MAX_PAGES)
    }.getOrDefault(emptyList())
    val sessionFile = File(mdScannerStorageDirectory(context), "session.md")
    val savedMarkdown = runCatching { if (sessionFile.exists()) sessionFile.readText(Charsets.UTF_8) else "" }.getOrDefault("")
    val checkpointMarkdown = if (savedMarkdown.isEmpty()) loadLuoScannerPageCheckpoints(context, pages.size) else ""
    val legacyMarkdown = prefs.getString(MD_SCANNER_MARKDOWN_KEY, "") ?: ""
    val markdown = when {
        savedMarkdown.isNotEmpty() -> savedMarkdown
        checkpointMarkdown.isNotEmpty() -> checkpointMarkdown
        legacyMarkdown.isNotEmpty() -> legacyMarkdown.also { saveLuoScannerMarkdown(context, it) }
        else -> ""
    }
    if (legacyMarkdown.isNotEmpty()) prefs.edit().remove(MD_SCANNER_MARKDOWN_KEY).apply()
    return pages to markdown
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
    var pendingCameraUri by remember { mutableStateOf<Uri?>(null) }
    var pendingCameraFile by remember { mutableStateOf<File?>(null) }
    var markdownSaveJob by remember { mutableStateOf<Job?>(null) }
    var route by remember { mutableStateOf(LuoMdScannerRoute.Home) }
    var selectedPageIndex by remember { mutableStateOf(-1) }
    var showMarkdownPreview by remember { mutableStateOf(false) }
    var documentTitle by remember { mutableStateOf("Untitled document") }

    LaunchedEffect(Unit) {
        val restored = withContext(Dispatchers.IO) { loadLuoScannerSession(context) }
        pages.addAll(restored.first)
        markdown = restored.second
        documentTitle = context.getSharedPreferences(MD_SCANNER_PREFS, Context.MODE_PRIVATE)
            .getString("document_title", "Untitled document") ?: "Untitled document"
        if (pages.isNotEmpty()) {
            status = if (restored.second.isNotBlank()) {
                "Restored ${pages.size} saved page(s) and recovered OCR text."
            } else {
                "Restored ${pages.size} saved page(s)."
            }
        }
    }

    val picker = rememberLauncherForActivityResult(
        ActivityResultContracts.PickMultipleVisualMedia()
    ) { selected ->
        val uniqueSelected = selected.distinct()
        val accepted = uniqueSelected.take((MD_SCANNER_MAX_PAGES - pages.size).coerceAtLeast(0))
        val skippedByLimit = (uniqueSelected.size - accepted.size).coerceAtLeast(0)
        if (accepted.isEmpty()) {
            status = if (selected.isNotEmpty()) "This document already has 300 pages." else "No images selected."
        } else {
            scope.launch {
                val results = withContext(Dispatchers.IO) {
                    accepted.map { uri -> runCatching { persistLuoScannerPage(context, uri) } }
                }
                val stored = results.mapNotNull { it.getOrNull() }
                val failedCopies = results.count { it.isFailure }
                val oversizedCopies = results.count { result ->
                    result.exceptionOrNull()?.message?.contains("per-page import limit", ignoreCase = true) == true
                }
                val otherFailedCopies = (failedCopies - oversizedCopies).coerceAtLeast(0)
                pages.addAll(stored)
                markdownSaveJob?.cancel()
                markdown = ""
                saveLuoScannerSession(context, pages, markdown)
                status = when {
                    oversizedCopies > 0 && otherFailedCopies > 0 ->
                        "Added ${stored.size} page(s); $oversizedCopies exceeded the 64 MB per-page limit and $otherFailedCopies could not be copied."
                    oversizedCopies > 0 ->
                        "Added ${stored.size} page(s); $oversizedCopies exceeded the 64 MB per-page limit and were skipped."
                    failedCopies > 0 && skippedByLimit > 0 ->
                        "Added ${stored.size} page(s); $failedCopies images could not be copied and $skippedByLimit exceeded the 300-page limit."
                    failedCopies > 0 ->
                        "Added ${stored.size} page(s); $failedCopies could not be copied and were skipped. Please re-import those images."
                    skippedByLimit > 0 ->
                        "Added ${stored.size} page(s). The 300-page limit skipped $skippedByLimit selected image(s)."
                    else -> "Added ${stored.size} page(s). Saved for recovery."
                }
            }
        }
    }

    val camera = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { saved ->
        val uri = pendingCameraUri
        val captureFile = pendingCameraFile
        val captureSize = captureFile?.length() ?: 0L
        if (saved && uri != null && captureFile != null && captureSize in 1..MD_SCANNER_MAX_PAGE_BYTES && pages.size < MD_SCANNER_MAX_PAGES) {
            pages.add(uri)
            markdownSaveJob?.cancel()
            markdown = ""
            saveLuoScannerSession(context, pages, markdown)
            status = "Captured page ${pages.size}. Saved on this device."
        } else {
            captureFile?.delete()
            status = when {
                !saved -> "Capture cancelled."
                captureSize > MD_SCANNER_MAX_PAGE_BYTES -> "Captured image exceeds the 64 MB per-page limit and was discarded."
                pages.size >= MD_SCANNER_MAX_PAGES -> "The document reached its 300-page limit."
                else -> "Camera did not produce a readable image."
            }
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
            val directory = File(context.filesDir, "md-scanner-documents").apply {
                if (!exists() && !mkdirs()) throw IOException("Could not create the document storage folder.")
            }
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

    fun recognizePages() {
        if (pages.isEmpty() || isProcessing) return
        markdownSaveJob?.cancel()
        isProcessing = true
        progress = 0
        status = if (useArabicOcr) "Preparing offline Arabic + English recognition…" else "Preparing fast English recognition…"
        val snapshot = pages.toList()
        val selectedArabicOcr = useArabicOcr
        scope.launch {
            val result = runCatching {
                withContext(Dispatchers.IO) {
                    saveLuoScannerSession(context, snapshot, "")
                    val pageTexts = mutableListOf<String?>()
                    val failedPageNumbers = mutableListOf<Int>()
                    if (selectedArabicOcr) {
                        val dataPath = prepareLuoTesseractData(context)
                        val tess = TessBaseAPI()
                        if (!tess.init(dataPath, "ara+eng")) {
                            tess.recycle()
                            throw IOException("Arabic + English OCR models could not be initialized.")
                        }
                        try {
                            snapshot.forEachIndexed { index, uri ->
                                val extracted = runCatching {
                                    recognizeLuoTesseractPage(context, tess, uri)
                                }.getOrElse {
                                    failedPageNumbers += index + 1
                                    null
                                }
                                if (extracted.isNullOrBlank() && index + 1 !in failedPageNumbers) {
                                    failedPageNumbers += index + 1
                                }
                                pageTexts += extracted
                                saveLuoScannerPageCheckpoint(context, index + 1, extracted)
                                val checkpoint = buildLuoMarkdown(pageTexts)
                                withContext(Dispatchers.Main) {
                                    progress = index + 1
                                    markdown = checkpoint
                                    status = "Reading page ${index + 1} of ${snapshot.size} with Arabic + English OCR…"
                                }
                            }
                        } finally {
                            tess.recycle()
                        }
                    } else {
                        val recognizer = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
                        try {
                            snapshot.forEachIndexed { index, uri ->
                                val extracted = runCatching {
                                    val bitmap = decodeLuoScannerBitmap(context, uri)
                                    try {
                                        val image = InputImage.fromBitmap(bitmap, 0)
                                        Tasks.await(recognizer.process(image)).text.trim()
                                    } finally {
                                        bitmap.recycle()
                                    }
                                }.getOrElse {
                                    failedPageNumbers += index + 1
                                    null
                                }
                                if (extracted.isNullOrBlank() && index + 1 !in failedPageNumbers) {
                                    failedPageNumbers += index + 1
                                }
                                pageTexts += extracted
                                saveLuoScannerPageCheckpoint(context, index + 1, extracted)
                                val checkpoint = buildLuoMarkdown(pageTexts)
                                withContext(Dispatchers.Main) {
                                    progress = index + 1
                                    markdown = checkpoint
                                    status = "Reading page ${index + 1} of ${snapshot.size}…"
                                }
                            }
                        } finally {
                            recognizer.close()
                        }
                    }
                    buildLuoMarkdown(pageTexts) to failedPageNumbers.toList()
                }
            }
            if (result.isSuccess) {
                val (extracted, failedPageNumbers) = result.getOrThrow()
                val finalMarkdown = extracted.trim()
                withContext(Dispatchers.IO) { saveLuoScannerSession(context, snapshot, finalMarkdown) }
                markdown = finalMarkdown
                status = if (failedPageNumbers.isEmpty()) {
                    "Finished. Review and edit the extracted text before exporting."
                } else {
                    "Finished with OCR errors on page(s): ${failedPageNumbers.joinToString()}. Those pages are marked in the Markdown."
                }
            } else {
                val error = result.exceptionOrNull()
                status = "Text extraction failed: ${error?.message ?: "unknown error"}. Completed page results were saved for recovery."
            }
            isProcessing = false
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
                    MdAction(Icons.Rounded.TextSnippet, "Extract text", Modifier.weight(1f), enabled = pages.isNotEmpty() && !isProcessing, onClick = ::recognizePages)
                    MdAction(Icons.Rounded.SaveAlt, "Export .md", Modifier.weight(1f), enabled = markdown.isNotBlank() && !isProcessing, onClick = {
                        saveMarkdown.launch("Luo-Scan-${System.currentTimeMillis()}.md")
                    })
                }
                if (isProcessing) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp, color = MdBlue)
                        Text("Reading $progress / ${pages.size} pages on this device…", color = MdBlue, fontSize = 12.sp)
                    }
                }
            }
        }

        Spacer(Modifier.height(14.dp))
        Text(status, color = MdMuted, fontSize = 12.sp, modifier = Modifier.padding(horizontal = 4.dp))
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
                                    markdownSaveJob?.cancel()
                                    markdown = ""
                                    saveLuoScannerSession(context, pages, markdown)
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
                                    markdownSaveJob?.cancel()
                                    markdown = ""
                                    saveLuoScannerSession(context, pages, markdown)
                                }
                            )
                            Spacer(Modifier.size(12.dp))
                            Icon(
                                Icons.Rounded.Close,
                                "Remove page",
                                tint = MdMuted,
                                modifier = Modifier.size(18.dp).clickable(enabled = !isProcessing) {
                                    val removedPage = pages.removeAt(index)
                                    deleteLuoScannerPage(context, removedPage)
                                    markdownSaveJob?.cancel()
                                    markdown = ""
                                    saveLuoScannerSession(context, pages, markdown)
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
            onValueChange = { edited ->
                markdown = edited
                markdownSaveJob?.cancel()
                markdownSaveJob = scope.launch {
                    delay(350)
                    withContext(Dispatchers.IO) { saveLuoScannerMarkdown(context, edited) }
                }
            },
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

internal fun decodeLuoScannerBitmap(context: Context, uri: Uri): Bitmap {
    fun decodeWithBitmapFactory(): Bitmap {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        val boundsStream = context.contentResolver.openInputStream(uri)
            ?: throw IOException("Could not open page image URI: $uri")
        boundsStream.use { input -> BitmapFactory.decodeStream(input, null, bounds) }
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) {
            throw IOException("Unsupported or damaged image (decoder returned ${bounds.outWidth}x${bounds.outHeight}).")
        }
        var sampleSize = 1
        val longestSide = maxOf(bounds.outWidth, bounds.outHeight)
        while (longestSide / sampleSize > 2200) sampleSize *= 2
        val options = BitmapFactory.Options().apply { inSampleSize = sampleSize }
        return context.contentResolver.openInputStream(uri)?.use { input ->
            BitmapFactory.decodeStream(input, null, options)
        } ?: throw IOException("Could not decode page image.")
    }

    var exifAlreadyApplied = false
    val decoded = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
        try {
            val source = ImageDecoder.createSource(context.contentResolver, uri)
            ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
                val longestSide = maxOf(info.size.width, info.size.height)
                var sampleSize = 1
                while (longestSide / sampleSize > 2200) sampleSize *= 2
                decoder.setTargetSampleSize(sampleSize)
                decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                decoder.isMutableRequired = false
            }.also { exifAlreadyApplied = true }
        } catch (decodeError: Exception) {
            // Some OEM codecs reject otherwise readable images. Retry through the
            // legacy decoder rather than dropping the page; this path needs manual EXIF.
            try {
                decodeWithBitmapFactory()
            } catch (fallbackError: Exception) {
                throw IOException(
                    "Could not decode page image with ImageDecoder or BitmapFactory: ${decodeError.message}",
                    fallbackError
                )
            }
        }
    } else {
        decodeWithBitmapFactory()
    }

    // ImageDecoder applies EXIF orientation itself. BitmapFactory does not.
    val rotation = if (exifAlreadyApplied) 0 else runCatching {
        context.contentResolver.openInputStream(uri)?.use { input -> ExifInterface(input).rotationDegrees } ?: 0
    }.getOrDefault(0)
    if (rotation == 0) return decoded
    val matrix = Matrix().apply { postRotate(rotation.toFloat()) }
    val corrected = Bitmap.createBitmap(decoded, 0, 0, decoded.width, decoded.height, matrix, true)
    if (corrected !== decoded) decoded.recycle()
    return corrected
}

internal fun recognizeLuoTesseractPage(context: Context, tess: TessBaseAPI, uri: Uri): String {
    val original = decodeLuoScannerBitmap(context, uri)
    var normalized: Bitmap? = null
    try {
        if (original.width < 80 || original.height < 80) {
            throw IOException("The page image is too small to recognize reliably.")
        }

        var bestText = ""
        var bestScore = Int.MIN_VALUE
        var bestConfidence = 0
        var bestUsefulCharacters = 0

        fun evaluate(bitmap: Bitmap, modes: IntArray) {
            modes.forEach { mode ->
                tess.setPageSegMode(mode)
                tess.setImage(bitmap)
                val text = tess.getUTF8Text().orEmpty().trim()
                if (text.isNotBlank()) {
                    val isUsefulCharacter: (Char) -> Boolean = { char ->
                        char.isLetterOrDigit() || char in '\u0600'..'\u06FF'
                    }
                    val usefulCharacters = text.count(isUsefulCharacter)
                    val meaningfulWords = text.split(Regex("\\s+")).count { word ->
                        word.count(isUsefulCharacter) >= 2
                    }
                    val confidence = runCatching { tess.meanConfidence() }.getOrDefault(0).coerceIn(0, 100)

                    // Natural photos and textured surfaces often produce long OCR-like noise.
                    // Require multiple meaningful words and a reasonable confidence for pages;
                    // preserve a genuinely clear one-word sign only at exceptionally high confidence.
                    val enoughContent =
                        (meaningfulWords >= 2 && usefulCharacters >= 10 && confidence >= 60) ||
                        (meaningfulWords == 1 && usefulCharacters >= 5 && confidence >= 96)
                    if (!enoughContent) return@forEach

                    // Favor page coverage, then confidence; don't let one clean word
                    // outrank a much fuller page with slightly lower confidence.
                    val score = usefulCharacters * 20 + meaningfulWords.coerceAtMost(500) * 40 + confidence * 30
                    if (score > bestScore) {
                        bestScore = score
                        bestText = text
                        bestConfidence = confidence
                        bestUsefulCharacters = usefulCharacters
                    }
                }
            }
        }

        // Fast path: one automatic pass handles most clean camera and gallery pages.
        evaluate(original, intArrayOf(TessBaseAPI.PageSegMode.PSM_AUTO))

        // Expensive enhancement/segmentation passes are reserved for difficult pages.
        // This keeps long 100-300 page documents practical while preserving recovery
        // for dim, uneven, or unusually laid-out photos.
        val needsEnhancedPass = bestText.isBlank() || bestConfidence < 78 || bestUsefulCharacters < 60
        if (needsEnhancedPass) {
            normalized = Bitmap.createBitmap(original.width, original.height, Bitmap.Config.ARGB_8888)
            // Scan one row at a time instead of allocating a second full-frame IntArray.
            // Scanner pages can be large; this keeps enhancement's temporary pixel memory
            // proportional to image width rather than width * height.
            val row = IntArray(original.width)
            val histogram = IntArray(256)
            for (y in 0 until original.height) {
                original.getPixels(row, 0, original.width, 0, y, original.width, 1)
                for (color in row) {
                    val luminance = (AndroidColor.red(color) * 299 + AndroidColor.green(color) * 587 + AndroidColor.blue(color) * 114) / 1000
                    histogram[luminance]++
                }
            }
            val total = original.width * original.height
            val lowTarget = total / 100
            val highTarget = total - total / 100
            var cumulative = 0
            var low = 0
            var high = 255
            for (value in 0..255) {
                cumulative += histogram[value]
                if (cumulative >= lowTarget) { low = value; break }
            }
            cumulative = 0
            for (value in 0..255) {
                cumulative += histogram[value]
                if (cumulative >= highTarget) { high = value; break }
            }
            val range = (high - low).coerceAtLeast(1)
            for (y in 0 until original.height) {
                original.getPixels(row, 0, original.width, 0, y, original.width, 1)
                for (i in row.indices) {
                    val color = row[i]
                    val luminance = (AndroidColor.red(color) * 299 + AndroidColor.green(color) * 587 + AndroidColor.blue(color) * 114) / 1000
                    val adjusted = (((luminance - low) * 255f) / range).toInt().coerceIn(0, 255)
                    row[i] = AndroidColor.rgb(adjusted, adjusted, adjusted)
                }
                normalized.setPixels(row, 0, original.width, 0, y, original.width, 1)
            }
            evaluate(
                normalized,
                intArrayOf(
                    TessBaseAPI.PageSegMode.PSM_AUTO,
                    TessBaseAPI.PageSegMode.PSM_SINGLE_BLOCK,
                    TessBaseAPI.PageSegMode.PSM_SPARSE_TEXT
                )
            )
        }

        if (bestText.isBlank()) {
            throw IOException("No readable text was detected after original and enhanced OCR passes.")
        }
        return bestText
    } finally {
        // Tesseract4Android holds the last image and recognition result in native
        // memory. Clear after each page so long documents stay memory-bounded.
        runCatching { tess.clear() }
        normalized?.recycle()
        original.recycle()
    }
}

internal fun prepareLuoTesseractData(context: Context): String {
    val root = File(context.filesDir, "luo-md-tesseract")
    val tessdata = File(root, "tessdata")
    if (!tessdata.exists() && !tessdata.mkdirs()) {
        throw IOException("Could not create the offline OCR model directory.")
    }

    fun copyAssetAtomically(assetName: String, destination: File, expectedBytes: Long) {
        if (destination.exists() && destination.length() == expectedBytes) return
        val temporary = File(destination.parentFile, destination.name + ".tmp")
        try {
            FileOutputStream(temporary).use { output ->
                context.assets.open(assetName).use { input -> input.copyTo(output) }
                output.fd.sync()
            }
            if (temporary.length() != expectedBytes) {
                throw IOException("OCR model $assetName is incomplete (${temporary.length()} bytes; expected $expectedBytes).")
            }
            if (destination.exists() && !destination.delete()) {
                throw IOException("Could not replace an outdated OCR model.")
            }
            if (!temporary.renameTo(destination)) {
                temporary.copyTo(destination, overwrite = true)
                temporary.delete()
            }
            if (destination.length() != expectedBytes) {
                throw IOException("OCR model $assetName failed its final integrity check.")
            }
        } finally {
            temporary.delete()
        }
    }

    copyAssetAtomically("tessdata/ara.traineddata", File(tessdata, "ara.traineddata"), 1_432_056L)

    // The English model is split into small Git blobs; assemble and validate it before use.
    val englishModel = File(tessdata, "eng.traineddata")
    if (!englishModel.exists() || englishModel.length() != 4_113_088L) {
        val temporary = File(tessdata, "eng.traineddata.tmp")
        try {
            FileOutputStream(temporary).use { output ->
                (1..9).forEach { part ->
                    val assetName = "tessdata/eng.traineddata.part${part.toString().padStart(2, '0')}"
                    context.assets.open(assetName).use { input -> input.copyTo(output) }
                }
                output.fd.sync()
            }
            if (temporary.length() != 4_113_088L) {
                throw IOException("English OCR model assembly failed its integrity check.")
            }
            if (englishModel.exists() && !englishModel.delete()) {
                throw IOException("Could not replace an outdated English OCR model.")
            }
            if (!temporary.renameTo(englishModel)) {
                temporary.copyTo(englishModel, overwrite = true)
            }
            if (englishModel.length() != 4_113_088L) {
                throw IOException("English OCR model failed its final integrity check.")
            }
        } finally {
            temporary.delete()
        }
    }

    // Tesseract4Android expects the parent datapath to end with a separator.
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
