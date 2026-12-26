package com.luo.apps

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color as AndroidColor
import android.graphics.Matrix
import android.graphics.ImageDecoder
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.Build
import android.util.AtomicFile
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.togetherWith
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.material.icons.rounded.ArrowBack
import androidx.compose.material.icons.rounded.ArrowDownward
import androidx.compose.material.icons.rounded.ArrowUpward
import androidx.compose.material.icons.rounded.CameraAlt
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.DocumentScanner
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.SaveAlt
import androidx.compose.material.icons.rounded.TextSnippet
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.Checkbox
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
import androidx.compose.ui.text.input.PasswordVisualTransformation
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

private val MdBg get() = LuoThemeColor(Color(0xFF080A0F))
private val MdPanel get() = LuoThemeColor(Color(0xFF171D27))
private val MdText get() = LuoThemeColor(Color(0xFFEAF0F8))
private val MdMuted get() = LuoThemeColor(Color(0xFF8D9AAF))
private val MdBlue get() = LuoThemeColor(Color(0xFF82B9FF))
private const val MD_SCANNER_MAX_PAGES = 300
internal const val MD_SCANNER_MAX_PAGE_BYTES = 64L * 1024L * 1024L

class LuoScannerActivity : ComponentActivity() {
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
                LuoGlassBackdrop { LuoScannerScreen(onClose = ::finish) }
            }
        }
    }
}

private enum class LuoMdScannerRoute { Home, Library, Pages, Editor, Insights, History, Compare, Tools, Export, Settings, PageDetail }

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
    if (LuoScannerVersionStore.isPageReferenced(context, page.toString())) return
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
    writeLuoScannerAtomicFile(File(directory, "session.md"), markdown)
}

internal fun saveLuoScannerPageCheckpoint(context: Context, pageNumber: Int, text: String?, documentId: String = "default") {
    val root = File(mdScannerStorageDirectory(context), "ocr-page-checkpoints")
    val directory = (if (documentId == "default") root else File(root, documentId)).apply { if (!exists()) mkdirs() }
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

private fun loadLuoScannerPageCheckpoints(context: Context, pageCount: Int, documentId: String = "default"): String {
    val root = File(mdScannerStorageDirectory(context), "ocr-page-checkpoints")
    val directory = if (documentId == "default") root else File(root, documentId)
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

internal fun loadLuoScannerSession(context: Context, documentId: String = "default"): Pair<List<Uri>, String> {
    val prefs = context.getSharedPreferences(MD_SCANNER_PREFS, Context.MODE_PRIVATE)
    val pages = runCatching {
        val array = JSONArray(prefs.getString(MD_SCANNER_PAGES_KEY, "[]") ?: "[]")
        (0 until array.length()).mapNotNull { i -> runCatching { Uri.parse(array.getString(i)) }.getOrNull() }
            .filter { uri -> runCatching { context.contentResolver.openInputStream(uri)?.use { true } ?: false }.getOrDefault(false) }
            .take(MD_SCANNER_MAX_PAGES)
    }.getOrDefault(emptyList())
    val sessionFile = File(mdScannerStorageDirectory(context), "session.md")
    val savedMarkdown = runCatching { if (sessionFile.exists()) sessionFile.readText(Charsets.UTF_8) else "" }.getOrDefault("")
    val checkpointMarkdown = if (savedMarkdown.isEmpty()) loadLuoScannerPageCheckpoints(context, pages.size, documentId) else ""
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
private fun LuoScannerScreen(onClose: () -> Unit) {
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
    var splitEditorPreview by remember { mutableStateOf(false) }
    var showFindReplace by remember { mutableStateOf(false) }
    var findText by remember { mutableStateOf("") }
    var replaceText by remember { mutableStateOf("") }
    var undoHistory by remember { mutableStateOf(listOf<String>()) }
    var redoHistory by remember { mutableStateOf(listOf<String>()) }
    var documentTitle by remember { mutableStateOf("Untitled document") }
    var selectedPageOcr by remember { mutableStateOf<String?>(null) }
    val documents = remember { mutableStateListOf<LuoScannerDocument>() }
    var activeDocumentId by remember { mutableStateOf("") }
    var librarySearch by remember { mutableStateOf("") }
    var libraryFolder by remember { mutableStateOf("General") }
    var libraryView by remember { mutableStateOf("all") }
    var showReminderApproval by remember { mutableStateOf(false) }
    var selectedCompareVersion by remember { mutableStateOf<LuoScannerVersion?>(null) }
    var showExportPreview by remember { mutableStateOf(false) }
    var reminderTitle by remember { mutableStateOf("Review " + documentTitle) }

    LaunchedEffect(Unit) {
        val prefs = context.getSharedPreferences(MD_SCANNER_PREFS, Context.MODE_PRIVATE)
        val requestedDocumentId = (context as? LuoScannerActivity)?.intent?.getStringExtra(LuoDocumentWorkspace.EXTRA_DOCUMENT_ID)
        val restoreDocumentId = requestedDocumentId ?: (prefs.getString("active_document_id", "default") ?: "default")
        val restored = withContext(Dispatchers.IO) { loadLuoScannerSession(context, restoreDocumentId) }
        val stored = withContext(Dispatchers.IO) { LuoScannerLibrary.load(context) }
        if (stored.isEmpty()) {
            documentTitle = prefs.getString("document_title", "Untitled document") ?: "Untitled document"
            pages.addAll(restored.first)
            markdown = restored.second
            val migrated = LuoScannerLibrary.create(documentTitle).copy(
                markdown = markdown,
                pages = pages.map(Uri::toString)
            )
            documents.add(migrated)
            activeDocumentId = migrated.id
            withContext(Dispatchers.IO) { LuoScannerLibrary.save(context, documents.toList()) }
        } else {
            documents.addAll(stored)
            val requestedId = requestedDocumentId ?: prefs.getString("active_document_id", null)
            val active = stored.firstOrNull { it.id == requestedId && !it.trashed }
                ?: stored.filterNot { it.trashed }.maxByOrNull { it.updatedAt }
            if (active != null) {
                activeDocumentId = active.id
                documentTitle = active.title
                markdown = active.markdown
                pages.addAll(active.pageUris().filter { uri ->
                    runCatching { context.contentResolver.openInputStream(uri)?.use { true } ?: false }.getOrDefault(false)
                }.take(MD_SCANNER_MAX_PAGES))
            } else {
                val fresh = LuoScannerLibrary.create()
                documents.add(fresh)
                activeDocumentId = fresh.id
            }
        }
        prefs.edit().putString("active_document_id", activeDocumentId).putString("document_title", documentTitle).apply()
        if (pages.isNotEmpty()) {
            status = if (markdown.isNotBlank()) "Restored ${pages.size} saved page(s) and recovered OCR text."
                else "Restored ${pages.size} saved page(s)."
        }
        val requestedPageNumber = (context as? LuoScannerActivity)?.intent?.getIntExtra(LuoDocumentWorkspace.EXTRA_PAGE_NUMBER, -1) ?: -1
        if (requestedPageNumber in 1..pages.size) {
            selectedPageIndex = requestedPageNumber - 1
            route = LuoMdScannerRoute.PageDetail
        }
    }

    fun persistCurrentDocument() {
        if (activeDocumentId.isBlank()) return
        val index = documents.indexOfFirst { it.id == activeDocumentId }
        if (index < 0) return
        val current = documents[index].copy(
            title = documentTitle.ifBlank { "Untitled document" },
            folder = libraryFolder.ifBlank { "General" },
            markdown = markdown,
            pages = pages.map(Uri::toString),
            updatedAt = System.currentTimeMillis()
        )
        documents[index] = current
        context.getSharedPreferences(MD_SCANNER_PREFS, Context.MODE_PRIVATE).edit()
            .putString("active_document_id", activeDocumentId)
            .putString("document_title", documentTitle).apply()
        runCatching { LuoScannerLibrary.save(context, documents.toList()) }
    }

    fun openLibraryDocument(document: LuoScannerDocument) {
        persistCurrentDocument()
        if (document.trashed) return
        activeDocumentId = document.id
        documentTitle = document.title
        libraryFolder = document.folder
        markdown = document.markdown
        pages.clear()
        pages.addAll(document.pageUris().filter { uri ->
            runCatching { context.contentResolver.openInputStream(uri)?.use { true } ?: false }.getOrDefault(false)
        }.take(MD_SCANNER_MAX_PAGES))
        saveLuoScannerSession(context, pages, markdown)
        context.getSharedPreferences(MD_SCANNER_PREFS, Context.MODE_PRIVATE).edit()
            .putString("active_document_id", activeDocumentId).putString("document_title", documentTitle).apply()
        route = LuoMdScannerRoute.Home
        status = "Opened ${document.title}."
    }

    fun createLibraryDocument() {
        persistCurrentDocument()
        val created = LuoScannerLibrary.create("Untitled document", libraryFolder.ifBlank { "General" })
        documents.add(0, created)
        activeDocumentId = created.id
        documentTitle = created.title
        markdown = ""
        pages.clear()
        saveLuoScannerSession(context, pages, markdown)
        runCatching { LuoScannerLibrary.save(context, documents.toList()) }
        route = LuoMdScannerRoute.Home
        status = "New document created."
    }

    LaunchedEffect(activeDocumentId, documentTitle, markdown, pages.toList()) {
        if (activeDocumentId.isNotBlank()) {
            delay(450)
            persistCurrentDocument()
            withContext(Dispatchers.IO) { saveLuoScannerSession(context, pages.toList(), markdown) }
        }
    }

    val advancedScan = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        if (result.resultCode == android.app.Activity.RESULT_OK) {
            val received = result.data?.getStringArrayListExtra(DocumentScanActivity.EXTRA_SCANNER_HANDOFF_PAGES).orEmpty()
                .mapNotNull { raw -> runCatching { Uri.parse(raw) }.getOrNull() }
                .filter { uri -> runCatching { context.contentResolver.openInputStream(uri)?.use { true } ?: false }.getOrDefault(false) }
            val accepted = received.take((MD_SCANNER_MAX_PAGES - pages.size).coerceAtLeast(0))
            pages.addAll(accepted)
            markdown = ""
            saveLuoScannerSession(context, pages, markdown)
            persistCurrentDocument()
            status = if (accepted.isNotEmpty()) "Imported ${accepted.size} enhanced page(s) from Scan Studio."
                else "Scan Studio returned no readable pages or this document is full."
            route = LuoMdScannerRoute.Pages
        }
    }

    fun openAdvancedScanStudio() {
        if (isProcessing) return
        advancedScan.launch(Intent(context, DocumentScanActivity::class.java).putExtra(DocumentScanActivity.EXTRA_SCANNER_HANDOFF, true))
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

    var pendingExportFormat by remember { mutableStateOf("md") }
    var showSecureExportDialog by remember { mutableStateOf(false) }
    var secureExportRequested by remember { mutableStateOf(false) }
    var secureExportPassword by remember { mutableStateOf("") }
    var secureExportConfirm by remember { mutableStateOf("") }
    val saveSecureExport = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { destination ->
        if (destination != null) {
            val password = secureExportPassword.toCharArray()
            val document = markdown
            val title = documentTitle
            val count = pages.size
            scope.launch {
                val saved = withContext(Dispatchers.IO) {
                    runCatching {
                        val plain = LuoScannerExporter.export(pendingExportFormat, title, document, count)
                        val encrypted = LuoScannerSecureExport.encrypt(plain, password)
                        context.contentResolver.openOutputStream(destination, "wt")?.use { it.write(encrypted) }
                            ?: throw IOException("Could not open the selected secure-export destination.")
                    }
                }
                status = if (saved.isSuccess) "Password-protected .luosec export created. Keep the password safe; it cannot be recovered."
                    else "Secure export failed: " + (saved.exceptionOrNull()?.message ?: "unknown error")
                secureExportPassword = ""
                secureExportConfirm = ""
            }
        } else {
            secureExportPassword = ""
            secureExportConfirm = ""
        }
    }
    val saveExport = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("*/*")
    ) { destination ->
        if (destination != null) {
            val document = markdown
            val format = pendingExportFormat
            val title = documentTitle
            val count = pages.size
            scope.launch {
                val saved = withContext(Dispatchers.IO) {
                    runCatching {
                        val bytes = LuoScannerExporter.export(format, title, document, count)
                        context.contentResolver.openOutputStream(destination, "wt")?.use { it.write(bytes) }
                            ?: throw IOException("Could not open the selected destination.")
                    }
                }
                status = if (saved.isSuccess) {
                    "Exported ${format.uppercase()} successfully."
                } else {
                    "Export failed: ${saved.exceptionOrNull()?.message ?: "unknown error"}"
                }
            }
        }
    }

    fun exportAs(format: String) {
        pendingExportFormat = format
        secureExportRequested = false
        showExportPreview = true
    }

    fun savePreparedExport() {
        if (!showExportPreview || markdown.isBlank()) return
        showExportPreview = false
        if (secureExportRequested) {
            secureExportRequested = false
            secureExportPassword = ""
            secureExportConfirm = ""
            showSecureExportDialog = true
            return
        }
        val extension = pendingExportFormat.lowercase()
        val safeName = documentTitle.trim().ifBlank { "Luo-Scan" }.replace(Regex("[^A-Za-z0-9_-]+"), "-")
        saveExport.launch("$safeName.$extension")
    }

    fun updateMarkdownContent(updated: String) {
        if (updated == markdown) return
        undoHistory = (undoHistory + markdown).takeLast(100)
        redoHistory = emptyList()
        markdown = updated
        markdownSaveJob?.cancel()
        markdownSaveJob = scope.launch {
            delay(350)
            withContext(Dispatchers.IO) { saveLuoScannerMarkdown(context, updated) }
        }
    }

    fun undoMarkdownEdit() {
        val previous = undoHistory.lastOrNull() ?: return
        redoHistory = (redoHistory + markdown).takeLast(100)
        undoHistory = undoHistory.dropLast(1)
        markdown = previous
        scope.launch(Dispatchers.IO) { saveLuoScannerMarkdown(context, previous) }
    }

    fun redoMarkdownEdit() {
        val next = redoHistory.lastOrNull() ?: return
        undoHistory = (undoHistory + markdown).takeLast(100)
        redoHistory = redoHistory.dropLast(1)
        markdown = next
        scope.launch(Dispatchers.IO) { saveLuoScannerMarkdown(context, next) }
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
        status = if (useArabicOcr) "Preparing offline Arabic + English recognition…" else "Preparing fast OCR with offline fallback…"
        val snapshot = pages.toList()
        val selectedArabicOcr = useArabicOcr
        scope.launch {
            val result = runCatching {
                withContext(Dispatchers.IO) {
                    File(File(mdScannerStorageDirectory(context), "ocr-page-checkpoints"), activeDocumentId).deleteRecursively()
                    saveLuoScannerSession(context, snapshot, "")
                    val pageTexts = mutableListOf<String?>()
                    val failedPageNumbers = mutableListOf<Int>()
                    val seenPageFingerprints = mutableMapOf<String, Int>()
                    var usedOfflineFallback = false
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
                                val reviewedText = extracted?.let { text ->
                                    val fingerprint = text.lowercase().replace(Regex("[^\\p{L}\\p{N}]"), "")
                                    val previousPage = if (fingerprint.length >= 60) seenPageFingerprints.putIfAbsent(fingerprint, index + 1) else null
                                    if (previousPage != null) "[Possible duplicate content — matches page $previousPage]\n$text" else text
                                }
                                pageTexts += reviewedText
                                saveLuoScannerPageCheckpoint(context, index + 1, reviewedText, activeDocumentId)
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
                        // Play Services may be absent on some Android builds. In that
                        // case skip ML Kit entirely and use the bundled offline OCR.
                        val recognizer = runCatching {
                            TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
                        }.getOrNull()
                        var fallbackTess: TessBaseAPI? = null
                        var mlKitUnavailable = recognizer == null

                        fun recognizeWithOfflineFallback(uri: Uri): String {
                            val tess = fallbackTess ?: TessBaseAPI().also { candidate ->
                                val dataPath = prepareLuoTesseractData(context)
                                if (!candidate.init(dataPath, "ara+eng")) {
                                    candidate.recycle()
                                    throw IOException("Offline Arabic + English OCR could not be initialized.")
                                }
                                fallbackTess = candidate
                            }
                            return recognizeLuoTesseractPage(context, tess, uri)
                        }

                        try {
                            snapshot.forEachIndexed { index, uri ->
                                val fastText = if (mlKitUnavailable || recognizer == null) null else runCatching {
                                    val bitmap = decodeLuoScannerBitmap(context, uri)
                                    try {
                                        val image = InputImage.fromBitmap(bitmap, 0)
                                        Tasks.await(recognizer.process(image)).text.trim()
                                    } finally {
                                        bitmap.recycle()
                                    }
                                }.onFailure {
                                    // The Play Services model may still be downloading, or
                                    // Google Play Services may be unavailable on this device.
                                    mlKitUnavailable = true
                                }.getOrNull()?.takeIf { it.isNotBlank() }

                                val extracted = fastText ?: runCatching {
                                    usedOfflineFallback = true
                                    recognizeWithOfflineFallback(uri)
                                }.getOrElse {
                                    failedPageNumbers += index + 1
                                    null
                                }

                                if (extracted.isNullOrBlank() && index + 1 !in failedPageNumbers) {
                                    failedPageNumbers += index + 1
                                }
                                val reviewedText = extracted?.let { text ->
                                    val fingerprint = text.lowercase().replace(Regex("[^\\p{L}\\p{N}]"), "")
                                    val previousPage = if (fingerprint.length >= 60) seenPageFingerprints.putIfAbsent(fingerprint, index + 1) else null
                                    if (previousPage != null) "[Possible duplicate content — matches page $previousPage]\n$text" else text
                                }
                                pageTexts += reviewedText
                                saveLuoScannerPageCheckpoint(context, index + 1, reviewedText, activeDocumentId)
                                val checkpoint = buildLuoMarkdown(pageTexts)
                                withContext(Dispatchers.Main) {
                                    progress = index + 1
                                    markdown = checkpoint
                                    status = if (usedOfflineFallback) {
                                        "Reading page ${index + 1} of ${snapshot.size} with offline Arabic + English fallback…"
                                    } else {
                                        "Reading page ${index + 1} of ${snapshot.size} with fast OCR…"
                                    }
                                }
                            }
                        } finally {
                            recognizer?.close()
                            fallbackTess?.recycle()
                        }
                    }
                    Triple(buildLuoMarkdown(pageTexts), failedPageNumbers.toList(), usedOfflineFallback)
                }
            }
            if (result.isSuccess) {
                val (extracted, failedPageNumbers, usedOfflineFallback) = result.getOrThrow()
                val finalMarkdown = extracted.trim()
                withContext(Dispatchers.IO) { saveLuoScannerSession(context, snapshot, finalMarkdown) }
                markdown = finalMarkdown
                status = if (failedPageNumbers.isEmpty()) {
                    if (usedOfflineFallback) "Finished. Some pages used offline Arabic + English fallback; review the extracted text before exporting." else "Finished. Review and edit the extracted text before exporting."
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

    val pageCount = pages.size
    val wordCount = markdown.trim().split(Regex("\\s+")).count { it.isNotBlank() }
    val workspaceTask = when {
        isProcessing -> "RECOGNIZING TEXT"
        route == LuoMdScannerRoute.Compare -> "COMPARING VERSIONS"
        route == LuoMdScannerRoute.History -> "RESTORING A SNAPSHOT"
        route == LuoMdScannerRoute.Export -> "PREPARING EXPORT"
        route == LuoMdScannerRoute.Editor -> "EDITING DOCUMENT"
        pageCount == 0 -> "CAPTURING PAGES"
        markdown.isBlank() -> "EXTRACTING TEXT"
        else -> "REVIEWING DOCUMENT"
    }
    val pageTitle = when (route) {
        LuoMdScannerRoute.Home -> "Workspace"
        LuoMdScannerRoute.Library -> "Document library"
        LuoMdScannerRoute.Pages -> "Pages"
        LuoMdScannerRoute.Editor -> "Markdown editor"
        LuoMdScannerRoute.Insights -> "Document intelligence"
        LuoMdScannerRoute.History -> "Version history"
        LuoMdScannerRoute.Compare -> "Document comparison"
        LuoMdScannerRoute.Tools -> "Professional tools"
        LuoMdScannerRoute.Export -> "Export document"
        LuoMdScannerRoute.Settings -> "Scanner settings"
        LuoMdScannerRoute.PageDetail -> "Page " + (selectedPageIndex + 1)
    }

    Column(Modifier.fillMaxSize().background(Color.Transparent).animateContentSize()) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Surface(Modifier.size(42.dp).clickable {
                if (route == LuoMdScannerRoute.Home) onClose()
                else route = when (route) {
                    LuoMdScannerRoute.PageDetail -> LuoMdScannerRoute.Pages
                    LuoMdScannerRoute.Export -> LuoMdScannerRoute.Editor
                    else -> LuoMdScannerRoute.Home
                }
            }, CircleShape, color = LuoThemeColor(Color(0x22FFFFFF))) {
                Box(contentAlignment = Alignment.Center) { Icon(Icons.Rounded.ArrowBack, "Back", tint = MdText) }
            }
            Column(Modifier.weight(1f).padding(start = 12.dp)) {
                Text("LUO SCANNER", color = MdText, fontSize = 13.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.8.sp)
                Text(pageTitle, color = MdMuted, fontSize = 11.sp)
            }
            Icon(Icons.Rounded.Description, null, tint = MdBlue, modifier = Modifier.size(25.dp))
        }

        androidx.compose.animation.AnimatedContent(
            targetState = route to activeDocumentId,
            transitionSpec = {
                (fadeIn(animationSpec = tween(360)) + scaleIn(initialScale = 0.965f, animationSpec = tween(360))) togetherWith
                    fadeOut(animationSpec = tween(190))
            },
            modifier = Modifier.weight(1f).fillMaxWidth(),
            label = "cinematic-document-opening"
        ) { routeAndDocument ->
            val activeRoute = routeAndDocument.first
            Column(Modifier.fillMaxSize()) {
                when (activeRoute) {
            LuoMdScannerRoute.Home -> {
                Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 18.dp, vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp)) {
                    Surface(
                        color = LuoThemeColor(Color(0xFF111722)),
                        shape = RoundedCornerShape(28.dp),
                        border = androidx.compose.foundation.BorderStroke(1.dp, LuoThemeColor(Color(0x5582B9FF))),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text("LIQUID PAPER STUDIO", color = MdBlue, fontSize = 10.sp, letterSpacing = 1.7.sp, modifier = Modifier.weight(1f))
                                Surface(color = LuoThemeColor(Color(0x332E5D8E)), shape = RoundedCornerShape(30.dp)) {
                                    Text("PRIVATE WORKSPACE", color = MdBlue, fontSize = 8.sp, modifier = Modifier.padding(horizontal = 9.dp, vertical = 5.dp))
                                }
                            }
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Column(Modifier.weight(1f)) {
                                    Text("Scan it. Read it. Own the text.", color = MdText, fontSize = 25.sp, fontWeight = FontWeight.SemiBold, lineHeight = 31.sp)
                                    Text("Turn camera pages and existing photos into editable Markdown — with offline Arabic and English OCR.", color = MdMuted, fontSize = 13.sp, lineHeight = 19.sp, modifier = Modifier.padding(top = 6.dp))
                                }
                                Surface(color = LuoThemeColor(Color(0xFFE8EDF4)), shape = RoundedCornerShape(13.dp), modifier = Modifier.size(width = 76.dp, height = 96.dp)) {
                                    Column(Modifier.padding(9.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                                        Box(Modifier.fillMaxWidth().height(4.dp).background(LuoThemeColor(Color(0xFF82B9FF)), RoundedCornerShape(4.dp)))
                                        repeat(5) { index -> Box(Modifier.fillMaxWidth(if (index == 2) 0.62f else 0.92f).height(3.dp).background(LuoThemeColor(Color(0xFF9AA6B6)), RoundedCornerShape(4.dp))) }
                                        Spacer(Modifier.weight(1f))
                                        Text("LUO", color = LuoThemeColor(Color(0xFF253348)), fontSize = 9.sp, fontWeight = FontWeight.Bold)
                                    }
                                }
                            }
                            OutlinedTextField(value = documentTitle, onValueChange = {
                                documentTitle = it.take(80)
                                context.getSharedPreferences(MD_SCANNER_PREFS, Context.MODE_PRIVATE).edit().putString("document_title", documentTitle).apply()
                            }, modifier = Modifier.fillMaxWidth(), singleLine = true, label = { Text("Document name") },
                                textStyle = MaterialTheme.typography.bodyMedium.copy(color = MdText))
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text("$pageCount / $MD_SCANNER_MAX_PAGES pages", color = MdText, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                                Spacer(Modifier.weight(1f))
                                Text("$wordCount words", color = MdMuted, fontSize = 12.sp)
                            }
                            if (isProcessing) {
                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                    CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp, color = MdBlue)
                                    Text("Recognizing page $progress of $pageCount…", color = MdBlue, fontSize = 12.sp)
                                }
                            }
                        }
                    }
                    Surface(color = LuoThemeColor(Color(0xFF101722)), shape = RoundedCornerShape(18.dp), border = androidx.compose.foundation.BorderStroke(1.dp, LuoThemeColor(Color(0x3382B9FF))), modifier = Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(15.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text("WORKSPACE ADAPTED FOR · $workspaceTask", color = MdBlue, fontSize = 9.sp, letterSpacing = 1.2.sp)
                            Text(when {
                                isProcessing -> "Recognition is running. Your next step will appear here when it finishes."
                                pageCount == 0 -> "Start with a clean capture. The scan workspace prioritizes camera and page import."
                                markdown.isBlank() -> "Your pages are ready. Extract their text before moving into editing and export."
                                else -> "Your document is ready to review. Editing, comparison and export are now prioritized."
                            }, color = MdMuted, fontSize = 12.sp, lineHeight = 17.sp)
                            when {
                                isProcessing -> Row(verticalAlignment = Alignment.CenterVertically) {
                                    CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp, color = MdBlue)
                                    Spacer(Modifier.width(8.dp))
                                    Text("Working on page $progress of $pageCount", color = MdText, fontSize = 12.sp)
                                }
                                pageCount == 0 -> MdAction(Icons.Rounded.DocumentScanner, "Start scanning", Modifier.fillMaxWidth(), onClick = ::openAdvancedScanStudio)
                                markdown.isBlank() -> MdAction(Icons.Rounded.TextSnippet, "Extract text from $pageCount pages", Modifier.fillMaxWidth(), enabled = !isProcessing, onClick = ::recognizePages)
                                else -> Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    MdAction(Icons.Rounded.EditNote, "Continue editing", Modifier.weight(1f), onClick = { route = LuoMdScannerRoute.Editor })
                                    MdAction(Icons.Rounded.SaveAlt, "Prepare export", Modifier.weight(1f), onClick = { route = LuoMdScannerRoute.Export })
                                }
                            }
                        }
                    }
                    MdAction(Icons.Rounded.FolderOpen, "Open document library", Modifier.fillMaxWidth(), enabled = !isProcessing, onClick = { persistCurrentDocument(); route = LuoMdScannerRoute.Library })
                    MdAction(Icons.Rounded.DocumentScanner, "Professional Scan Studio", Modifier.fillMaxWidth(), enabled = !isProcessing, onClick = ::openAdvancedScanStudio)
                    MdAction(Icons.Rounded.TextSnippet, "Document intelligence", Modifier.fillMaxWidth(), enabled = markdown.isNotBlank(), onClick = { route = LuoMdScannerRoute.Insights })
                    MdAction(Icons.Rounded.AutoAwesome, "Ask this document in Luo AI", Modifier.fillMaxWidth(), enabled = markdown.isNotBlank(), onClick = {
                        persistCurrentDocument()
                        context.startActivity(LuoDocumentWorkspace.openInAi(context, activeDocumentId))
                    })
                    MdAction(Icons.Rounded.History, "Document time machine", Modifier.fillMaxWidth(), enabled = activeDocumentId.isNotBlank(), onClick = { persistCurrentDocument(); route = LuoMdScannerRoute.History })
                    MdAction(Icons.Rounded.Build, "Professional document tools", Modifier.fillMaxWidth(), onClick = { route = LuoMdScannerRoute.Tools })
                    MdAction(Icons.Rounded.FolderOpen, "Open visual collection in Luo Files", Modifier.fillMaxWidth(), onClick = {
                        persistCurrentDocument()
                        context.startActivity(Intent(context, FilesActivity::class.java).putExtra(LuoDocumentWorkspace.EXTRA_DOCUMENT_ID, activeDocumentId))
                    })
                    Text("QUICK ACTIONS", color = MdMuted, fontSize = 10.sp, letterSpacing = 1.4.sp)
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        MdAction(Icons.Rounded.CameraAlt, "Scan page", Modifier.weight(1f), enabled = !isProcessing, onClick = {
                            route = LuoMdScannerRoute.Pages
                            capturePage()
                        })
                        MdAction(Icons.Rounded.Image, "Import photos", Modifier.weight(1f), enabled = !isProcessing, onClick = {
                            route = LuoMdScannerRoute.Pages
                            picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                        })
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        MdAction(Icons.Rounded.Description, "Manage pages", Modifier.weight(1f), enabled = pageCount > 0, onClick = { route = LuoMdScannerRoute.Pages })
                        MdAction(Icons.Rounded.TextSnippet, "Edit Markdown", Modifier.weight(1f), enabled = markdown.isNotBlank(), onClick = { route = LuoMdScannerRoute.Editor })
                    }
                    Surface(color = MdPanel, shape = RoundedCornerShape(20.dp), modifier = Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text("CURRENT SESSION", color = MdMuted, fontSize = 10.sp, letterSpacing = 1.3.sp)
                            Text(when {
                                isProcessing -> "Text recognition is running"
                                markdown.isNotBlank() -> "Markdown is ready to review"
                                pageCount > 0 -> "Pages saved on this device"
                                else -> "Ready for your first scan"
                            }, color = MdText, fontSize = 17.sp, fontWeight = FontWeight.Medium)
                            Text(status, color = MdMuted, fontSize = 12.sp, lineHeight = 17.sp)
                            if (pageCount > 0 && markdown.isBlank()) {
                                MdAction(Icons.Rounded.TextSnippet, "Extract text from $pageCount pages", Modifier.fillMaxWidth(), enabled = !isProcessing, onClick = ::recognizePages)
                            }
                            if (markdown.isNotBlank()) {
                                MdAction(Icons.Rounded.SaveAlt, "Open export options", Modifier.fillMaxWidth(), enabled = !isProcessing, onClick = { route = LuoMdScannerRoute.Export })
                            }
                        }
                    }
                    Surface(color = LuoThemeColor(Color(0xFF101722)), shape = RoundedCornerShape(20.dp), modifier = Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text("BUILT FOR LONG DOCUMENTS", color = MdBlue, fontSize = 10.sp, letterSpacing = 1.3.sp)
                            Text("Offline OCR • Arabic + English • Up to 300 pages • Automatic recovery", color = MdText, fontSize = 13.sp, lineHeight = 20.sp)
                            Text("Imported originals are copied into Luo's private app storage. Recognition runs one page at a time to keep memory use controlled.", color = MdMuted, fontSize = 11.sp, lineHeight = 17.sp)
                        }
                    }
                }
            }

            LuoMdScannerRoute.Library -> {
                Column(Modifier.weight(1f).fillMaxWidth().padding(horizontal = 18.dp, vertical = 8.dp)) {
                    Surface(color = MdPanel, shape = RoundedCornerShape(20.dp), modifier = Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(9.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Column(Modifier.weight(1f)) {
                                    Text("YOUR DOCUMENTS", color = MdBlue, fontSize = 10.sp, letterSpacing = 1.3.sp)
                                    Text("${documents.count { !it.trashed && !it.archived }} active · ${documents.count { it.trashed }} in trash", color = MdMuted, fontSize = 12.sp)
                                }
                                TextButtonLike("+ New") { createLibraryDocument() }
                            }
                            OutlinedTextField(value = librarySearch, onValueChange = { librarySearch = it }, modifier = Modifier.fillMaxWidth(), singleLine = true, label = { Text("Search titles and extracted text") })
                            OutlinedTextField(value = libraryFolder, onValueChange = { libraryFolder = it.take(48) }, modifier = Modifier.fillMaxWidth(), singleLine = true, label = { Text("Folder / collection name") })
                            Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                                listOf("all" to "All", "favorites" to "Favorites", "archive" to "Archive", "trash" to "Trash").forEach { (key, label) ->
                                    TextButtonLike(if (libraryView == key) "• $label" else label) { libraryView = key }
                                }
                            }
                        }
                    }
                    val visibleDocuments = documents.filter { document ->
                        val categoryMatches = when (libraryView) {
                            "favorites" -> document.favorite && !document.trashed && !document.archived
                            "archive" -> document.archived && !document.trashed
                            "trash" -> document.trashed
                            else -> !document.trashed && !document.archived
                        }
                        categoryMatches && (librarySearch.isBlank() || document.title.contains(librarySearch, true) ||
                            document.markdown.contains(librarySearch, true) || document.folder.contains(librarySearch, true) ||
                            document.tags.any { it.contains(librarySearch, true) })
                    }.sortedByDescending { it.updatedAt }
                    if (visibleDocuments.isEmpty()) {
                        Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                            Surface(color = MdPanel, shape = RoundedCornerShape(24.dp), border = androidx.compose.foundation.BorderStroke(1.dp, LuoThemeColor(Color(0x3382B9FF)))) {
                                Column(Modifier.fillMaxWidth().padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(9.dp)) {
                                    Icon(Icons.Rounded.Description, null, tint = MdBlue, modifier = Modifier.size(42.dp))
                                    Text("Your paper library starts here", color = MdText, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
                                    Text("Create a document or scan your first page. Collections, tags and revision history will appear here.", color = MdMuted, fontSize = 12.sp)
                                    TextButtonLike("Create first document") { createLibraryDocument() }
                                }
                            }
                        }
                    } else {
                        LazyColumn(Modifier.weight(1f).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(9.dp)) {
                            itemsIndexed(visibleDocuments, key = { _, item -> item.id }) { _, document ->
                                Surface(color = MdPanel, shape = RoundedCornerShape(16.dp), modifier = Modifier.fillMaxWidth()) {
                                    Column(Modifier.padding(13.dp), verticalArrangement = Arrangement.spacedBy(7.dp)) {
                                        Row(verticalAlignment = Alignment.CenterVertically) {
                                            Surface(color = LuoThemeColor(Color(0xFFE8EDF4)), shape = RoundedCornerShape(9.dp), modifier = Modifier.size(width = 48.dp, height = 62.dp)) {
                                                if (document.pages.isNotEmpty()) {
                                                    AsyncImage(model = document.pageUris().firstOrNull(), contentDescription = "Document page preview", modifier = Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                                                } else {
                                                    Column(Modifier.padding(7.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                                        Box(Modifier.fillMaxWidth().height(3.dp).background(LuoThemeColor(Color(0xFF82B9FF)), RoundedCornerShape(3.dp)))
                                                        repeat(4) { Box(Modifier.fillMaxWidth(if (it == 2) 0.58f else 0.9f).height(2.dp).background(LuoThemeColor(Color(0xFF9AA6B6)), RoundedCornerShape(2.dp))) }
                                                        Spacer(Modifier.weight(1f))
                                                        Text("LUO", color = LuoThemeColor(Color(0xFF253348)), fontSize = 7.sp, fontWeight = FontWeight.Bold)
                                                    }
                                                }
                                            }
                                            Column(Modifier.weight(1f).padding(horizontal = 10.dp).clickable(enabled = !document.trashed) { openLibraryDocument(document) }) {
                                                Text(document.title, color = MdText, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                                                Text("${document.folder} · ${document.pages.size} pages · ${document.markdown.trim().split(Regex("\\s+")).count { it.isNotBlank() }} words", color = MdMuted, fontSize = 11.sp)
                                            }
                                            TextButtonLike(if (document.favorite) "★" else "☆") {
                                                val index = documents.indexOfFirst { it.id == document.id }
                                                if (index >= 0) documents[index] = document.copy(favorite = !document.favorite)
                                                LuoScannerLibrary.save(context, documents.toList())
                                            }
                                        }
                                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                            if (document.trashed) {
                                                TextButtonLike("Restore") {
                                                    val index = documents.indexOfFirst { it.id == document.id }
                                                    if (index >= 0) documents[index] = document.copy(trashed = false)
                                                    LuoScannerLibrary.save(context, documents.toList())
                                                }
                                                TextButtonLike("Delete forever") {
                                                    LuoScannerVersionStore.clear(context, document.id)
                                                    document.pageUris().forEach { deleteLuoScannerPage(context, it) }
                                                    documents.removeAll { it.id == document.id }
                                                    LuoScannerLibrary.save(context, documents.toList())
                                                }
                                            } else {
                                                TextButtonLike("Duplicate") {
                                                    scope.launch {
                                                        val copiedPages = withContext(Dispatchers.IO) {
                                                            document.pageUris().mapNotNull { uri -> runCatching { persistLuoScannerPage(context, uri) }.getOrNull() }
                                                        }
                                                        val copy = document.copy(
                                                            id = java.util.UUID.randomUUID().toString(),
                                                            title = document.title + " copy",
                                                            pages = copiedPages.map(Uri::toString),
                                                            favorite = false,
                                                            archived = false,
                                                            trashed = false,
                                                            updatedAt = System.currentTimeMillis()
                                                        )
                                                        documents.add(0, copy)
                                                        withContext(Dispatchers.IO) { LuoScannerLibrary.save(context, documents.toList()) }
                                                        status = "Document duplicated with independent page copies."
                                                    }
                                                }
                                                TextButtonLike(if (document.archived) "Unarchive" else "Archive") {
                                                    val index = documents.indexOfFirst { it.id == document.id }
                                                    if (index >= 0) documents[index] = document.copy(archived = !document.archived)
                                                    LuoScannerLibrary.save(context, documents.toList())
                                                }
                                                TextButtonLike("Move to trash") {
                                                    val index = documents.indexOfFirst { it.id == document.id }
                                                    if (index >= 0) documents[index] = document.copy(trashed = true, archived = false)
                                                    LuoScannerLibrary.save(context, documents.toList())
                                                }
                                                TextButtonLike("Move folder") {
                                                    val index = documents.indexOfFirst { it.id == document.id }
                                                    if (index >= 0) documents[index] = document.copy(folder = libraryFolder.ifBlank { "General" })
                                                    LuoScannerLibrary.save(context, documents.toList())
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }

            LuoMdScannerRoute.Pages -> {
                Column(Modifier.weight(1f).fillMaxWidth().padding(horizontal = 18.dp, vertical = 8.dp)) {
                    Surface(color = MdPanel, shape = RoundedCornerShape(22.dp), modifier = Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Column(Modifier.weight(1f)) {
                                    Text("DOCUMENT PAGES", color = MdMuted, fontSize = 10.sp, letterSpacing = 1.3.sp)
                                    Text("$pageCount / $MD_SCANNER_MAX_PAGES", color = MdText, fontSize = 27.sp, fontWeight = FontWeight.Light)
                                }
                                Text("64 MB max / page", color = MdMuted, fontSize = 10.sp)
                            }
                            Text("Capture in sequence or import multiple photos. Tap a page to inspect it; use arrows to change reading order.", color = MdMuted, fontSize = 12.sp, lineHeight = 17.sp)
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                MdAction(Icons.Rounded.DocumentScanner, "Scan Studio", Modifier.weight(1f), enabled = !isProcessing && pageCount < MD_SCANNER_MAX_PAGES, onClick = ::openAdvancedScanStudio)
                                MdAction(Icons.Rounded.CameraAlt, "Capture", Modifier.weight(1f), enabled = !isProcessing && pageCount < MD_SCANNER_MAX_PAGES, onClick = ::capturePage)
                                MdAction(Icons.Rounded.Image, "Import", Modifier.weight(1f), enabled = !isProcessing && pageCount < MD_SCANNER_MAX_PAGES, onClick = {
                                    picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                                })
                            }
                            MdAction(Icons.Rounded.TextSnippet, "Extract text", Modifier.fillMaxWidth(), enabled = pageCount > 0 && !isProcessing, onClick = {
                                route = LuoMdScannerRoute.Editor
                                recognizePages()
                            })
                        }
                    }
                    Spacer(Modifier.height(12.dp))
                    Text(status, color = MdMuted, fontSize = 12.sp, modifier = Modifier.padding(vertical = 4.dp))
                    if (pages.isEmpty()) {
                        Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                            Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Icon(Icons.Rounded.Image, null, tint = MdMuted, modifier = Modifier.size(42.dp))
                                Text("No pages yet", color = MdText, fontSize = 17.sp)
                                Text("Capture a page or import photos to begin.", color = MdMuted, fontSize = 12.sp)
                            }
                        }
                    } else {
                        LazyColumn(Modifier.weight(1f).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            itemsIndexed(pages) { index, uri ->
                                Surface(color = MdPanel, shape = RoundedCornerShape(15.dp), modifier = Modifier.fillMaxWidth()) {
                                    Row(Modifier.padding(9.dp), verticalAlignment = Alignment.CenterVertically) {
                                        AsyncImage(model = uri, contentDescription = "Preview page " + (index + 1),
                                            modifier = Modifier.size(54.dp).clip(RoundedCornerShape(9.dp)).clickable {
                                                selectedPageIndex = index
                                                route = LuoMdScannerRoute.PageDetail
                                            }, contentScale = ContentScale.Crop)
                                        Column(Modifier.weight(1f).padding(horizontal = 10.dp).clickable {
                                            selectedPageIndex = index
                                            route = LuoMdScannerRoute.PageDetail
                                        }) {
                                            Text("Page " + (index + 1), color = MdText, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                                            Text("Tap to inspect", color = MdMuted, fontSize = 10.sp)
                                        }
                                        Icon(Icons.Rounded.ArrowUpward, "Move page up", tint = if (index > 0 && !isProcessing) MdBlue else MdMuted.copy(alpha = 0.3f),
                                            modifier = Modifier.size(19.dp).clickable(enabled = index > 0 && !isProcessing) {
                                                val item = pages.removeAt(index)
                                                pages.add(index - 1, item)
                                                markdownSaveJob?.cancel()
                                                markdown = ""
                                                saveLuoScannerSession(context, pages, markdown)
                                            })
                                        Spacer(Modifier.size(12.dp))
                                        Icon(Icons.Rounded.ArrowDownward, "Move page down", tint = if (index < pages.lastIndex && !isProcessing) MdBlue else MdMuted.copy(alpha = 0.3f),
                                            modifier = Modifier.size(19.dp).clickable(enabled = index < pages.lastIndex && !isProcessing) {
                                                val item = pages.removeAt(index)
                                                pages.add(index + 1, item)
                                                markdownSaveJob?.cancel()
                                                markdown = ""
                                                saveLuoScannerSession(context, pages, markdown)
                                            })
                                        Spacer(Modifier.size(12.dp))
                                        Icon(Icons.Rounded.Close, "Remove page", tint = MdMuted,
                                            modifier = Modifier.size(19.dp).clickable(enabled = !isProcessing) {
                                                val removed = pages.removeAt(index)
                                                deleteLuoScannerPage(context, removed)
                                                markdownSaveJob?.cancel()
                                                markdown = ""
                                                saveLuoScannerSession(context, pages, markdown)
                                                status = "Page removed. Remaining pages were kept in order."
                                            })
                                    }
                                }
                            }
                        }
                    }
                }
            }

            LuoMdScannerRoute.Editor -> {
                Column(Modifier.weight(1f).fillMaxWidth().padding(horizontal = 18.dp, vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(7.dp)) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        MdAction(Icons.Rounded.TextSnippet, "Run OCR", Modifier.weight(1f), enabled = pageCount > 0 && !isProcessing, onClick = ::recognizePages)
                        MdAction(Icons.Rounded.SaveAlt, "Export", Modifier.weight(1f), enabled = markdown.isNotBlank() && !isProcessing, onClick = { route = LuoMdScannerRoute.Export })
                        MdAction(Icons.Rounded.Search, "Find", Modifier.weight(1f), enabled = markdown.isNotBlank(), onClick = { showFindReplace = !showFindReplace })
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("MARKDOWN WORKSPACE", color = MdMuted, fontSize = 10.sp, letterSpacing = 1.4.sp, modifier = Modifier.weight(1f))
                        TextButtonLike("Edit") { showMarkdownPreview = false; splitEditorPreview = false }
                        TextButtonLike("Preview") { showMarkdownPreview = true; splitEditorPreview = false }
                        TextButtonLike("Split") { showMarkdownPreview = false; splitEditorPreview = true }
                    }
                    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                        listOf("H1", "H2", "• List", "☐ Task", "Table", "Code", "Link", "Image").forEach { action ->
                            TextButtonLike(action) {
                                val insertion = when (action) {
                                    "H1" -> "\n# "
                                    "H2" -> "\n## "
                                    "• List" -> "\n- "
                                    "☐ Task" -> "\n- [ ] "
                                    "Table" -> "\n| Column 1 | Column 2 |\n| --- | --- |\n| Value | Value |\n"
                                    "Code" -> "\n" + "```" + "\ncode\n" + "```" + "\n"
                                    "Link" -> "[link text](https://)"
                                    else -> "![description](image-url)"
                                }
                                updateMarkdownContent(markdown + insertion)
                            }
                        }
                        TextButtonLike("Clean") {
                            updateMarkdownContent(markdown.lines().joinToString("\n") { it.trimEnd() }.replace(Regex("\n{3,}"), "\n\n").trim())
                        }
                    }
                    if (showFindReplace) {
                        Surface(color = MdPanel, shape = RoundedCornerShape(12.dp), modifier = Modifier.fillMaxWidth()) {
                            Column(Modifier.padding(9.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                OutlinedTextField(value = findText, onValueChange = { findText = it }, modifier = Modifier.fillMaxWidth(), singleLine = true, label = { Text("Find text") })
                                OutlinedTextField(value = replaceText, onValueChange = { replaceText = it }, modifier = Modifier.fillMaxWidth(), singleLine = true, label = { Text("Replace with") })
                                Row(horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                                    TextButtonLike("Replace all") {
                                        if (findText.isNotEmpty()) updateMarkdownContent(markdown.replace(findText, replaceText))
                                    }
                                    TextButtonLike("Close") { showFindReplace = false }
                                }
                            }
                        }
                    }
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        TextButtonLike("Undo") { undoMarkdownEdit() }
                        TextButtonLike("Redo") { redoMarkdownEdit() }
                        Text("Outline", color = MdBlue, fontSize = 11.sp)
                        Spacer(Modifier.weight(1f))
                        Text("${markdown.length} chars", color = MdMuted, fontSize = 10.sp)
                    }
                    val headings = markdown.lines().filter { it.trimStart().startsWith("#") }.take(12)
                    if (headings.isNotEmpty()) {
                        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            headings.forEach { heading -> TextButtonLike(heading.trim().take(28)) { status = "Outline: ${heading.trim('#', ' ')}" } }
                        }
                    }
                    if (showMarkdownPreview) {
                        LuoMarkdownPreview(markdown, Modifier.weight(1f))
                    } else {
                        OutlinedTextField(value = markdown, onValueChange = ::updateMarkdownContent,
                            modifier = Modifier.weight(1f).fillMaxWidth(), enabled = !isProcessing,
                            placeholder = { Text("Your extracted text will appear here, separated by page headings.", color = MdMuted) },
                            shape = RoundedCornerShape(18.dp),
                            textStyle = MaterialTheme.typography.bodyMedium.copy(color = MdText, lineHeight = 22.sp))
                        if (splitEditorPreview) LuoMarkdownPreview(markdown, Modifier.weight(1f))
                    }
                    if (isProcessing) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp, color = MdBlue)
                            Text("Reading $progress / $pageCount pages on this device…", color = MdBlue, fontSize = 12.sp)
                        }
                    }
                    Text(status, color = MdMuted, fontSize = 11.sp, modifier = Modifier.padding(vertical = 3.dp))
                }
            }

            LuoMdScannerRoute.Insights -> {
                val extractedInsights = LuoScannerInsights.analyze(markdown)
                Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 18.dp, vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Surface(color = MdPanel, shape = RoundedCornerShape(20.dp), modifier = Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text("ON-DEVICE TEXT ANALYSIS", color = MdBlue, fontSize = 10.sp, letterSpacing = 1.4.sp)
                            Text("Key details found in the current OCR text", color = MdText, fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
                            Text("Pattern-based suggestions only. Confidence labels describe rule strength, not calibrated probabilities. Verify every result against the original scan.", color = MdMuted, fontSize = 12.sp, lineHeight = 18.sp)
                        }
                    }
                    LuoScannerInsightSection("DATES · STRONG PATTERN MATCH", extractedInsights.dates, markdown) { page ->
                        if (page in 1..pages.size) {
                            selectedPageIndex = page - 1
                            route = LuoMdScannerRoute.PageDetail
                        }
                    }
                    LuoScannerInsightSection("POSSIBLE NAMES · MEDIUM PATTERN MATCH", extractedInsights.names, markdown) { page ->
                        if (page in 1..pages.size) {
                            selectedPageIndex = page - 1
                            route = LuoMdScannerRoute.PageDetail
                        }
                    }
                    LuoScannerInsightSection("NUMBERS · LOW CONTEXT CONFIDENCE", extractedInsights.numbers, markdown) { page ->
                        if (page in 1..pages.size) {
                            selectedPageIndex = page - 1
                            route = LuoMdScannerRoute.PageDetail
                        }
                    }
                    LuoScannerInsightSection("FREQUENT TERMS", extractedInsights.keyTerms, markdown) { page ->
                        if (page in 1..pages.size) {
                            selectedPageIndex = page - 1
                            route = LuoMdScannerRoute.PageDetail
                        }
                    }
                    LuoScannerInsightSection("POSSIBLE ADDRESSES · MEDIUM PATTERN MATCH", extractedInsights.addresses, markdown) { page ->
                        if (page in 1..pages.size) {
                            selectedPageIndex = page - 1
                            route = LuoMdScannerRoute.PageDetail
                        }
                    }
                    LuoScannerInsightSection("POSSIBLE AMOUNTS · STRONG CURRENCY PATTERN", extractedInsights.amounts, markdown) { page ->
                        if (page in 1..pages.size) {
                            selectedPageIndex = page - 1
                            route = LuoMdScannerRoute.PageDetail
                        }
                    }
                    LuoScannerInsightSection("TABLE ROWS · STRUCTURE MATCH", extractedInsights.tableRows, markdown) { page ->
                        if (page in 1..pages.size) {
                            selectedPageIndex = page - 1
                            route = LuoMdScannerRoute.PageDetail
                        }
                    }
                    Surface(color = MdPanel, shape = RoundedCornerShape(18.dp), modifier = Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(15.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text("SCAN-TO-ACTION SUGGESTIONS", color = MdBlue, fontSize = 10.sp, letterSpacing = 1.2.sp)
                            Text("Detected: " + extractedInsights.documentType, color = MdText, fontWeight = FontWeight.SemiBold)
                            if (extractedInsights.amounts.isNotEmpty()) Text("Possible totals: " + extractedInsights.amounts.take(4).joinToString(", "), color = MdMuted, fontSize = 11.sp)
                            if (extractedInsights.dates.isNotEmpty()) Text("Dates to verify: " + extractedInsights.dates.take(4).joinToString(", "), color = MdMuted, fontSize = 11.sp)
                            Text("Suggestions never create tasks or move files without your approval.", color = MdMuted, fontSize = 10.sp)
                            OutlinedButton(onClick = { reminderTitle = "Review " + documentTitle; showReminderApproval = true }, modifier = Modifier.fillMaxWidth()) {
                                Icon(Icons.Rounded.NotificationsActive, null)
                                Spacer(Modifier.width(7.dp))
                                Text("Create a reminder in Luo Planner")
                            }
                            OutlinedButton(onClick = {
                                val index = documents.indexOfFirst { it.id == activeDocumentId }
                                if (index >= 0) {
                                    val detectedTag = extractedInsights.documentType.lowercase().replace(" ", "-")
                                    documents[index] = documents[index].copy(tags = (documents[index].tags + detectedTag).distinct())
                                    LuoScannerLibrary.save(context, documents.toList())
                                    status = "Added the suggested " + detectedTag + " tag."
                                }
                            }, modifier = Modifier.fillMaxWidth()) {
                                Icon(Icons.Rounded.Label, null)
                                Spacer(Modifier.width(7.dp))
                                Text("Organize with detected document type")
                            }
                        }
                    }
                    Text("DOCUMENT TYPE: " + extractedInsights.documentType + " · heuristic confidence " + extractedInsights.typeConfidence + "%", color = MdBlue, fontSize = 12.sp)
                    MdAction(Icons.Rounded.AutoAwesome, "Ask Luo AI with page references", Modifier.fillMaxWidth(), onClick = {
                        persistCurrentDocument()
                        context.startActivity(LuoDocumentWorkspace.openInAi(context, activeDocumentId))
                    })
                    MdAction(Icons.Rounded.History, "Compare or restore versions", Modifier.fillMaxWidth(), onClick = { persistCurrentDocument(); route = LuoMdScannerRoute.History })
                    MdAction(Icons.Rounded.Lock, "Encrypt OCR text in Luo Vault", Modifier.fillMaxWidth(), enabled = markdown.isNotBlank(), onClick = {
                        persistCurrentDocument()
                        VaultIntents.openText(context, documentTitle, markdown)
                    })
                    MdAction(Icons.Rounded.Lock, "Encrypt original pages in Luo Vault", Modifier.fillMaxWidth(), enabled = pages.isNotEmpty(), onClick = {
                        persistCurrentDocument()
                        VaultIntents.openUris(context, pages.toList())
                    })
                }
            }

            LuoMdScannerRoute.History -> {
                val versions = LuoScannerVersionStore.load(context, activeDocumentId)
                Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 18.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("DOCUMENT TIME MACHINE", color = MdBlue, fontSize = 10.sp, letterSpacing = 1.4.sp)
                    Text("A recoverable visual timeline of saved document states. Restoring a snapshot creates a new current state; it does not erase the selected snapshot.", color = MdMuted, fontSize = 12.sp)
                    if (versions.isEmpty()) Text("No earlier snapshots yet. A checkpoint is saved whenever the document changes.", color = MdMuted)
                    versions.forEachIndexed { index, version ->
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.Top) {
                            Column(Modifier.width(16.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                                Box(Modifier.size(11.dp).background(if (index == 0) MdBlue else LuoThemeColor(Color(0xFF64758A)), CircleShape))
                                if (index != versions.lastIndex) Box(Modifier.width(1.dp).height(172.dp).background(LuoThemeColor(Color(0x554C6685))))
                            }
                            Surface(color = MdPanel, shape = RoundedCornerShape(18.dp), modifier = Modifier.weight(1f)) {
                                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(7.dp)) {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Text(version.title, color = MdText, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                                        Text(if (index == 0) "LATEST" else "SNAPSHOT", color = MdBlue, fontSize = 8.sp, letterSpacing = 1.sp)
                                    }
                                    Text(java.text.DateFormat.getDateTimeInstance().format(java.util.Date(version.createdAt)), color = MdMuted, fontSize = 10.sp)
                                    Text("${version.pages.size} source page(s) · ${version.markdown.trim().split(Regex("\\s+")).count { it.isNotBlank() }} words", color = MdMuted, fontSize = 10.sp)
                                    Text(version.markdown.take(260).ifBlank { "No extracted text in this snapshot." }, color = MdText, fontSize = 11.sp, maxLines = 4)
                                    MdAction(Icons.Rounded.CompareArrows, "Open full comparison", Modifier.fillMaxWidth(), onClick = {
                                        persistCurrentDocument()
                                        selectedCompareVersion = version
                                        route = LuoMdScannerRoute.Compare
                                    })
                                    MdAction(Icons.Rounded.Restore, "Recover this snapshot", Modifier.fillMaxWidth(), onClick = {
                                        val restored = LuoScannerVersionStore.restore(LuoScannerDocument(activeDocumentId, documentTitle, libraryFolder, markdown, pages.map(Uri::toString)), version)
                                        documentTitle = restored.title
                                        markdown = restored.markdown
                                        libraryFolder = restored.folder
                                        pages.clear()
                                        pages.addAll(restored.pageUris().filter { uri -> runCatching { context.contentResolver.openInputStream(uri)?.use { true } ?: false }.getOrDefault(false) }.take(MD_SCANNER_MAX_PAGES))
                                        persistCurrentDocument()
                                        status = "Snapshot recovered. The previous current state remains in the timeline."
                                        route = LuoMdScannerRoute.Home
                                    })
                                }
                            }
                        }
                    }
                }
            }

            LuoMdScannerRoute.Compare -> {
                val snapshot = selectedCompareVersion
                val diff = snapshot?.let { LuoDocumentWorkspace.compareMarkdown(it.markdown, markdown) }.orEmpty()
                val removed = diff.filter { it.prefix == "−" }
                val added = diff.filter { it.prefix == "+" }
                Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 18.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text("DOCUMENT COMPARISON", color = MdBlue, fontSize = 10.sp, letterSpacing = 1.4.sp)
                    Text(snapshot?.title ?: documentTitle, color = MdText, fontSize = 20.sp, fontWeight = FontWeight.SemiBold)
                    Text("Previous snapshot → Current document · ${removed.size} removal(s) · ${added.size} addition(s)", color = MdMuted, fontSize = 11.sp)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Surface(color = LuoThemeColor(Color(0xFF291A1D)), shape = RoundedCornerShape(14.dp), modifier = Modifier.weight(1f)) {
                            Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                Text("REMOVED", color = LuoThemeColor(Color(0xFFFFA4A4)), fontSize = 9.sp, fontWeight = FontWeight.Bold)
                                if (removed.isEmpty()) Text("Nothing removed", color = MdMuted, fontSize = 11.sp)
                                removed.forEach { line -> Text("−  " + line.text, color = LuoThemeColor(Color(0xFFFFB0B0)), fontSize = 10.sp, lineHeight = 14.sp) }
                            }
                        }
                        Surface(color = LuoThemeColor(Color(0xFF14251F)), shape = RoundedCornerShape(14.dp), modifier = Modifier.weight(1f)) {
                            Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                Text("ADDED", color = LuoThemeColor(Color(0xFF9FE5C1)), fontSize = 9.sp, fontWeight = FontWeight.Bold)
                                if (added.isEmpty()) Text("Nothing added", color = MdMuted, fontSize = 11.sp)
                                added.forEach { line -> Text("+  " + line.text, color = LuoThemeColor(Color(0xFF9FE5C1)), fontSize = 10.sp, lineHeight = 14.sp) }
                            }
                        }
                    }
                    Surface(color = LuoThemeColor(Color(0xFF0D131D)), shape = RoundedCornerShape(16.dp), modifier = Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(13.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                            Text("ORDERED CHANGE TRACK", color = MdBlue, fontSize = 9.sp, fontWeight = FontWeight.Bold)
                            if (diff.isEmpty()) Text("The two versions contain identical text.", color = MdMuted, fontSize = 11.sp)
                            diff.forEach { line ->
                                val tint = when (line.prefix) { "+" -> LuoThemeColor(Color(0xFF9FE5C1)); "−" -> LuoThemeColor(Color(0xFFFFA4A4)); else -> MdMuted }
                                Surface(color = tint.copy(alpha = if (line.prefix == " ") 0.06f else 0.12f), shape = RoundedCornerShape(7.dp), modifier = Modifier.fillMaxWidth()) {
                                    Text((if (line.prefix == " ") "  " else line.prefix + "  ") + line.text, color = if (line.prefix == " ") MdText else tint, fontSize = 10.sp, lineHeight = 14.sp, modifier = Modifier.padding(horizontal = 8.dp, vertical = 5.dp))
                                }
                            }
                        }
                    }
                    MdAction(Icons.Rounded.ArrowBack, "Back to timeline", Modifier.fillMaxWidth(), onClick = { route = LuoMdScannerRoute.History })
                }
            }

            LuoMdScannerRoute.Tools -> {
                var redactValue by remember(activeDocumentId) { mutableStateOf("") }
                var annotationValue by remember(activeDocumentId) { mutableStateOf("") }
                var signatureValue by remember(activeDocumentId) { mutableStateOf("") }
                var stampValue by remember(activeDocumentId) { mutableStateOf("REVIEWED") }
                var watermarkValue by remember(activeDocumentId) { mutableStateOf("CONFIDENTIAL") }
                var tagValue by remember(activeDocumentId) { mutableStateOf("") }
                var formName by remember(activeDocumentId) { mutableStateOf("") }
                var formDate by remember(activeDocumentId) { mutableStateOf("") }
                var formReference by remember(activeDocumentId) { mutableStateOf("") }
                var formNotes by remember(activeDocumentId) { mutableStateOf("") }
                Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 18.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("Edits below affect the editable document layer. Original scan files remain unchanged.", color = MdMuted, fontSize = 12.sp)
                    OutlinedTextField(redactValue, { redactValue = it }, modifier = Modifier.fillMaxWidth(), label = { Text("Exact text to redact") }, singleLine = true)
                    MdAction(Icons.Rounded.VisibilityOff, "Redact from extracted text", Modifier.fillMaxWidth(), enabled = redactValue.isNotBlank() && markdown.contains(redactValue), onClick = {
                        markdown = markdown.replace(redactValue, "[REDACTED]")
                        redactValue = ""
                        status = "Text redacted in the editable layer. Visually redact source pages before sharing."
                    })
                    OutlinedTextField(annotationValue, { annotationValue = it }, modifier = Modifier.fillMaxWidth(), label = { Text("Annotation") })
                    MdAction(Icons.Rounded.EditNote, "Add annotation", Modifier.fillMaxWidth(), enabled = annotationValue.isNotBlank(), onClick = {
                        markdown += "\n\n> **Annotation:** " + annotationValue.trim()
                        annotationValue = ""
                    })
                    OutlinedTextField(stampValue, { stampValue = it }, modifier = Modifier.fillMaxWidth(), label = { Text("Stamp") })
                    MdAction(Icons.Rounded.CheckCircle, "Add stamp", Modifier.fillMaxWidth(), onClick = {
                        markdown += "\n\n> **[" + stampValue.trim().uppercase() + "]**"
                    })
                    OutlinedTextField(signatureValue, { signatureValue = it }, modifier = Modifier.fillMaxWidth(), label = { Text("Typed signature") })
                    MdAction(Icons.Rounded.Edit, "Insert typed signature", Modifier.fillMaxWidth(), enabled = signatureValue.isNotBlank(), onClick = {
                        markdown += "\n\n---\n**Signed:** " + signatureValue.trim() + "\n**Date:** " + java.text.DateFormat.getDateInstance().format(java.util.Date())
                        signatureValue = ""
                        status = "Typed signature inserted; this is not a cryptographically verified e-signature."
                    })
                    OutlinedTextField(watermarkValue, { watermarkValue = it }, modifier = Modifier.fillMaxWidth(), label = { Text("Watermark") })
                    MdAction(Icons.Rounded.WaterDrop, "Add watermark label", Modifier.fillMaxWidth(), onClick = {
                        markdown = "> *" + watermarkValue.trim().uppercase() + "*\n\n" + markdown
                    })
                    MdAction(Icons.Rounded.FormatListNumbered, "Insert page-number markers", Modifier.fillMaxWidth(), enabled = pages.isNotEmpty(), onClick = {
                        markdown += "\n\n" + pages.indices.joinToString("\n") { i -> "> Page " + (i + 1) + " / " + pages.size }
                    })
                    Text("FORM FILLING", color = MdBlue, fontSize = 10.sp, letterSpacing = 1.2.sp)
                    OutlinedTextField(formName, { formName = it }, modifier = Modifier.fillMaxWidth(), label = { Text("Name") }, singleLine = true)
                    OutlinedTextField(formDate, { formDate = it }, modifier = Modifier.fillMaxWidth(), label = { Text("Date") }, singleLine = true)
                    OutlinedTextField(formReference, { formReference = it }, modifier = Modifier.fillMaxWidth(), label = { Text("Reference") }, singleLine = true)
                    OutlinedTextField(formNotes, { formNotes = it }, modifier = Modifier.fillMaxWidth(), label = { Text("Notes") }, minLines = 2)
                    MdAction(Icons.Rounded.Assignment, "Insert completed form into document", Modifier.fillMaxWidth(), onClick = {
                        markdown += "\n\n## Form\n\n- **Name:** " + formName.trim() + "\n- **Date:** " + formDate.trim() + "\n- **Reference:** " + formReference.trim() + "\n- **Notes:** " + formNotes.trim() + "\n"
                        formName = ""
                        formDate = ""
                        formReference = ""
                        formNotes = ""
                    })
                }
            }

            LuoMdScannerRoute.Export -> {
                Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 18.dp, vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Surface(color = MdPanel, shape = RoundedCornerShape(22.dp), modifier = Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text("EXPORT READY", color = MdBlue, fontSize = 10.sp, letterSpacing = 1.4.sp)
                            Text(documentTitle.ifBlank { "Untitled document" }, color = MdText, fontSize = 21.sp, fontWeight = FontWeight.SemiBold)
                            Text("$pageCount scanned pages · $wordCount words · " + markdown.length + " characters", color = MdMuted, fontSize = 12.sp)
                            Text("Export your document as Markdown, PDF, Word, plain text, HTML or JSON. CSV appears when a Markdown table is detected.", color = MdMuted, fontSize = 12.sp, lineHeight = 18.sp)
                            Text("EXPORT FORMATS", color = MdBlue, fontSize = 10.sp, letterSpacing = 1.3.sp)
                            Text("Choose a format. Your original Markdown remains editable and unchanged.", color = MdMuted, fontSize = 12.sp, lineHeight = 18.sp)
                            listOf("md" to "Markdown (.md)", "pdf" to "PDF (.pdf)", "docx" to "Word (.docx)", "txt" to "Plain text (.txt)", "html" to "HTML (.html)", "json" to "JSON (.json)").forEach { (format, label) ->
                                MdAction(Icons.Rounded.Visibility, if (showExportPreview && pendingExportFormat == format) "Selected · $label" else "Preview · $label", Modifier.fillMaxWidth(), enabled = markdown.isNotBlank() && !isProcessing, onClick = { exportAs(format) })
                            }
                            MdAction(Icons.Rounded.Lock, "Password-protected secure export (.luosec)", Modifier.fillMaxWidth(), enabled = markdown.isNotBlank() && !isProcessing, onClick = {
                                pendingExportFormat = "pdf"
                                secureExportPassword = ""
                                secureExportConfirm = ""
                                secureExportRequested = true
                                showExportPreview = true
                            })
                            if (LuoScannerExporter.hasTables(markdown)) {
                                MdAction(Icons.Rounded.Visibility, "Preview · CSV table (.csv)", Modifier.fillMaxWidth(), enabled = !isProcessing, onClick = { exportAs("csv") })
                            }
                        }
                    }
                    if (showExportPreview && markdown.isNotBlank()) {
                        Surface(color = LuoThemeColor(Color(0xFFE8EDF4)), shape = RoundedCornerShape(20.dp), modifier = Modifier.fillMaxWidth()) {
                            Column(Modifier.padding(15.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text("LUO DOCUMENT · EXPORT PROOF", color = LuoThemeColor(Color(0xFF26364B)), fontSize = 9.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.sp, modifier = Modifier.weight(1f))
                                    Text(pendingExportFormat.uppercase(), color = LuoThemeColor(Color(0xFF315E8F)), fontSize = 9.sp, fontWeight = FontWeight.Bold)
                                }
                                Text(documentTitle.ifBlank { "Untitled document" }, color = LuoThemeColor(Color(0xFF182333)), fontSize = 20.sp, fontWeight = FontWeight.Bold)
                                Text("$pageCount scanned pages · $wordCount words · ${markdown.length} characters", color = LuoThemeColor(Color(0xFF526174)), fontSize = 10.sp)
                                Box(Modifier.fillMaxWidth().height(1.dp).background(LuoThemeColor(Color(0xFFB9C5D2))))
                                Text(markdown.take(4200), color = LuoThemeColor(Color(0xFF253348)), fontSize = 10.sp, lineHeight = 15.sp)
                                Text("END OF PREVIEW · Original source document remains unchanged", color = LuoThemeColor(Color(0xFF526174)), fontSize = 8.sp, letterSpacing = .5.sp)
                            }
                        }
                        Text("This is a content proof for the selected format. Page layout may vary by export format.", color = MdMuted, fontSize = 10.sp)
                        Button(onClick = ::savePreparedExport, enabled = !isProcessing, modifier = Modifier.fillMaxWidth(), colors = ButtonDefaults.buttonColors(containerColor = MdBlue, contentColor = LuoThemeColor(Color(0xFF08111D)))) {
                            Icon(Icons.Rounded.SaveAlt, null)
                            Spacer(Modifier.width(8.dp))
                            Text(if (secureExportRequested) "Continue to password protection" else "Save ${pendingExportFormat.uppercase()}")
                        }
                    } else {
                        Text("PROFESSIONAL EXPORT PREVIEW", color = MdMuted, fontSize = 10.sp, letterSpacing = 1.4.sp)
                        if (markdown.isBlank()) Text("Run OCR and review the result before exporting.", color = MdMuted, fontSize = 13.sp)
                        else Text("Choose a format above to open its export proof. Nothing is saved until you confirm.", color = MdMuted, fontSize = 12.sp)
                    }
                }
            }

            LuoMdScannerRoute.Settings -> {
                Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 18.dp, vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Surface(color = MdPanel, shape = RoundedCornerShape(22.dp), modifier = Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            Text("RECOGNITION LANGUAGE", color = MdBlue, fontSize = 10.sp, letterSpacing = 1.3.sp)
                            Text("Choose the OCR engine for the next run.", color = MdMuted, fontSize = 12.sp)
                            Surface(Modifier.fillMaxWidth().clickable(enabled = !isProcessing) { useArabicOcr = true },
                                color = if (useArabicOcr) LuoThemeColor(Color(0xFF29476A)) else LuoThemeColor(Color(0xFF202630)), shape = RoundedCornerShape(13.dp)) {
                                Column(Modifier.padding(13.dp)) {
                                    Text("Arabic + English", color = MdText, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                                    Text("Offline Tesseract OCR with bundled language models.", color = MdMuted, fontSize = 11.sp)
                                }
                            }
                            Surface(Modifier.fillMaxWidth().clickable(enabled = !isProcessing) { useArabicOcr = false },
                                color = if (!useArabicOcr) LuoThemeColor(Color(0xFF29476A)) else LuoThemeColor(Color(0xFF202630)), shape = RoundedCornerShape(13.dp)) {
                                Column(Modifier.padding(13.dp)) {
                                    Text("English · Fast", color = MdText, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                                    Text("On-device ML Kit recognition. Internet is not required for processing.", color = MdMuted, fontSize = 11.sp)
                                }
                            }
                        }
                    }
                    Surface(color = MdPanel, shape = RoundedCornerShape(22.dp), modifier = Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text("IMPORT & STORAGE", color = MdBlue, fontSize = 10.sp, letterSpacing = 1.3.sp)
                            Text("Up to 300 pages per working document", color = MdText, fontSize = 14.sp)
                            Text("Maximum imported image size: 64 MB per page. Imported images are copied into private Luo storage; external originals are not modified.", color = MdMuted, fontSize = 12.sp, lineHeight = 18.sp)
                            Text("OCR checkpoints and the current Markdown are saved locally so an interrupted run can recover completed pages.", color = MdMuted, fontSize = 12.sp, lineHeight = 18.sp)
                        }
                    }
                    Surface(color = LuoThemeColor(Color(0xFF101722)), shape = RoundedCornerShape(22.dp), modifier = Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text("LUO SCANNER", color = MdText, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                            Text("Private, on-device document-to-Markdown workspace.", color = MdMuted, fontSize = 12.sp)
                            Text("Recognition is performed page by page to keep memory use controlled on Android devices.", color = MdMuted, fontSize = 11.sp)
                        }
                    }
                }
            }

            LuoMdScannerRoute.PageDetail -> {
                LaunchedEffect(selectedPageIndex, activeDocumentId, route) {
                    selectedPageOcr = if (selectedPageIndex >= 0) withContext(Dispatchers.IO) {
                        val name = "page-${(selectedPageIndex + 1).toString().padStart(3, '0')}.txt"
                        val checkpoint = File(File(File(mdScannerStorageDirectory(context), "ocr-page-checkpoints"), activeDocumentId), name)
                        runCatching { if (checkpoint.exists()) checkpoint.readText(Charsets.UTF_8) else null }.getOrNull()
                    } else null
                }
                val index = selectedPageIndex
                if (index !in pages.indices) {
                    Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                        Text("This page is no longer in the document.", color = MdMuted, fontSize = 13.sp)
                    }
                } else {
                    Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 18.dp, vertical = 8.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Text("Page " + (index + 1) + " of " + pageCount, color = MdText, fontSize = 20.sp, fontWeight = FontWeight.SemiBold)
                        Surface(color = MdPanel, shape = RoundedCornerShape(18.dp), modifier = Modifier.fillMaxWidth()) {
                            AsyncImage(model = pages[index], contentDescription = "Scanned page " + (index + 1),
                                modifier = Modifier.fillMaxWidth().height(460.dp).padding(8.dp), contentScale = ContentScale.Fit)
                        }
                        Surface(color = MdPanel, shape = RoundedCornerShape(16.dp), modifier = Modifier.fillMaxWidth()) {
                            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(7.dp)) {
                                Text("ORIGINAL OCR · COMPARE WITH SCAN", color = MdBlue, fontSize = 10.sp, letterSpacing = 1.2.sp)
                                Text(selectedPageOcr ?: "No OCR checkpoint for this page yet. Run OCR to create a comparison copy.", color = MdText, fontSize = 12.sp, lineHeight = 18.sp)
                                Text("The source image above is never overwritten by text corrections in the editor.", color = MdMuted, fontSize = 10.sp)
                            }
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            MdAction(Icons.Rounded.ArrowUpward, "Move up", Modifier.weight(1f), enabled = index > 0 && !isProcessing, onClick = {
                                val item = pages.removeAt(index)
                                pages.add(index - 1, item)
                                selectedPageIndex = index - 1
                                markdown = ""
                                saveLuoScannerSession(context, pages, markdown)
                            })
                            MdAction(Icons.Rounded.ArrowDownward, "Move down", Modifier.weight(1f), enabled = index < pages.lastIndex && !isProcessing, onClick = {
                                val item = pages.removeAt(index)
                                pages.add(index + 1, item)
                                selectedPageIndex = index + 1
                                markdown = ""
                                saveLuoScannerSession(context, pages, markdown)
                            })
                        }
                        MdAction(Icons.Rounded.Close, "Remove this page", Modifier.fillMaxWidth(), enabled = !isProcessing, onClick = {
                            val removed = pages[index]
                            documents.firstOrNull { it.id == activeDocumentId }?.let { current ->
                                val nextPages = current.pages.filterNot { it == removed.toString() }
                                LuoScannerVersionStore.captureBeforeChange(context, current, current.copy(pages = nextPages))
                            }
                            pages.removeAt(index)
                            deleteLuoScannerPage(context, removed)
                            selectedPageIndex = -1
                            markdown = ""
                            saveLuoScannerSession(context, pages, markdown)
                            route = LuoMdScannerRoute.Pages
                            status = "Page removed. Remaining pages were kept in order."
                        })
                    }
                }
            }
                }
            }
        }

        if (showSecureExportDialog) {
            AlertDialog(
                onDismissRequest = { showSecureExportDialog = false; secureExportPassword = ""; secureExportConfirm = "" },
                title = { Text("Protect this export with a password") },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("The PDF uses AES-256-GCM encryption. Luo cannot recover a forgotten password.", color = MdMuted, fontSize = 12.sp)
                        OutlinedTextField(secureExportPassword, { secureExportPassword = it }, modifier = Modifier.fillMaxWidth(), label = { Text("Password · at least 10 characters") }, visualTransformation = PasswordVisualTransformation(), singleLine = true)
                        OutlinedTextField(secureExportConfirm, { secureExportConfirm = it }, modifier = Modifier.fillMaxWidth(), label = { Text("Confirm password") }, visualTransformation = PasswordVisualTransformation(), singleLine = true)
                        if (secureExportConfirm.isNotEmpty() && secureExportPassword != secureExportConfirm) Text("Passwords do not match.", color = LuoThemeColor(Color(0xFFFFA0A0)), fontSize = 11.sp)
                    }
                },
                confirmButton = {
                    TextButton(onClick = {
                        showSecureExportDialog = false
                        val safeName = documentTitle.trim().ifBlank { "Luo-Document" }.replace(Regex("[^A-Za-z0-9_-]+"), "-")
                        saveSecureExport.launch(safeName + ".luosec")
                    }, enabled = secureExportPassword.length >= 10 && secureExportPassword == secureExportConfirm) { Text("Choose save location") }
                },
                dismissButton = { TextButton(onClick = { showSecureExportDialog = false; secureExportPassword = ""; secureExportConfirm = "" }) { Text("Cancel") } }
            )
        }
        if (showReminderApproval) {
            AlertDialog(
                onDismissRequest = { showReminderApproval = false },
                title = { Text("Create a Planner reminder?") },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("This creates a task in Luo Planner only after you approve it.", color = MdMuted)
                        OutlinedTextField(reminderTitle, { reminderTitle = it }, label = { Text("Reminder title") }, singleLine = true)
                        Text("Suggested due date: tomorrow. You can change it in Luo Planner.", color = MdMuted, fontSize = 11.sp)
                    }
                },
                confirmButton = {
                    TextButton(onClick = {
                        val title = reminderTitle.trim().ifBlank { "Review " + documentTitle }
                        val detail = "From Luo Scanner: " + documentTitle + "\nVerify extracted dates and amounts against the original document."
                        val due = System.currentTimeMillis() + 24L * 60L * 60L * 1000L
                        context.startActivity(Intent(context, PlannerActivity::class.java)
                            .putExtra(LuoPlannerDocumentBridge.EXTRA_TASK_TITLE, title)
                            .putExtra(LuoPlannerDocumentBridge.EXTRA_TASK_DETAIL, detail)
                            .putExtra(LuoPlannerDocumentBridge.EXTRA_TASK_DUE, due))
                        showReminderApproval = false
                    }) { Text("Create reminder") }
                },
                dismissButton = { TextButton(onClick = { showReminderApproval = false }) { Text("Cancel") } }
            )
        }

        Row(Modifier.fillMaxWidth().background(LuoThemeColor(Color(0xFF0D1118))).padding(horizontal = 8.dp, vertical = 7.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            MdBottomTab(Icons.Rounded.Home, "Home", route == LuoMdScannerRoute.Home, Modifier.weight(1f)) { route = LuoMdScannerRoute.Home }
            MdBottomTab(Icons.Rounded.FolderOpen, "Library", route == LuoMdScannerRoute.Library, Modifier.weight(1f)) { persistCurrentDocument(); route = LuoMdScannerRoute.Library }
            MdBottomTab(Icons.Rounded.Image, "Pages", route == LuoMdScannerRoute.Pages || route == LuoMdScannerRoute.PageDetail, Modifier.weight(1f)) { route = LuoMdScannerRoute.Pages }
            MdBottomTab(Icons.Rounded.TextSnippet, "Editor", route == LuoMdScannerRoute.Editor || route == LuoMdScannerRoute.Export, Modifier.weight(1f)) { route = LuoMdScannerRoute.Editor }
            MdBottomTab(Icons.Rounded.Settings, "Settings", route == LuoMdScannerRoute.Settings, Modifier.weight(1f)) { route = LuoMdScannerRoute.Settings }
        }
    }
}

@Composable
private fun LuoScannerInsightSection(
    title: String,
    values: List<String>,
    markdown: String,
    onOpenPage: (Int) -> Unit
) {
    Surface(color = MdPanel, shape = RoundedCornerShape(16.dp), modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(7.dp)) {
            Text(title, color = MdBlue, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
            if (values.isEmpty()) {
                Text("No matches detected.", color = MdMuted, fontSize = 12.sp)
            } else values.forEach { value ->
                var currentPage: Int? = null
                markdown.lines().firstOrNull { line ->
                    val heading = Regex("(?i)^\\s*#+\\s*page\\s+(\\d+)").find(line.trim())
                    if (heading != null) currentPage = heading.groupValues[1].toIntOrNull()
                    line.contains(value, ignoreCase = true)
                }
                val page = currentPage
                Surface(
                    color = LuoThemeColor(Color(0xFF101722)),
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.fillMaxWidth().clickable(enabled = page != null) { page?.let(onOpenPage) }
                ) {
                    Column(Modifier.padding(horizontal = 10.dp, vertical = 8.dp)) {
                        Text(value, color = MdText, fontSize = 13.sp)
                        Text(
                            (page?.let { "SOURCE · PAGE $it" } ?: "SOURCE · OCR TEXT") + " · verify against original",
                            color = MdMuted,
                            fontSize = 9.sp
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun MdBottomTab(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    selected: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    Surface(modifier = modifier.clickable(onClick = onClick), color = if (selected) LuoThemeColor(Color(0xFF263D57)) else Color.Transparent,
        shape = RoundedCornerShape(14.dp)) {
        Column(Modifier.padding(vertical = 7.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Icon(icon, null, tint = if (selected) MdBlue else MdMuted, modifier = Modifier.size(19.dp))
            Text(label, color = if (selected) MdText else MdMuted, fontSize = 10.sp)
        }
    }
}

@Composable
private fun TextButtonLike(label: String, onClick: () -> Unit) {
    Surface(Modifier.clickable(onClick = onClick), color = LuoThemeColor(Color(0xFF24364B)), shape = RoundedCornerShape(10.dp)) {
        Text(label, color = MdBlue, fontSize = 11.sp, modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp))
    }
}

@Composable
private fun LuoMarkdownPreview(markdown: String, modifier: Modifier = Modifier) {
    Surface(color = MdPanel, shape = RoundedCornerShape(18.dp), modifier = modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(7.dp)) {
            if (markdown.isBlank()) {
                Text("Nothing to preview yet.", color = MdMuted, fontSize = 13.sp)
            } else {
                val lines = markdown.lines()
                var index = 0
                while (index < lines.size) {
                    val line = lines[index].trimEnd()
                    when {
                        line.trim().startsWith("```") -> {
                            index++
                            val code = mutableListOf<String>()
                            while (index < lines.size && !lines[index].trim().startsWith("```")) {
                                code += lines[index]
                                index++
                            }
                            if (index < lines.size) index++
                            Surface(color = LuoThemeColor(Color(0xFF0B1018)), shape = RoundedCornerShape(10.dp), modifier = Modifier.fillMaxWidth()) {
                                Text(code.joinToString("\n"), color = LuoThemeColor(Color(0xFFD6E3F2)), fontSize = 12.sp, lineHeight = 18.sp, modifier = Modifier.padding(11.dp))
                            }
                        }
                        line.trimStart().startsWith("|") -> {
                            val block = mutableListOf<String>()
                            while (index < lines.size && lines[index].trimStart().startsWith("|")) {
                                block += lines[index]
                                index++
                            }
                            val rows = block.map { it.trim().trim('|').split('|').map(String::trim) }.filterNot { row ->
                                row.isNotEmpty() && row.all { cell -> cell.isNotEmpty() && cell.all { it == '-' || it == ':' || it == ' ' } }
                            }
                            Surface(color = LuoThemeColor(Color(0xFF101722)), shape = RoundedCornerShape(10.dp), modifier = Modifier.fillMaxWidth()) {
                                Column(Modifier.padding(8.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                                    rows.forEachIndexed { rowIndex, cells ->
                                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                            cells.forEach { cell ->
                                                Box(Modifier.weight(1f)) {
                                                    Text(cell, color = if (rowIndex == 0) MdBlue else MdText, fontSize = 11.sp, fontWeight = if (rowIndex == 0) FontWeight.SemiBold else FontWeight.Normal)
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                        line.startsWith("# ") -> { Text(line.removePrefix("# "), color = MdText, fontSize = 22.sp, fontWeight = FontWeight.Bold); index++ }
                        line.startsWith("## ") -> { Text(line.removePrefix("## "), color = MdText, fontSize = 18.sp, fontWeight = FontWeight.SemiBold); index++ }
                        line.startsWith("### ") -> { Text(line.removePrefix("### "), color = MdBlue, fontSize = 15.sp, fontWeight = FontWeight.SemiBold); index++ }
                        line.trimStart().startsWith("- [ ]") || line.trimStart().startsWith("- [x]", true) -> {
                            val checked = line.contains("[x]", true)
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Checkbox(checked = checked, onCheckedChange = null, enabled = false)
                                Text(line.substringAfter("] ").ifBlank { line }, color = MdText, fontSize = 13.sp)
                            }
                            index++
                        }
                        line.startsWith("- ") || line.startsWith("* ") -> { Text("• " + line.drop(2), color = MdText, fontSize = 13.sp, lineHeight = 19.sp); index++ }
                        line.startsWith("> ") -> { Text(line.drop(2), color = MdMuted, fontSize = 13.sp, lineHeight = 19.sp); index++ }
                        line.startsWith("![") -> { Text("Image · " + line.substringAfter("![").substringBefore("]"), color = MdBlue, fontSize = 12.sp); index++ }
                        line.isBlank() -> { Spacer(Modifier.height(3.dp)); index++ }
                        else -> { Text(line, color = MdText, fontSize = 13.sp, lineHeight = 19.sp); index++ }
                    }
                }
            }
        }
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
        color = if (enabled) LuoThemeColor(Color(0xFF24364B)) else LuoThemeColor(Color(0xFF202630))
    ) {
        Row(horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
            Icon(icon, null, tint = if (enabled) MdBlue else MdMuted, modifier = Modifier.size(17.dp))
            Spacer(Modifier.size(7.dp))
            Text(label, color = if (enabled) MdText else MdMuted, fontSize = 12.sp, fontWeight = FontWeight.Medium)
        }
    }
}
