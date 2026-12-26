package com.luo.apps

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.Build
import android.os.Environment
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.pdf.PdfDocument
import android.graphics.pdf.PdfRenderer
import android.media.MediaMetadataRetriever
import android.os.ParcelFileDescriptor
import android.provider.Settings
import android.provider.DocumentsContract
import java.io.File
import android.widget.Toast
import android.widget.VideoView
import android.widget.MediaController
import android.media.MediaPlayer
import androidx.activity.ComponentActivity
import androidx.compose.animation.animateContentSize
import androidx.activity.compose.setContent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.documentfile.provider.DocumentFile
import coil.compose.AsyncImage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.text.DecimalFormat
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import java.util.zip.ZipInputStream

// Read theme tokens at composition time. Cached vals here can retain black text after
// switching from Light to Dark mode (or vice versa) while the process stays alive.
private val FilesBg get() = LuoPalette.background
private val FilesSilver get() = LuoPalette.text
private val FilesMuted get() = LuoPalette.muted

class FilesActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            MaterialTheme(
                colorScheme = darkColorScheme(
                    background = FilesBg,
                    surface = LuoPalette.surface,
                    primary = FilesSilver,
                    onBackground = FilesSilver,
                    onSurface = FilesSilver,
                    secondary = FilesMuted,
                    onSecondary = FilesBg
                ),
                typography = LuoTypography
            ) { LuoFilesScreen { finish() } }
        }
    }
}

private data class LuoFileRow(val file: DocumentFile, val name: String, val folder: Boolean, val size: Long)
private data class PdfPreviewState(val bitmap: Bitmap, val page: Int, val pageCount: Int)
private val imageExtensions = setOf("jpg", "jpeg", "png", "webp", "gif", "bmp", "heic", "heif", "avif")
private val convertibleImageExtensions = setOf("jpg", "jpeg", "png", "webp", "bmp")
private val videoExtensions = setOf("mp4", "m4v", "3gp", "3g2", "webm", "mkv", "mov", "avi", "ts", "mts", "m2ts", "ogv")
private val audioExtensions = setOf("mp3", "m4a", "aac", "wav", "ogg", "flac", "amr", "opus", "aiff", "aif", "mid", "midi", "wma")
private val textExtensions = setOf("txt", "md", "csv", "tsv", "json", "xml", "html", "htm", "log", "ini", "yaml", "yml", "properties", "rtf", "kt", "java", "js", "ts", "css", "py", "sh", "sql", "gradle", "toml", "conf", "cfg", "srt", "vtt")

/** Decode conversion inputs with a bounded working resolution to avoid OOM on large camera images. */
private fun decodeLuoConversionBitmap(context: android.content.Context, uri: Uri, maxEdge: Int = 2600): Bitmap? {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) } ?: return null
    val decodePlan = calculateLuoConversionBitmapDecodePlan(
        bounds.outWidth,
        bounds.outHeight,
        maxEdge = maxEdge
    ) ?: return null
    val options = BitmapFactory.Options().apply {
        inSampleSize = decodePlan.sampleSize
        inPreferredConfig = Bitmap.Config.ARGB_8888
    }
    return context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, options) }
}

private fun convertLuoImage(context: android.content.Context, source: DocumentFile, destination: DocumentFile, format: String, quality: Int): Boolean {
    val bitmap = decodeLuoConversionBitmap(context, source.uri) ?: return false
    try {
        val (mime, suffix, codec) = when (format.lowercase()) {
            "png" -> Triple("image/png", "png", Bitmap.CompressFormat.PNG)
            "webp" -> Triple("image/webp", "webp", Bitmap.CompressFormat.WEBP)
            else -> Triple("image/jpeg", "jpg", Bitmap.CompressFormat.JPEG)
        }
        val base = (source.name ?: "Image").substringBeforeLast('.', "Image").ifBlank { "Image" }
        var name = "$base.$suffix"; var index = 2
        while (destination.findFile(name) != null) { name = "$base ($index).$suffix"; index++ }
        val output = destination.createFile(mime, name) ?: return false
        try {
            val saved = context.contentResolver.openOutputStream(output.uri, "w")?.use {
                bitmap.compress(codec, quality.coerceIn(55, 100), it)
            } ?: false
            if (!saved || !verifyLuoOutputSignature(context, output, suffix)) {
                output.delete()
                return false
            }
            return true
        } catch (failure: Throwable) {
            runCatching { output.delete() }
            throw failure
        }
    } finally { bitmap.recycle() }
}

private fun uniqueConvertedName(destination: DocumentFile, base: String, suffix: String): String {
    var name = "$base.$suffix"; var index = 2
    while (destination.findFile(name) != null) { name = "$base ($index).$suffix"; index++ }
    return name
}


private suspend fun convertLuoImagesToPdf(context: android.content.Context, images: List<DocumentFile>, destination: DocumentFile): Boolean {
    if (images.isEmpty()) return false
    require(images.size <= 100) { "Image-to-PDF supports up to 100 pages per document." }
    val pdf = PdfDocument()
    var pageCount = 0
    var totalPixels = 0L
    try {
        images.forEachIndexed { index, source ->
            currentCoroutineContext().ensureActive()
            val bitmap = decodeLuoConversionBitmap(context, source.uri) ?: return false
            try {
                totalPixels += bitmap.width.toLong() * bitmap.height.toLong()
                require(totalPixels <= 48_000_000L) { "Selected images exceed Luo Converter's safe PDF pixel budget." }
                val pageWidth = 595; val pageHeight = 842; val margin = 22f
                val scale = minOf((pageWidth - margin * 2) / bitmap.width.toFloat(), (pageHeight - margin * 2) / bitmap.height.toFloat())
                val width = bitmap.width * scale; val height = bitmap.height * scale
                val left = (pageWidth - width) / 2f; val top = (pageHeight - height) / 2f
                val info = PdfDocument.PageInfo.Builder(pageWidth, pageHeight, index + 1).create()
                val page = pdf.startPage(info)
                page.canvas.drawColor(android.graphics.Color.WHITE)
                page.canvas.drawBitmap(bitmap, null, android.graphics.RectF(left, top, left + width, top + height), android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG or android.graphics.Paint.FILTER_BITMAP_FLAG))
                pdf.finishPage(page)
                pageCount++
            } finally { bitmap.recycle() }
        }
        if (pageCount == 0) return false
        val stem = (images.first().name ?: "Images").substringBeforeLast('.', "Images").ifBlank { "Images" }
        val output = destination.createFile("application/pdf", uniqueConvertedName(destination, "$stem-collection", "pdf")) ?: return false
        try {
            val saved = context.contentResolver.openOutputStream(output.uri, "w")?.use {
                pdf.writeTo(it)
                true
            } ?: false
            if (!saved || !verifyLuoOutputSignature(context, output, "pdf")) {
                output.delete()
                return false
            }
            return true
        } catch (failure: Throwable) {
            runCatching { output.delete() }
            throw failure
        }
    } finally { pdf.close() }
}

private suspend fun convertLuoPdfToImages(context: android.content.Context, source: DocumentFile, destination: DocumentFile, format: String, quality: Int): Int {
    val descriptor = context.contentResolver.openFileDescriptor(source.uri, "r") ?: return 0
    var renderer: PdfRenderer? = null
    var converted = 0
    var totalPixels = 0L
    val createdOutputs = mutableListOf<DocumentFile>()
    val stem = (source.name ?: "Document").substringBeforeLast('.', "Document").ifBlank { "Document" }
    try {
        val activeRenderer = PdfRenderer(descriptor)
        renderer = activeRenderer
        require(activeRenderer.pageCount in 1..100) { "PDF image export supports 1–100 pages per file." }
        for (index in 0 until activeRenderer.pageCount) {
            currentCoroutineContext().ensureActive()
            val page = activeRenderer.openPage(index)
            try {
                require(page.width > 0 && page.height > 0) { "PDF contains an invalid page size." }
                val scale = minOf(2.2f, 1800f / maxOf(page.width, page.height).toFloat())
                val width = (page.width * scale).toInt().coerceAtLeast(1)
                val height = (page.height * scale).toInt().coerceAtLeast(1)
                totalPixels += width.toLong() * height.toLong()
                require(totalPixels <= 48_000_000L) {
                    "PDF exceeds Luo Converter's safe raster pixel budget. Split it into smaller page ranges first."
                }
                val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
                try {
                    page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                    val png = format.equals("png", true)
                    val webp = format.equals("webp", true)
                    val suffix = if (png) "png" else if (webp) "webp" else "jpg"
                    val mime = if (png) "image/png" else if (webp) "image/webp" else "image/jpeg"
                    val name = uniqueConvertedName(destination, "$stem-page-${index + 1}", suffix)
                    val output = destination.createFile(mime, name) ?: error("Couldn't create exported page ${index + 1}.")
                    createdOutputs += output
                    val saved = context.contentResolver.openOutputStream(output.uri, "w")?.use {
                        bitmap.compress(if (png) Bitmap.CompressFormat.PNG else if (webp) Bitmap.CompressFormat.WEBP else Bitmap.CompressFormat.JPEG, quality.coerceIn(55, 100), it)
                    } ?: false
                    require(saved) { "Couldn't save exported page ${index + 1}." }
                    require(verifyLuoOutputSignature(context, output, suffix)) {
                        "Exported page ${index + 1} failed its file-signature check."
                    }
                    converted++
                } finally { bitmap.recycle() }
            } finally { page.close() }
        }
    } catch (failure: Throwable) {
        createdOutputs.forEach { output -> runCatching { output.delete() } }
        throw failure
    } finally { runCatching { renderer?.close() }; descriptor.close() }
    return converted
}

private fun convertLuoVideoFrame(context: android.content.Context, source: DocumentFile, destination: DocumentFile): Boolean {
    val retriever = MediaMetadataRetriever()
    try {
        retriever.setDataSource(context, source.uri)

        val sourceWidth = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)
            ?.toIntOrNull() ?: error("Video dimensions are unavailable; this file cannot be safely decoded.")
        val sourceHeight = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)
            ?.toIntOrNull() ?: error("Video dimensions are unavailable; this file cannot be safely decoded.")
        val durationMs = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
            ?.toLongOrNull()

        val supportsScaledDecode = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1
        val decodePlan = calculateLuoVideoFrameDecodePlan(
            sourceWidth = sourceWidth,
            sourceHeight = sourceHeight,
            supportsScaledDecode = supportsScaledDecode
        ) ?: error(
            if (!supportsScaledDecode) {
                "This video is too large to safely extract on Android 8.0. Use a smaller video or a newer Android version."
            } else {
                "This video's dimensions exceed Luo Converter's safe frame budget."
            }
        )

        val timeUs = chooseLuoVideoFrameTimeUs(durationMs)
        fun frameAt(time: Long): Bitmap? = if (decodePlan.useScaledDecoder) {
            // API 27+ decodes directly to the bounded output size; never fall back to a full-size frame.
            retriever.getScaledFrameAtTime(
                time,
                MediaMetadataRetriever.OPTION_CLOSEST_SYNC,
                decodePlan.width,
                decodePlan.height
            )
        } else {
            retriever.getFrameAtTime(time, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
        }

        val bitmap = frameAt(timeUs) ?: frameAt(0L) ?: return false
        try {
            val actualPixels = bitmap.width.toLong() * bitmap.height.toLong()
            require(
                bitmap.width > 0 && bitmap.height > 0 &&
                    maxOf(bitmap.width, bitmap.height) <= 1920 &&
                    actualPixels <= 3_686_400L
            ) {
                "The video decoder returned a frame larger than Luo Converter's safe output limit."
            }

            val stem = (source.name ?: "Video").substringBeforeLast('.', "Video").ifBlank { "Video" }
            val output = destination.createFile("image/jpeg", uniqueConvertedName(destination, "$stem-frame", "jpg")) ?: return false
            try {
                val saved = context.contentResolver.openOutputStream(output.uri, "w")?.use {
                    bitmap.compress(Bitmap.CompressFormat.JPEG, 92, it)
                } ?: false
                if (!saved || !verifyLuoOutputSignature(context, output, "jpg")) {
                    output.delete()
                    return false
                }
                return true
            } catch (failure: Throwable) {
                runCatching { output.delete() }
                throw failure
            }
        } finally { bitmap.recycle() }
    } finally { runCatching { retriever.release() } }
}

private fun formatFileSize(bytes: Long): String {
    if (bytes < 1024L) return bytes.toString() + " B"
    val units = listOf("KB", "MB", "GB", "TB")
    var value = bytes.toDouble() / 1024.0
    var unit = units[0]
    for (next in units.drop(1)) { if (value < 1024.0) break; value /= 1024.0; unit = next }
    return DecimalFormat("#,##0.#").format(value) + " " + unit
}

@Composable
private fun LuoFilesScreen(onClose: () -> Unit) {
    val context = LocalContext.current
    val scannerFocusId = remember(context) {
        (context as? android.app.Activity)?.intent?.getStringExtra(LuoDocumentWorkspace.EXTRA_DOCUMENT_ID)
    }
    val prefs = remember { context.getSharedPreferences("luo_files", 0) }
    fun hasBroadStorageAccess(): Boolean = if (Build.VERSION.SDK_INT >= 30) Environment.isExternalStorageManager()
        else context.checkSelfPermission(android.Manifest.permission.READ_EXTERNAL_STORAGE) == android.content.pm.PackageManager.PERMISSION_GRANTED &&
            (Build.VERSION.SDK_INT > 28 || context.checkSelfPermission(android.Manifest.permission.WRITE_EXTERNAL_STORAGE) == android.content.pm.PackageManager.PERMISSION_GRANTED)
    var broadAccess by remember { mutableStateOf(hasBroadStorageAccess()) }
    var rootUri by remember { mutableStateOf(prefs.getString("root_uri", null)?.let(Uri::parse)) }
    var currentUri by remember { mutableStateOf(rootUri) }
    var folderStack by remember { mutableStateOf<List<Uri>>(emptyList()) }
    var rows by remember { mutableStateOf<List<LuoFileRow>>(emptyList()) }
    var query by remember { mutableStateOf("") }
    var collectionsExpanded by remember { mutableStateOf(false) }
    var sort by remember { mutableStateOf("NAME") }
    var viewFilter by remember { mutableStateOf("ALL") }
    var favorites by remember { mutableStateOf(prefs.getStringSet("favorites", emptySet())?.toSet() ?: emptySet()) }
    var recentFiles by remember { mutableStateOf(prefs.getStringSet("recent_files", emptySet())?.toList() ?: emptyList()) }
    var selected by remember { mutableStateOf<Set<String>>(emptySet()) }
    var swipedFileKey by remember { mutableStateOf<String?>(null) }
    var confirmDelete by remember { mutableStateOf(false) }
    var folderDialog by remember { mutableStateOf(false) }
    var folderName by remember { mutableStateOf("") }
    var renameTarget by remember { mutableStateOf<DocumentFile?>(null) }
    var renameValue by remember { mutableStateOf("") }
    var batchRenameDialog by remember { mutableStateOf(false) }
    var batchRenamePattern by remember { mutableStateOf("Luo-{n}-{name}") }
    var batchRenameStart by remember { mutableStateOf("1") }
    var batchRenameWidth by remember { mutableStateOf("2") }
    var previewTarget by remember { mutableStateOf<DocumentFile?>(null) }
    var secureExportTarget by remember { mutableStateOf<DocumentFile?>(null) }
    var secureExportPassword by remember { mutableStateOf("") }
    var secureExportError by remember { mutableStateOf<String?>(null) }
    var secureExportBusy by remember { mutableStateOf(false) }
    var previewText by remember { mutableStateOf<String?>(null) }
    var previewLoading by remember { mutableStateOf(false) }
    var pdfPreview by remember { mutableStateOf<PdfPreviewState?>(null) }
    var previewJob by remember { mutableStateOf<Job?>(null) }
    var hashJob by remember { mutableStateOf<Job?>(null) }
    var hashLoading by remember { mutableStateOf(false) }
    var hashDialog by remember { mutableStateOf<String?>(null) }
    fun clearPdfPreview() {
        val old = pdfPreview
        pdfPreview = null
        if (old?.bitmap?.isRecycled == false) old.bitmap.recycle()
    }
    fun replacePdfPreview(next: PdfPreviewState?) {
        val old = pdfPreview
        pdfPreview = next
        if (old?.bitmap !== next?.bitmap && old?.bitmap?.isRecycled == false) old.bitmap.recycle()
    }
    var audioPlayer by remember { mutableStateOf<MediaPlayer?>(null) }
    var audioPlaying by remember { mutableStateOf(false) }
    var audioPreparing by remember { mutableStateOf(false) }
    var audioError by remember { mutableStateOf<String?>(null) }
    var externalOpenAvailable by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var folderLoadError by remember { mutableStateOf<String?>(null) }
    var transferMode by remember { mutableStateOf<String?>(null) }
    var transferItems by remember { mutableStateOf<List<DocumentFile>>(emptyList()) }
    var editorTarget by remember { mutableStateOf<DocumentFile?>(null) }
    var editorContent by remember { mutableStateOf("") }
    var editorOpen by remember { mutableStateOf(false) }
    var editorSaving by remember { mutableStateOf(false) }
    var convertDialog by remember { mutableStateOf(false) }
    var pdfToolsDialog by remember { mutableStateOf(false) }
    var pdfOperation by remember { mutableStateOf("MERGE") }
    var pdfPageRange by remember { mutableStateOf("1-3") }
    var convertFormat by remember { mutableStateOf("jpg") }
    var convertQuality by remember { mutableFloatStateOf(90f) }
    var refresh by remember { mutableIntStateOf(0) }
    var scannerDocuments by remember { mutableStateOf<List<LuoScannerDocument>>(emptyList()) }
    val scope = rememberCoroutineScope()
    DisposableEffect(Unit) {
        onDispose {
            runCatching { audioPlayer?.release() }
            audioPlayer = null
            audioPlaying = false
            audioPreparing = false
            previewJob?.cancel()
            hashJob?.cancel()
            pdfPreview?.bitmap?.let { if (!it.isRecycled) it.recycle() }
            pdfPreview = null
        }
    }

    val storageSettings = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        broadAccess = hasBroadStorageAccess()
        if (broadAccess) {
            val uri = Uri.fromFile(Environment.getExternalStorageDirectory())
            rootUri = uri; currentUri = uri; folderStack = emptyList(); selected = emptySet()
            prefs.edit().putString("root_uri", uri.toString()).apply()
            refresh++
        }
    }
    val legacyPermissionRequest = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        broadAccess = hasBroadStorageAccess()
        if (broadAccess) {
            val uri = Uri.fromFile(Environment.getExternalStorageDirectory())
            rootUri = uri; currentUri = uri; folderStack = emptyList()
            prefs.edit().putString("root_uri", uri.toString()).apply()
            refresh++
        }
    }
    fun requestBroadAccess() {
        if (Build.VERSION.SDK_INT >= 30) {
            val intent = Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, Uri.parse("package:" + context.packageName))
            runCatching { storageSettings.launch(intent) }.onFailure {
                storageSettings.launch(Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION))
            }
        } else {
            val permissions = if (Build.VERSION.SDK_INT <= 28) arrayOf(android.Manifest.permission.READ_EXTERNAL_STORAGE, android.Manifest.permission.WRITE_EXTERNAL_STORAGE)
                else arrayOf(android.Manifest.permission.READ_EXTERNAL_STORAGE)
            legacyPermissionRequest.launch(permissions)
        }
    }

    LaunchedEffect(broadAccess) {
        if (broadAccess && rootUri?.scheme != "file") {
            val uri = Uri.fromFile(Environment.getExternalStorageDirectory())
            rootUri = uri; currentUri = uri; folderStack = emptyList()
            prefs.edit().putString("root_uri", uri.toString()).apply()
        } else if (!broadAccess && rootUri?.scheme == "file") {
            rootUri = null; currentUri = null; folderStack = emptyList()
            prefs.edit().remove("root_uri").apply()
        }
    }

    val chooseFolder = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) {
            val persisted = runCatching {
                context.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
                true
            }.getOrElse {
                runCatching {
                    context.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    true
                }.getOrDefault(false)
            }
            rootUri = uri; currentUri = uri; folderStack = emptyList(); selected = emptySet()
            if (persisted) {
                prefs.edit().putString("root_uri", uri.toString()).apply()
            } else {
                prefs.edit().remove("root_uri").apply()
                Toast.makeText(context, "This provider doesn't allow saved folder access. The folder may need to be selected again next time.", Toast.LENGTH_LONG).show()
            }
            refresh++
        }
    }
    val importFiles = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        val folder = resolveCurrentFolder(context, rootUri, currentUri)
        if (folder != null && uris.isNotEmpty()) scope.launch {
            busy = true
            try {
                val results = withContext(Dispatchers.IO) { uris.map { uri -> importInto(context, uri, folder) } }
                val count = results.count { it }
                val failed = results.size - count
                val message = if (failed == 0) "$count files imported" else "$count imported · $failed couldn't be imported"
                Toast.makeText(context, message, Toast.LENGTH_LONG).show()
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                Toast.makeText(context, "Import cancelled. Completed files were kept.", Toast.LENGTH_LONG).show()
                throw cancelled
            } catch (error: Exception) {
                Toast.makeText(context, error.localizedMessage ?: "Import failed", Toast.LENGTH_LONG).show()
            } finally {
                busy = false
                refresh++
            }
        }
    }

    val chooseTransferDestination = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        val mode = transferMode
        val sources = transferItems
        transferMode = null
        transferItems = emptyList()
        if (uri != null && mode != null && sources.isNotEmpty()) {
            runCatching {
                context.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
            }
            val destination = DocumentFile.fromTreeUri(context, uri)
            if (destination == null) {
                Toast.makeText(context, "Couldn't access the selected destination.", Toast.LENGTH_LONG).show()
            } else {
                scope.launch {
                    busy = true
                    try {
                        val result = withContext(Dispatchers.IO) {
                            transferDocuments(context, sources, destination, mode == "MOVE")
                        }
                        selected = emptySet()
                        Toast.makeText(context, "${result.first} completed · ${result.second} failed", Toast.LENGTH_LONG).show()
                    } catch (cancelled: kotlinx.coroutines.CancellationException) {
                        Toast.makeText(context, "Transfer cancelled. Completed items were kept; unfinished copies were rolled back where possible.", Toast.LENGTH_LONG).show()
                        throw cancelled
                    } catch (error: Exception) {
                        Toast.makeText(context, error.localizedMessage ?: "Transfer failed", Toast.LENGTH_LONG).show()
                    } finally {
                        busy = false
                        refresh++
                    }
                }
            }
        }
    }

    LaunchedEffect(refresh) {
        scannerDocuments = withContext(Dispatchers.IO) {
            LuoScannerLibrary.load(context).filterNot { it.trashed || it.archived }.sortedByDescending { it.updatedAt }
        }
    }

    LaunchedEffect(rootUri, currentUri, refresh) {
        val root = rootUri
        if (root != null) {
            busy = true
            folderLoadError = null
            try {
                rows = withContext(Dispatchers.IO) {
                    val folder = resolveCurrentFolder(context, root, currentUri)
                        ?: throw SecurityException("Folder access is no longer available")
                    folder.listFiles().map { LuoFileRow(it, it.name ?: "Unnamed", it.isDirectory, it.length()) }
                        .sortedWith(compareBy<LuoFileRow> { !it.folder }.thenBy { it.name.lowercase() })
                }
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
            } catch (error: SecurityException) {
                rows = emptyList()
                folderLoadError = "Folder permission expired or was revoked. Select the folder again to restore access."
            } catch (error: Exception) {
                rows = emptyList()
                folderLoadError = "Couldn't read this folder. The storage provider may be unavailable. Try again or choose another folder."
            } finally {
                busy = false
            }
        } else {
            rows = emptyList()
            folderLoadError = null
        }
    }

    val visible = rows.filter { it.name.contains(query, true) }.filter { row -> when (viewFilter) { "FAVORITES" -> row.file.uri.toString() in favorites; "RECENT" -> row.file.uri.toString() in recentFiles; else -> true } }.let { list ->
        when (sort) { "SIZE" -> list.sortedByDescending { it.size }; "RECENT" -> list.sortedByDescending { it.file.lastModified() }; else -> list }
    }
    val selectedRows = rows.filter { it.file.uri.toString() in selected }
    val currentFolder = remember(rootUri, currentUri) { resolveCurrentFolder(context, rootUri, currentUri) }

    fun preview(row: LuoFileRow) {
        previewJob?.cancel()
        previewJob = null
        hashJob?.cancel()
        hashJob = null
        hashLoading = false
        hashDialog = null
        clearPdfPreview()
        // Never leave the previous preview's decoder/audio session running when switching files.
        runCatching { audioPlayer?.release() }
        audioPlayer = null
        audioPlaying = false
        audioPreparing = false
        audioError = null
        val uriKey = row.file.uri.toString()
        recentFiles = (listOf(uriKey) + recentFiles.filterNot { it == uriKey }).take(100)
        prefs.edit().putStringSet("recent_files", recentFiles.toSet()).apply()
        val extension = row.name.substringAfterLast('.', "").lowercase()
        if (extension == "luosec") {
            previewTarget = null
            secureExportTarget = row.file
            secureExportPassword = ""
            secureExportError = null
            return
        }
        secureExportTarget = null
        val mime = resolveFileMimeType(row.file.type, row.name)
        val image = extension in imageExtensions || mime.startsWith("image/")
        val textFile = extension in textExtensions || mime.startsWith("text/")
        val officeFile = extension in setOf("docx", "pptx", "xlsx")
        val archiveFile = extension == "zip"
        val videoFile = extension in videoExtensions || mime.startsWith("video/")
        val audioFile = extension in audioExtensions || mime.startsWith("audio/")
        externalOpenAvailable = false
        if (image) {
            pdfPreview = null
            previewText = null
            previewLoading = false
            previewTarget = row.file
        } else if (extension == "pdf") {
            previewTarget = row.file
            previewText = null
            previewLoading = true
            previewJob = scope.launch {
                val result = withContext(Dispatchers.IO) { renderPdfPage(context, row.file, 0) }
                replacePdfPreview(result)
                previewLoading = false
                if (result == null) previewText = "Luo Files couldn't render this PDF. The file may be encrypted, damaged, or unsupported."
            }
        } else if (archiveFile) {
            pdfPreview = null
            previewTarget = row.file
            previewText = null
            previewLoading = true
            previewJob = scope.launch {
                previewText = withContext(Dispatchers.IO) { listZipEntries(context, row.file) }
                previewLoading = false
            }
        } else if (officeFile) {
            pdfPreview = null
            previewTarget = row.file
            previewText = null
            previewLoading = true
            previewJob = scope.launch {
                previewText = withContext(Dispatchers.IO) { readOfficePreview(context, row.file, extension) }
                previewLoading = false
            }
        } else if (videoFile || audioFile) {
            pdfPreview = null
            previewText = null
            previewLoading = false
            previewTarget = row.file
        } else if (textFile) {
            pdfPreview = null
            previewTarget = row.file
            previewText = null
            previewLoading = true
            previewJob = scope.launch {
                previewText = withContext(Dispatchers.IO) { readTextPreview(context, row.file) }
                previewLoading = false
            }
        } else {
            previewTarget = row.file
            previewText = "File type: " + (mime.ifBlank { "Unknown" }) + "\nSize: " + formatFileSize(row.size) + "\nLocation: " + (row.file.uri.path ?: row.file.uri.toString()) + "\n\nNo internal viewer is available for this format yet. You can share it or explicitly choose another Android app."
            previewLoading = false
            externalOpenAvailable = true
        }
    }

    fun work(action: suspend () -> Unit) {
        scope.launch {
            busy = true
            try {
                withContext(Dispatchers.IO) { action() }
                selected = emptySet()
                refresh++
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                Toast.makeText(context, error.localizedMessage ?: "File operation failed", Toast.LENGTH_LONG).show()
            } finally {
                busy = false
            }
        }
    }

    LuoGlassBackdrop(showCenterMark = false) {
        Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().imePadding().padding(horizontal = 18.dp)) {
            Row(Modifier.fillMaxWidth().padding(top = 12.dp, bottom = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onClose) { Icon(Icons.Rounded.ArrowBack, "Back", tint = FilesSilver) }
                Column(Modifier.weight(1f)) {
                    Text("LUO FILES", color = FilesSilver, fontSize = 13.sp, fontWeight = FontWeight.Bold, letterSpacing = 2.4.sp)
                    Text(if (rootUri == null) "Your files, under your control" else visible.size.toString() + " items · " + formatFileSize(rows.filter { !it.folder }.sumOf { it.size }), color = FilesMuted, fontSize = 11.sp)
                }
                IconButton(onClick = { requestBroadAccess() }) { Icon(Icons.Rounded.LockOpen, "Storage access", tint = if (broadAccess) LuoThemeColor(Color(0xFF8DDBB0)) else FilesSilver) }
                IconButton(onClick = { chooseFolder.launch(rootUri) }) { Icon(Icons.Rounded.FolderOpen, "Choose folder", tint = FilesSilver) }
            }
            Surface(
                modifier = Modifier.fillMaxWidth().padding(bottom = 12.dp),
                color = LuoThemeColor(Color(0xFF11141A)),
                shape = RoundedCornerShape(22.dp),
                border = BorderStroke(1.dp, LuoThemeColor(Color(0x55858C96)))
            ) {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(9.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Rounded.Description, null, tint = LuoThemeColor(Color(0xFFAEB4BD)), modifier = Modifier.size(22.dp))
                        Column(Modifier.weight(1f).padding(start = 9.dp)) {
                            Text("LUO DOCUMENT COLLECTIONS", color = FilesSilver, fontSize = 10.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.2.sp)
                            Text(scannerDocuments.size.toString() + " active documents · synced with Luo Scanner", color = FilesMuted, fontSize = 10.sp)
                        }
                        TextButton(onClick = { collectionsExpanded = !collectionsExpanded }) { Text(if (collectionsExpanded) "Collapse" else "Explore") }
                        TextButton(onClick = { context.startActivity(Intent(context, LuoScannerActivity::class.java)) }) { Text("Open") }
                    }
                    if (collectionsExpanded) {
                        if (scannerDocuments.isEmpty()) {
                            Text("Scanned documents, tags, smart groups and timelines will appear here.", color = FilesMuted, fontSize = 11.sp)
                        } else {
                            val collections = scannerDocuments.map { it.folder }.distinct().take(8)
                            val smartTags = scannerDocuments.flatMap { it.tags }.distinct().take(8)
                            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                collections.forEach { collection ->
                                    AssistChip(onClick = {
                                        val first = scannerDocuments.firstOrNull { it.folder == collection }
                                        if (first != null) context.startActivity(LuoDocumentWorkspace.openInScanner(context, first.id))
                                    }, label = { Text(collection) }, leadingIcon = { Icon(Icons.Rounded.Folder, null) })
                                }
                                smartTags.forEach { tag ->
                                    AssistChip(onClick = {
                                        val first = scannerDocuments.firstOrNull { tag in it.tags }
                                        if (first != null) context.startActivity(LuoDocumentWorkspace.openInScanner(context, first.id))
                                    }, label = { Text("#" + tag) }, leadingIcon = { Icon(Icons.Rounded.Label, null) })
                                }
                            }
                            val visibleScannerDocuments = if (scannerFocusId != null) {
                                scannerDocuments.sortedBy { it.id != scannerFocusId }
                            } else scannerDocuments
                            visibleScannerDocuments.take(6).forEach { doc ->
                                Surface(
                                    color = LuoThemeColor(Color(0xFF11141A)),
                                    shape = RoundedCornerShape(16.dp),
                                    border = BorderStroke(1.dp, LuoThemeColor(Color(0x33858C96))),
                                    modifier = Modifier.fillMaxWidth().clickable {
                                        context.startActivity(LuoDocumentWorkspace.openInScanner(context, doc.id))
                                    }
                                ) {
                                    Row(
                                        Modifier.fillMaxWidth().padding(9.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                                    ) {
                                        val previewUri = doc.pages.firstOrNull()?.let { runCatching { Uri.parse(it) }.getOrNull() }
                                        if (previewUri != null) {
                                            AsyncImage(
                                                model = previewUri,
                                                contentDescription = "Preview of " + doc.title,
                                                modifier = Modifier.size(58.dp, 74.dp),
                                                contentScale = ContentScale.Crop
                                            )
                                        } else {
                                            Surface(color = LuoThemeColor(Color(0xFF555B64)), shape = RoundedCornerShape(10.dp), modifier = Modifier.size(58.dp, 74.dp)) {
                                                Box(contentAlignment = Alignment.Center) {
                                                    Icon(Icons.Rounded.Description, null, tint = LuoThemeColor(Color(0xFFF0F1F4)), modifier = Modifier.size(27.dp))
                                                }
                                            }
                                        }
                                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                            Text(doc.title, color = FilesSilver, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
                                            if (doc.id == scannerFocusId) Text("OPENED FROM LUO SCANNER", color = LuoThemeColor(Color(0xFFAEB4BD)), fontSize = 8.sp, fontWeight = FontWeight.Bold)
                                            Text(doc.folder + " · " + doc.pages.size + " pages", color = FilesMuted, fontSize = 9.sp, maxLines = 1)
                                            if (doc.tags.isNotEmpty()) Text(doc.tags.take(3).joinToString("  ·  ") { "#$it" }, color = LuoThemeColor(Color(0xFF9299A4)), fontSize = 9.sp, maxLines = 1)
                                            Text("Updated · " + java.text.DateFormat.getDateTimeInstance(java.text.DateFormat.SHORT, java.text.DateFormat.SHORT).format(java.util.Date(doc.updatedAt)), color = FilesMuted, fontSize = 8.sp)
                                            val related = scannerDocuments.filter { other ->
                                                other.id != doc.id && (other.folder == doc.folder || other.tags.intersect(doc.tags.toSet()).isNotEmpty())
                                            }.take(2)
                                            if (related.isNotEmpty()) Text("Related · " + related.joinToString(", ") { it.title }, color = LuoThemeColor(Color(0xFF9299A4)), fontSize = 8.sp, maxLines = 1)
                                        }
                                        IconButton(onClick = { context.startActivity(LuoDocumentWorkspace.openInAi(context, doc.id)) }) {
                                            Icon(Icons.Rounded.AutoAwesome, "Ask Luo AI", tint = LuoThemeColor(Color(0xFFAEB4BD)))
                                        }
                                    }
                                }
                            }
                            val duplicates = scannerDocuments.groupBy { it.markdown.trim().lowercase() }.values.filter { it.size > 1 && it.first().markdown.isNotBlank() }.flatten()
                            if (duplicates.isNotEmpty()) Text("Possible duplicate documents: " + duplicates.map { it.title }.distinct().take(3).joinToString(", "), color = LuoThemeColor(Color(0xFFFFD78A)), fontSize = 10.sp)
                        }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = { context.startActivity(Intent(context, LuoScannerActivity::class.java)) }, modifier = Modifier.weight(1f)) {
                            Icon(Icons.Rounded.DocumentScanner, null); Spacer(Modifier.width(5.dp)); Text("Scan")
                        }
                        OutlinedButton(onClick = {
                            val target = scannerDocuments.firstOrNull()
                            if (target != null) context.startActivity(LuoDocumentWorkspace.openInAi(context, target.id))
                        }, enabled = scannerDocuments.isNotEmpty(), modifier = Modifier.weight(1f)) {
                            Icon(Icons.Rounded.AutoAwesome, null); Spacer(Modifier.width(5.dp)); Text("Ask AI")
                        }
                    }
                }
            }
            if (rootUri == null) {
                Spacer(Modifier.height(24.dp))
                Surface(Modifier.fillMaxWidth(), color = LuoThemeColor(Color(0xFF171B22)), shape = RoundedCornerShape(26.dp), border = BorderStroke(1.dp, LuoThemeColor(Color(0x22FFFFFF)))) {
                    Column(Modifier.padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                        Icon(Icons.Rounded.FolderSpecial, null, tint = FilesSilver, modifier = Modifier.size(54.dp))
                        Text("A better home for every file", color = FilesSilver, fontSize = 22.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(top = 16.dp))
                        Text("Manage your shared storage directly, including Downloads, Documents, media and other folders. Android requires your approval for broad file access.", color = FilesMuted, fontSize = 13.sp, modifier = Modifier.padding(top = 8.dp))
                        Button(onClick = { requestBroadAccess() }, modifier = Modifier.fillMaxWidth().padding(top = 20.dp), colors = ButtonDefaults.buttonColors(containerColor = FilesSilver, contentColor = FilesBg)) { Icon(Icons.Rounded.LockOpen, null); Spacer(Modifier.width(8.dp)); Text(if (Build.VERSION.SDK_INT >= 30) "Allow full file access" else "Allow storage access") }
                        OutlinedButton(onClick = { chooseFolder.launch(null) }, modifier = Modifier.fillMaxWidth()) { Icon(Icons.Rounded.FolderOpen, null); Spacer(Modifier.width(8.dp)); Text("Choose one folder instead") }
                    }
                }
            } else {
                Row(Modifier.fillMaxWidth().padding(bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = { currentUri = folderStack.lastOrNull() ?: rootUri; folderStack = folderStack.dropLast(1); selected = emptySet() }, enabled = currentUri != rootUri) {
                        Icon(Icons.Rounded.ArrowUpward, "Go up", tint = FilesSilver)
                    }
                    Column(Modifier.weight(1f)) {
                        Text(currentFolder?.name ?: "Selected folder", color = FilesSilver, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
                        Text("${visible.size} visible · ${rows.count { it.folder }} folders", color = FilesMuted, fontSize = 10.sp)
                    }
                    IconButton(onClick = { refresh++ }) { Icon(Icons.Rounded.Refresh, "Refresh folder", tint = FilesMuted) }
                }
                OutlinedTextField(
                    query, { query = it },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    placeholder = { Text("Search files and folders") },
                    leadingIcon = { Icon(Icons.Rounded.Search, null) },
                    shape = RoundedCornerShape(18.dp),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = FilesSilver,
                        unfocusedBorderColor = LuoThemeColor(Color(0xFF555B64)),
                        focusedContainerColor = LuoThemeColor(Color(0xFF11141A)),
                        unfocusedContainerColor = LuoThemeColor(Color(0xFF11141A)),
                        focusedTextColor = FilesSilver,
                        unfocusedTextColor = FilesSilver,
                        focusedLeadingIconColor = FilesSilver,
                        unfocusedLeadingIconColor = FilesMuted
                    )
                )
                if (currentUri == rootUri) {
                    val quickNames = listOf("Download", "Documents", "Pictures", "DCIM", "Movies", "Music")
                    val quickFolders = rows.filter { it.folder && quickNames.any { name -> it.name.equals(name, true) } }
                    if (quickFolders.isNotEmpty()) Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(vertical = 5.dp), horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                        quickFolders.forEach { shortcut ->
                            AssistChip(onClick = { folderStack = folderStack + (currentUri ?: rootUri!!); currentUri = shortcut.file.uri; selected = emptySet(); query = "" }, label = { Text(shortcut.name) }, leadingIcon = { Icon(Icons.Rounded.Folder, null) })
                        }
                    }
                }
                Row(Modifier.fillMaxWidth().padding(top = 7.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf("ALL", "FAVORITES", "RECENT").forEach { mode ->
                        FilterChip(selected = viewFilter == mode, onClick = { viewFilter = mode }, label = { Text(mode.lowercase().replaceFirstChar { it.uppercase() }) })
                    }
                }
                Row(Modifier.fillMaxWidth().padding(vertical = 7.dp), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("SORT", color = FilesMuted, fontSize = 9.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.sp)
                    listOf("NAME", "RECENT", "SIZE").forEach { mode -> FilterChip(selected = sort == mode, onClick = { sort = mode }, label = { Text(mode.lowercase().replaceFirstChar { it.uppercase() }) }) }
                    Spacer(Modifier.weight(1f))
                    IconButton(onClick = { folderDialog = true }) { Icon(Icons.Rounded.CreateNewFolder, "New folder", tint = FilesSilver) }
                    IconButton(onClick = { importFiles.launch(arrayOf("*/*")) }) { Icon(Icons.Rounded.FileDownload, "Import files", tint = FilesSilver) }
                }
                if (selected.isNotEmpty()) {
                    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), verticalAlignment = Alignment.CenterVertically) {
                        Text(selected.size.toString() + " selected", color = FilesMuted, modifier = Modifier.padding(end = 8.dp))
                        IconButton(onClick = {
                            val chosen = visible.filter { it.file.uri.toString() in selected && !it.folder }
                            if (chosen.isEmpty()) Toast.makeText(context, "Select image files to convert.", Toast.LENGTH_SHORT).show()
                            else if (chosen.any { row -> val ext = row.name.substringAfterLast('.', "").lowercase(); ext !in convertibleImageExtensions && ext != "pdf" && ext !in videoExtensions }) Toast.makeText(context, "Some selected formats do not have a conversion engine yet. Select images, PDFs, or videos.", Toast.LENGTH_LONG).show()
                            else convertDialog = true
                        }) { Icon(Icons.Rounded.AutoFixHigh, "Convert selected images", tint = FilesSilver) }
                        if (visible.any { it.file.uri.toString() in selected && !it.folder && it.name.substringAfterLast('.', "").equals("pdf", true) }) {
                            IconButton(onClick = {
                                val pdfCount = visible.count { it.file.uri.toString() in selected && !it.folder && it.name.substringAfterLast('.', "").equals("pdf", true) }
                                pdfOperation = if (pdfCount > 1) "MERGE" else "ROTATE"
                                pdfToolsDialog = true
                            }) { Icon(Icons.Rounded.PictureAsPdf, "PDF Toolbox", tint = FilesSilver) }
                        }
                        IconButton(onClick = {
                            if (selectedRows.size > 1) {
                                batchRenameDialog = true
                            } else {
                                selectedRows.firstOrNull()?.let { renameTarget = it.file; renameValue = it.name }
                            }
                        }) { Icon(Icons.Rounded.Edit, if (selectedRows.size > 1) "Batch rename" else "Rename", tint = FilesSilver) }
                        IconButton(onClick = {
                            val chosen = visible.filter { it.file.uri.toString() in selected }
                            if (!LuoShare.shareUris(context, chosen.map { it.file.uri }, "*/*", "Share files")) {
                                Toast.makeText(context, "These items couldn't be shared. Try selecting files from a supported provider.", Toast.LENGTH_LONG).show()
                            }
                        }) { Icon(Icons.Rounded.Share, "Share", tint = FilesSilver) }
                        IconButton(onClick = {
                            val chosen = visible.filter { it.file.uri.toString() in selected && !it.folder }
                            if (chosen.isNotEmpty()) VaultIntents.openUris(context, chosen.map { it.file.uri })
                            else Toast.makeText(context, "Select files, not folders, to encrypt.", Toast.LENGTH_SHORT).show()
                        }) { Icon(Icons.Rounded.Lock, "Encrypt selected files in Vault", tint = FilesSilver) }
                        IconButton(onClick = {
                            transferItems = visible.filter { it.file.uri.toString() in selected }.map { it.file }
                            transferMode = "COPY"
                            chooseTransferDestination.launch(null)
                        }) { Icon(Icons.Rounded.ContentCopy, "Copy to folder", tint = FilesSilver) }
                        IconButton(onClick = {
                            transferItems = visible.filter { it.file.uri.toString() in selected }.map { it.file }
                            transferMode = "MOVE"
                            chooseTransferDestination.launch(null)
                        }) { Icon(Icons.Rounded.DriveFileMove, "Move to folder", tint = FilesSilver) }
                        IconButton(onClick = { confirmDelete = true }) { Icon(Icons.Rounded.Delete, "Delete", tint = LuoThemeColor(Color(0xFFFF8D8D))) }
                        IconButton(onClick = {
                            val chosen = visible.filter { it.file.uri.toString() in selected && !it.folder }
                            val folder = currentFolder
                            if (folder != null && chosen.isNotEmpty()) work {
                                require(chosen.size <= 2000) { "An archive can contain up to 2,000 selected files." }
                                val zip = folder.createFile("application/zip", "Luo-Archive-" + System.currentTimeMillis() + ".zip")
                                    ?: error("Could not create archive")
                                try {
                                    val output = context.contentResolver.openOutputStream(zip.uri)
                                        ?: error("Could not write archive")
                                    output.use { raw ->
                                        ZipOutputStream(raw).use { stream ->
                                            val usedNames = mutableSetOf<String>()
                                            var totalBytes = 0L
                                            val buffer = ByteArray(64 * 1024)
                                            chosen.forEach { row ->
                                                currentCoroutineContext().ensureActive()
                                                val entryName = uniqueZipEntryName(row.name, usedNames)
                                                stream.putNextEntry(ZipEntry(entryName))
                                                val input = context.contentResolver.openInputStream(row.file.uri)
                                                    ?: error("Could not read ${row.name}")
                                                input.use { source ->
                                                    var fileBytes = 0L
                                                    while (true) {
                                                        currentCoroutineContext().ensureActive()
                                                        val read = readStreamChunkSafely(source, buffer)
                                                        if (read < 0) break
                                                        if (read == 0) continue
                                                        fileBytes += read
                                                        totalBytes += read
                                                        require(fileBytes <= 100L * 1024 * 1024 && totalBytes <= 500L * 1024 * 1024) {
                                                            "Archive creation limit reached (100 MB per file, 500 MB total)."
                                                        }
                                                        stream.write(buffer, 0, read)
                                                    }
                                                }
                                                stream.closeEntry()
                                            }
                                        }
                                    }
                                } catch (failure: Throwable) {
                                    runCatching { zip.delete() }
                                    throw failure
                                }
                            }
                        }) { Icon(Icons.Rounded.FolderZip, "Create ZIP", tint = FilesSilver) }
                    }
                }
                if (busy) LinearProgressIndicator(Modifier.fillMaxWidth(), color = FilesSilver)
                LazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(7.dp)) {
                    items(visible, key = { it.file.uri.toString() }) { row ->
                        val key = row.file.uri.toString()
                        val chosen = key in selected
                        LuoGlassPressable(
                            onClick = {
                                if (selected.isNotEmpty()) selected = if (chosen) selected - key else selected + key
                                else if (row.folder) { folderStack = folderStack + (currentUri ?: rootUri!!); currentUri = row.file.uri; selected = emptySet() }
                                else preview(row)
                            },
                            modifier = Modifier.fillMaxWidth().luoMotionGestures(
                                swipeDirections = setOf(LuoMotionSwipe.LEFT, LuoMotionSwipe.RIGHT),
                                onSwipe = { direction ->
                                    swipedFileKey = if (direction == LuoMotionSwipe.LEFT) key else null
                                },
                                onLongPress = { selected = selected + key; swipedFileKey = null }
                            ),
                            shape = RoundedCornerShape(17.dp)
                        ) {
                            Surface(Modifier.fillMaxWidth().animateContentSize(), shape = RoundedCornerShape(17.dp), color = if (chosen) LuoThemeColor(Color(0x66555B64)) else LuoThemeColor(Color(0xFF11141A)), border = BorderStroke(1.dp, LuoThemeColor(Color(0x33858C96)))) {
                                Row(Modifier.padding(horizontal = 13.dp, vertical = 11.dp), verticalAlignment = Alignment.CenterVertically) {
                                    Surface(
                                        modifier = Modifier.size(42.dp),
                                        shape = RoundedCornerShape(13.dp),
                                        color = LuoThemeColor(Color(0xFF555B64)),
                                        border = BorderStroke(1.dp, LuoThemeColor(Color(0xFF858C96)))
                                    ) {
                                        Box(contentAlignment = Alignment.Center) {
                                            Icon(if (row.folder) Icons.Rounded.Folder else fileIcon(row.name), null, tint = LuoThemeColor(Color(0xFFF0F1F4)), modifier = Modifier.size(22.dp))
                                        }
                                    }
                                    Column(Modifier.weight(1f).padding(horizontal = 12.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                        Text(row.name, color = FilesSilver, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
                                        Text(if (row.folder) "FOLDER" else formatFileSize(row.size) + "  ·  " + (row.file.type ?: "FILE").uppercase(), color = FilesMuted, fontSize = 9.sp, maxLines = 1, letterSpacing = 0.35.sp)
                                    }
                                    if (swipedFileKey == key) {
                                        IconButton(onClick = {
                                            favorites = if (key in favorites) favorites - key else favorites + key
                                            prefs.edit().putStringSet("favorites", favorites).apply()
                                        }) { Icon(if (key in favorites) Icons.Rounded.Star else Icons.Rounded.StarBorder, "Favorite", tint = if (key in favorites) LuoThemeColor(Color(0xFFFFD36E)) else FilesMuted) }
                                        IconButton(onClick = {
                                            if (!row.folder && !LuoShare.shareUris(context, listOf(row.file.uri), row.file.type, "Share file")) {
                                                Toast.makeText(context, "Couldn't share this file.", Toast.LENGTH_LONG).show()
                                            }
                                            swipedFileKey = null
                                        }, enabled = !row.folder) { Icon(Icons.Rounded.Share, "Share", tint = FilesMuted) }
                                        IconButton(onClick = { selected = selected + key; swipedFileKey = null }) { Icon(Icons.Rounded.CheckCircle, "Select", tint = FilesMuted) }
                                        IconButton(onClick = { swipedFileKey = null }) { Icon(Icons.Rounded.Close, "Close actions", tint = FilesMuted) }
                                    } else {
                                        IconButton(onClick = { swipedFileKey = key }) { Icon(Icons.Rounded.MoreHoriz, "More actions", tint = FilesMuted) }
                                    }
                                }
                            }
                        }
                    }
                    if (visible.isEmpty()) item {
                        Column(Modifier.fillMaxWidth().padding(30.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                            Icon(Icons.Rounded.FolderOff, null, tint = FilesMuted, modifier = Modifier.size(40.dp))
                            Text(folderLoadError ?: if (query.isBlank()) "This folder is empty" else "No matching files", color = FilesMuted, modifier = Modifier.padding(top = 8.dp))
                            if (folderLoadError != null) {
                                OutlinedButton(onClick = { if (rootUri != null) refresh++ }, modifier = Modifier.padding(top = 10.dp)) { Text("Try again") }
                                TextButton(onClick = { chooseFolder.launch(null) }) { Text("Choose folder again") }
                            }
                        }
                    }
                }
            }
        }
    }
    previewTarget?.let { target ->
        val imagePreview = (target.type ?: "").startsWith("image/") || target.name?.substringAfterLast('.', "")?.lowercase() in imageExtensions
        AlertDialog(
            onDismissRequest = { previewJob?.cancel(); previewJob = null; hashJob?.cancel(); hashJob = null; hashLoading = false; runCatching { audioPlayer?.release() }; audioPlayer = null; audioPlaying = false; audioPreparing = false; previewTarget = null; previewText = null; clearPdfPreview() },
            title = { Text(target.name ?: "Preview", maxLines = 1) },
            text = {
                if (imagePreview) {
                    AsyncImage(model = target.uri, contentDescription = target.name, modifier = Modifier.fillMaxWidth().heightIn(max = 480.dp), contentScale = ContentScale.Fit)
                } else if ((target.type ?: "").startsWith("video/") || target.name?.substringAfterLast('.', "")?.lowercase() in videoExtensions) {
                    AndroidView(modifier = Modifier.fillMaxWidth().heightIn(min = 220.dp, max = 420.dp), factory = { vc ->
                        VideoView(vc).apply {
                            setMediaController(MediaController(vc).also { it.setAnchorView(this) })
                            setVideoURI(target.uri)
                            setOnPreparedListener { it.isLooping = false; start() }
                        }
                    })
                } else if ((target.type ?: "").startsWith("audio/") || target.name?.substringAfterLast('.', "")?.lowercase() in audioExtensions) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.fillMaxWidth()) {
                        Icon(Icons.Rounded.AudioFile, null, tint = FilesSilver, modifier = Modifier.size(56.dp))
                        Text(target.name ?: "Audio", color = FilesSilver, maxLines = 2)
                        Button(enabled = !audioPreparing, onClick = {
                            if (audioPlayer?.isPlaying == true) {
                                runCatching { audioPlayer?.pause() }
                                audioPlaying = false
                            } else if (audioPlayer != null && !audioPreparing) {
                                runCatching { audioPlayer?.start(); audioPlaying = true }
                                    .onFailure { audioError = it.localizedMessage ?: "Unable to resume audio" }
                            } else if (!audioPreparing) {
                                audioError = null
                                audioPreparing = true
                                runCatching {
                                    MediaPlayer().also { player ->
                                        audioPlayer = player
                                        player.setOnPreparedListener {
                                            audioPreparing = false
                                            runCatching { it.start(); audioPlaying = true }
                                                .onFailure { error -> audioError = error.localizedMessage ?: "Unable to start audio" }
                                        }
                                        player.setOnCompletionListener { audioPlaying = false }
                                        player.setOnErrorListener { failedPlayer, _, _ ->
                                            audioPreparing = false
                                            audioPlaying = false
                                            audioError = "This audio format could not be played"
                                            runCatching { failedPlayer.release() }
                                            if (audioPlayer === failedPlayer) audioPlayer = null
                                            true
                                        }
                                        player.setDataSource(context, target.uri)
                                        player.prepareAsync()
                                    }
                                }.onFailure {
                                    audioPreparing = false
                                    audioPlaying = false
                                    runCatching { audioPlayer?.release() }
                                    audioPlayer = null
                                    audioError = it.localizedMessage ?: "Unable to play audio"
                                }
                            }
                        }) {
                            if (audioPreparing) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                            else Icon(if (audioPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow, null)
                            Text(if (audioPreparing) "Loading…" else if (audioPlaying) "Pause" else "Play")
                        }
                        audioError?.let { Text(it, color = LuoThemeColor(Color(0xFFFF8D8D)), fontSize = 11.sp) }
                    }
                } else if (target.name?.substringAfterLast('.', "")?.equals("pdf", true) == true && pdfPreview != null) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        LuoPdfPageImage(
                            bitmap = pdfPreview!!.bitmap,
                            pageKey = pdfPreview!!.page,
                            contentDescription = "PDF page ${pdfPreview!!.page + 1}",
                            maxHeight = 460.dp
                        )
                        LuoPdfPageControls(
                            pageIndex = pdfPreview!!.page,
                            pageCount = pdfPreview!!.pageCount,
                            loading = previewLoading,
                            onPageChange = { nextPage ->
                                previewJob?.cancel()
                                previewLoading = true
                                previewJob = scope.launch {
                                    val next = withContext(Dispatchers.IO) { renderPdfPage(context, target, nextPage) }
                                    if (next != null) replacePdfPreview(next) else previewText = "Couldn't render this PDF page."
                                    previewLoading = false
                                }
                            }
                        )
                    }
                } else if (previewLoading) {
                    Column { LinearProgressIndicator(Modifier.fillMaxWidth()); Text("Loading preview…", color = FilesMuted, modifier = Modifier.padding(top = 10.dp)) }
                } else {
                    Text(previewText ?: "This file could not be previewed.", color = FilesSilver, fontSize = 12.sp, maxLines = 30)
                }
            },
            confirmButton = {
                Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        if (target.name?.substringAfterLast('.', "")?.equals("zip", true) == true) TextButton(onClick = {
                            val destination = currentFolder
                            if (destination != null) work { extractZipSafely(context, target, destination) }
                            previewTarget = null; previewText = null
                        }) { Text("Extract here") }
                        if (target.name?.substringAfterLast('.', "")?.lowercase() in textExtensions &&
                            previewText != null && !previewText.orEmpty().contains("[Preview limited")) {
                            TextButton(onClick = {
                                editorTarget = target
                                editorContent = previewText.orEmpty()
                                editorOpen = true
                            }) { Text("Edit text") }
                        }
                        if (externalOpenAvailable) TextButton(onClick = { launchExternalFile(context, target) }) { Text("Open with another app") }
                        TextButton(onClick = { previewJob?.cancel(); previewJob = null; hashJob?.cancel(); hashJob = null; hashLoading = false; audioPlayer?.release(); audioPlayer = null; audioPlaying = false; previewTarget = null; previewText = null; clearPdfPreview(); externalOpenAvailable = false }) { Text("Close") }
                    }
                    TextButton(enabled = !hashLoading, onClick = {
                        hashJob?.cancel()
                        hashLoading = true
                        hashJob = scope.launch {
                            try {
                                hashDialog = calculateFileSha256(context, target)
                            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                                throw cancelled
                            } catch (error: Exception) {
                                Toast.makeText(context, "SHA-256 failed: ${error.localizedMessage ?: "read error"}", Toast.LENGTH_LONG).show()
                            } finally {
                                hashLoading = false
                            }
                        }
                    }) { Text(if (hashLoading) "Hashing…" else "Calculate SHA-256") }
                }
            }
        )
    }
    hashDialog?.let { hash ->
        AlertDialog(
            onDismissRequest = { hashDialog = null },
            title = { Text("SHA-256 checksum") },
            text = { Text(hash, color = FilesSilver, fontSize = 12.sp) },
            confirmButton = {
                TextButton(onClick = {
                    val clipboard = context.getSystemService(android.content.Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
                    clipboard.setPrimaryClip(android.content.ClipData.newPlainText("SHA-256", hash))
                    Toast.makeText(context, "SHA-256 copied", Toast.LENGTH_SHORT).show()
                }) { Text("Copy") }
            },
            dismissButton = { TextButton(onClick = { hashDialog = null }) { Text("Close") } }
        )
    }
    if (secureExportTarget != null) {
        val secureTarget = secureExportTarget!!
        AlertDialog(
            onDismissRequest = { if (!secureExportBusy) { secureExportTarget = null; secureExportPassword = ""; secureExportError = null } },
            title = { Text("Open password-protected Luo export") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(secureTarget.name ?: "Luo secure document", color = FilesSilver, fontSize = 12.sp)
                    Text("The file is decrypted locally. The password is never sent to a server.", color = FilesMuted, fontSize = 11.sp)
                    OutlinedTextField(
                        value = secureExportPassword,
                        onValueChange = { secureExportPassword = it; secureExportError = null },
                        modifier = Modifier.fillMaxWidth(),
                        label = { Text("Export password") },
                        visualTransformation = PasswordVisualTransformation(),
                        singleLine = true
                    )
                    secureExportError?.let { Text(it, color = LuoThemeColor(Color(0xFFFFA0A0)), fontSize = 11.sp) }
                    if (secureExportBusy) LinearProgressIndicator(Modifier.fillMaxWidth())
                }
            },
            confirmButton = {
                TextButton(enabled = !secureExportBusy && secureExportPassword.isNotEmpty(), onClick = {
                    val password = secureExportPassword.toCharArray()
                    secureExportBusy = true
                    scope.launch {
                        val result = withContext(Dispatchers.IO) {
                            runCatching {
                                val encrypted = context.contentResolver.openInputStream(secureTarget.uri)?.use { input ->
                                    val output = java.io.ByteArrayOutputStream()
                                    val buffer = ByteArray(64 * 1024)
                                    var total = 0L
                                    while (true) {
                                        val read = input.read(buffer)
                                        if (read < 0) break
                                        total += read
                                        require(total <= 200L * 1024L * 1024L) { "Secure export exceeds the 200 MB open limit." }
                                        output.write(buffer, 0, read)
                                    }
                                    output.toByteArray()
                                } ?: error("Could not read the secure export.")
                                val plain = LuoScannerSecureExport.decrypt(encrypted, password)
                                val directory = File(context.cacheDir, "luo-secure-previews").apply { check(exists() || mkdirs()) }
                                directory.listFiles()?.filter { System.currentTimeMillis() - it.lastModified() > 60L * 60L * 1000L }?.forEach { it.delete() }
                                val output = File.createTempFile("luo-secure-", ".pdf", directory)
                                output.writeBytes(plain)
                                output
                            }
                        }
                        secureExportBusy = false
                        result.onSuccess { file ->
                            secureExportTarget = null
                            secureExportPassword = ""
                            val uri = androidx.core.content.FileProvider.getUriForFile(context, context.packageName + ".provider", file)
                            runCatching {
                                context.startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(uri, "application/pdf").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION))
                            }.onFailure { Toast.makeText(context, "Decrypted securely, but no PDF viewer could open it: " + (it.localizedMessage ?: "viewer unavailable"), Toast.LENGTH_LONG).show() }
                        }.onFailure {
                            secureExportError = it.localizedMessage ?: "Unable to decrypt this export."
                        }
                    }
                }) { Text(if (secureExportBusy) "Opening…" else "Decrypt & open") }
            },
            dismissButton = { TextButton(enabled = !secureExportBusy, onClick = { secureExportTarget = null; secureExportPassword = ""; secureExportError = null }) { Text("Cancel") } }
        )
    }
    if (editorOpen && editorTarget != null) {
        val target = editorTarget!!
        AlertDialog(
            onDismissRequest = { if (!editorSaving) editorOpen = false },
            title = { Text("Edit · " + (target.name ?: "Text file"), maxLines = 1) },
            text = {
                OutlinedTextField(
                    value = editorContent,
                    onValueChange = { value ->
                        if (value.toByteArray(Charsets.UTF_8).size <= 512 * 1024) editorContent = value
                        else Toast.makeText(context, "Text editor limit is 512 KB.", Toast.LENGTH_SHORT).show()
                    },
                    modifier = Modifier.fillMaxWidth().heightIn(min = 260.dp, max = 480.dp),
                    minLines = 12,
                    maxLines = 20,
                    textStyle = MaterialTheme.typography.bodySmall
                )
            },
            confirmButton = {
                TextButton(enabled = !editorSaving, onClick = {
                    scope.launch {
                        editorSaving = true
                        val saveError = try {
                            withContext(Dispatchers.IO) {
                                val bytes = editorContent.toByteArray(Charsets.UTF_8)
                                require(bytes.size <= 512 * 1024) { "Text editor limit is 512 KB." }
                                context.contentResolver.openOutputStream(target.uri, "wt")?.use { it.write(bytes) }
                                    ?: error("Couldn't open this file for writing")
                            }
                            null
                        } catch (cancelled: kotlinx.coroutines.CancellationException) {
                            throw cancelled
                        } catch (error: Exception) {
                            error
                        }
                        editorSaving = false
                        if (saveError == null) {
                            previewText = editorContent
                            editorOpen = false
                            Toast.makeText(context, "File saved", Toast.LENGTH_SHORT).show()
                            refresh++
                        } else {
                            Toast.makeText(context, "Couldn't save file: " + (saveError.localizedMessage ?: "write error"), Toast.LENGTH_LONG).show()
                        }
                    }
                }) { Text(if (editorSaving) "Saving…" else "Save changes") }
            },
            dismissButton = { TextButton(enabled = !editorSaving, onClick = { editorOpen = false }) { Text("Cancel") } }
        )
    }
    if (folderDialog) AlertDialog(onDismissRequest = { folderDialog = false }, title = { Text("New folder") }, text = { OutlinedTextField(folderName, { folderName = it }, singleLine = true, label = { Text("Folder name") }) }, confirmButton = {
        TextButton(onClick = { val name = folderName.trim(); if (name.isNotEmpty()) work { currentFolder?.createDirectory(name) ?: error("Could not create folder") }; folderName = ""; folderDialog = false }) { Text("Create") }
    }, dismissButton = { TextButton(onClick = { folderDialog = false }) { Text("Cancel") } })
    if (pdfToolsDialog) {
        val chosenPdfs = visible.filter { it.file.uri.toString() in selected && !it.folder && it.name.substringAfterLast('.', "").equals("pdf", true) }
        val needsOne = pdfOperation != "MERGE"
        val selectionValid = if (needsOne) chosenPdfs.size == 1 else chosenPdfs.size >= 2
        AlertDialog(
            onDismissRequest = { pdfToolsDialog = false },
            title = { Text("Luo PDF Toolbox") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(chosenPdfs.size.toString() + " PDF file(s) selected · originals are always preserved.", color = FilesMuted, fontSize = 12.sp)
                    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf("MERGE" to "Merge", "SPLIT" to "Extract", "ORDER" to "Reorder", "ROTATE" to "Rotate", "CLEAN" to "Clean metadata", "COMPRESS" to "Compress", "TEXT" to "Text").forEach { (key, label) ->
                            FilterChip(selected = pdfOperation == key, onClick = { pdfOperation = key }, label = { Text(label) })
                        }
                    }
                    if (pdfOperation == "SPLIT" || pdfOperation == "ORDER") {
                        Text("Page range · 1-based", color = FilesMuted, fontSize = 11.sp)
                        OutlinedTextField(value = pdfPageRange, onValueChange = { pdfPageRange = it.take(80) }, modifier = Modifier.fillMaxWidth(), singleLine = true, placeholder = { Text(if (pdfOperation == "ORDER") "Example: 3, 1, 1, 4" else "Example: 1-3, 5, 8-10") })
                    }
                    Text(
                        when (pdfOperation) {
                            "MERGE" -> "PDFs are combined in the current visible file order. Page content stays as PDF content; it is not rasterized."
                            "SPLIT" -> "Selected pages are copied into a new PDF. Example: 1-3, 5, 8-10."
                            "ORDER" -> "Build a new PDF in the exact page order entered. Repeating a page number duplicates that page; omitted pages are not included."
                            "ROTATE" -> "Rotate every page 90° clockwise in a new PDF."
                            "CLEAN" -> "Remove the document information dictionary and embedded XMP metadata. This does not remove identifying text printed visibly on pages."
                            "COMPRESS" -> "Create an offline 120 DPI raster copy (up to 100 pages). This is lossy: selectable text, vector sharpness and form fields are flattened. Originals are preserved."
                            else -> "Extract selectable text to a UTF-8 TXT file. Scanned pages without a text layer need OCR, which is not included yet."
                        },
                        color = FilesMuted,
                        fontSize = 11.sp
                    )
                    if (!selectionValid) Text(if (needsOne) "Choose exactly one PDF for this operation." else "Choose at least two PDFs to merge.", color = LuoThemeColor(Color(0xFFFFB6A8)), fontSize = 11.sp)
                }
            },
            confirmButton = {
                TextButton(enabled = selectionValid, onClick = {
                    pdfToolsDialog = false
                    val folder = currentFolder
                    if (folder != null) work {
                        val result = performLuoPdfTool(context, chosenPdfs.map { it.file }, folder, pdfOperation, pdfPageRange)
                        withContext(Dispatchers.Main) { Toast.makeText(context, result, Toast.LENGTH_LONG).show() }
                    }
                }) { Text("Run tool") }
            },
            dismissButton = { TextButton(onClick = { pdfToolsDialog = false }) { Text("Cancel") } }
        )
    }

    if (convertDialog) {
        AlertDialog(
            onDismissRequest = { convertDialog = false },
            title = { Text("Luo Converter") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    val chosenRows = visible.filter { it.file.uri.toString() in selected && !it.folder }
                    val plan = buildLuoConversionPlan(chosenRows.map { it.name }, convertFormat)
                    Text("${plan.imageCount} image(s) · ${plan.pdfCount} PDF(s) · ${plan.videoCount} video(s). Originals are preserved.", color = FilesMuted)
                    if (plan.imageCount > 0 || plan.pdfCount > 0) Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf("jpg", "png", "webp").forEach { format -> FilterChip(selected = convertFormat == format, onClick = { convertFormat = format }, label = { Text(format.uppercase()) }) }
                        if (plan.imageCount > 0) FilterChip(selected = convertFormat == "pdf", onClick = { convertFormat = "pdf" }, label = { Text("PDF") })
                    }
                    if (plan.imagesToPdf) Text("Selected images will become one multi-page PDF.", color = FilesMuted, fontSize = 11.sp)
                    if (plan.rasterizePdfs) Text("PDF pages will be exported as ${convertFormat.uppercase()} images.", color = FilesMuted, fontSize = 11.sp)
                    if (plan.extractVideoFrames) Text("A representative frame from each video will be exported as JPG.", color = FilesMuted, fontSize = 11.sp)
                    if (plan.unsupportedCount > 0) {
                        Text("${plan.unsupportedCount} selected item(s) have no verified route for this output and will be left unchanged.", color = LuoThemeColor(Color(0xFFFFC477)), fontSize = 11.sp)
                        plan.itemPlans.filterNot { it.supported }.take(3).forEach { item ->
                            Text("• ${item.sourceName}: ${item.unsupportedReason}", color = FilesMuted, fontSize = 10.sp, maxLines = 2)
                        }
                    }
                    if (convertFormat != "png") {
                        Text("Quality · ${convertQuality.toInt()}%", color = FilesMuted)
                        Slider(value = convertQuality, onValueChange = { convertQuality = it }, valueRange = 55f..100f)
                    }
                    Text("Converted copies are saved beside the originals. Processing stays on this device.", color = FilesMuted, fontSize = 11.sp)
                }
            },
            confirmButton = {
                val candidateRows = visible.filter { it.file.uri.toString() in selected && !it.folder }
                val candidatePlan = buildLuoConversionPlan(candidateRows.map { it.name }, convertFormat)
                TextButton(enabled = candidatePlan.itemPlans.any { it.supported }, onClick = {
                convertDialog = false
                val chosen = visible.filter { it.file.uri.toString() in selected && !it.folder }
                val folder = currentFolder
                val plan = buildLuoConversionPlan(chosen.map { it.name }, convertFormat)
                if (folder != null && chosen.isNotEmpty()) work {
                    var created = 0
                    var failed = 0
                    val failureReasons = mutableListOf<String>()

                    suspend fun recordConversion(label: String, operation: suspend () -> Int) {
                        currentCoroutineContext().ensureActive()
                        try {
                            val outputs = operation()
                            if (outputs > 0) created += outputs else {
                                failed++
                                if (failureReasons.size < 2) failureReasons += "$label: no output was produced"
                            }
                        } catch (cancelled: kotlinx.coroutines.CancellationException) {
                            throw cancelled
                        } catch (error: Exception) {
                            failed++
                            if (failureReasons.size < 2) {
                                failureReasons += "$label: ${error.localizedMessage ?: "conversion failed"}"
                            }
                        }
                    }

                    val selectedImages = chosen.filter {
                        it.name.substringAfterLast('.', "").lowercase() in convertibleImageExtensions
                    }
                    if (plan.imagesToPdf) {
                        recordConversion("Images to PDF") {
                            if (convertLuoImagesToPdf(context, selectedImages.map { it.file }, folder)) 1 else 0
                        }
                    } else if (plan.convertImages) {
                        selectedImages.forEach { row ->
                            recordConversion(row.name) {
                                if (convertLuoImage(context, row.file, folder, convertFormat, convertQuality.toInt())) 1 else 0
                            }
                        }
                    }
                    if (plan.rasterizePdfs) {
                        chosen.filter { it.name.substringAfterLast('.', "").equals("pdf", true) }.forEach { row ->
                            recordConversion(row.name) {
                                convertLuoPdfToImages(context, row.file, folder, convertFormat, convertQuality.toInt())
                            }
                        }
                    }
                    if (plan.extractVideoFrames) {
                        chosen.filter { it.name.substringAfterLast('.', "").lowercase() in videoExtensions }.forEach { row ->
                            recordConversion(row.name) {
                                if (convertLuoVideoFrame(context, row.file, folder)) 1 else 0
                            }
                        }
                    }
                    withContext(Dispatchers.Main) {
                        val summary = "Created $created output(s) · $failed failed · ${plan.unsupportedCount} skipped"
                        val details = failureReasons.joinToString(" | ")
                        val message = if (details.isBlank()) summary else "$summary. $details"
                        Toast.makeText(context, message, Toast.LENGTH_LONG).show()
                    }
                }
            }) { Text("Convert") }
            },
            dismissButton = { TextButton(onClick = { convertDialog = false }) { Text("Cancel") } }
        )
    }

    if (confirmDelete) {
        val count = visible.count { it.file.uri.toString() in selected }
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text("Delete " + count + " item(s)?") },
            text = { Text("This permanently removes the selected files and folders from the chosen storage location. This action cannot be undone.") },
            confirmButton = {
                TextButton(onClick = {
                    val chosen = visible.filter { it.file.uri.toString() in selected }
                    confirmDelete = false
                    scope.launch {
                        busy = true
                        try {
                            // SAF providers can fail one delete while allowing the rest.
                            // Attempt every item and keep failed items selected for retry.
                            val failedUris = withContext(Dispatchers.IO) {
                                chosen.filterNot { row -> runCatching { row.file.delete() }.getOrDefault(false) }
                                    .map { it.file.uri.toString() }
                            }
                            selected = failedUris.toSet()
                            refresh++
                            val deleted = chosen.size - failedUris.size
                            val message = if (failedUris.isEmpty()) {
                                "Deleted $deleted item(s)"
                            } else {
                                "Deleted $deleted · ${failedUris.size} couldn't be deleted; failed items remain selected"
                            }
                            Toast.makeText(context, message, Toast.LENGTH_LONG).show()
                        } catch (cancelled: kotlinx.coroutines.CancellationException) {
                            throw cancelled
                        } catch (error: Exception) {
                            Toast.makeText(context, error.localizedMessage ?: "Delete failed", Toast.LENGTH_LONG).show()
                        } finally {
                            busy = false
                        }
                    }
                }) { Text("Delete", color = LuoThemeColor(Color(0xFFFF8D8D))) }
            },
            dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("Cancel") } }
        )
    }
    if (batchRenameDialog) {
        val planResult = runCatching {
            LuoBatchRename.preview(
                selectedNames = selectedRows.map { it.name },
                allExistingNames = rows.map { it.name },
                pattern = batchRenamePattern,
                startNumber = batchRenameStart.toIntOrNull() ?: -1,
                numberWidth = batchRenameWidth.toIntOrNull() ?: 0
            )
        }
        val plan = planResult.getOrNull()
        val valid = plan != null && plan.all { it.newName != null }
        AlertDialog(
            onDismissRequest = { if (!busy) batchRenameDialog = false },
            title = { Text("Batch rename") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = batchRenamePattern,
                        onValueChange = { batchRenamePattern = it.take(120) },
                        singleLine = true,
                        label = { Text("Name pattern") },
                        supportingText = { Text("Use {name}, {n}, and {ext}. The original extension is kept if {ext} is omitted.") }
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(
                            value = batchRenameStart,
                            onValueChange = { batchRenameStart = it.filter(Char::isDigit).take(7) },
                            modifier = Modifier.weight(1f),
                            singleLine = true,
                            label = { Text("Start number") }
                        )
                        OutlinedTextField(
                            value = batchRenameWidth,
                            onValueChange = { batchRenameWidth = it.filter(Char::isDigit).take(1) },
                            modifier = Modifier.weight(1f),
                            singleLine = true,
                            label = { Text("Number width") }
                        )
                    }
                    Text("Preview · ${selectedRows.size} items", color = FilesMuted, fontSize = 12.sp)
                    if (plan != null) {
                        plan.take(8).forEach { item ->
                            Column(verticalArrangement = Arrangement.spacedBy(1.dp)) {
                                Text(item.originalName, color = FilesMuted, fontSize = 11.sp, maxLines = 1)
                                Text(item.newName ?: (item.error ?: "Invalid name"), color = if (item.error == null) FilesSilver else LuoThemeColor(Color(0xFFFF9D91)), fontSize = 12.sp, maxLines = 2)
                            }
                        }
                        if (plan.size > 8) Text("And ${plan.size - 8} more…", color = FilesMuted, fontSize = 11.sp)
                    } else {
                        Text(planResult.exceptionOrNull()?.localizedMessage ?: "Invalid rename pattern.", color = LuoThemeColor(Color(0xFFFF9D91)), fontSize = 12.sp)
                    }
                    if (plan?.any { it.error != null } == true) {
                        Text("Fix all name conflicts before applying. Luo Files will attempt to restore earlier names if a provider rejects part of the batch.", color = LuoThemeColor(Color(0xFFFFB6A8)), fontSize = 11.sp)
                    }
                }
            },
            confirmButton = {
                TextButton(enabled = valid && !busy, onClick = {
                    val items = plan ?: return@TextButton
                    val parent = currentFolder
                    batchRenameDialog = false
                    scope.launch {
                        busy = true
                        try {
                            val renamedCount = withContext(Dispatchers.IO) {
                                val folder = parent ?: error("The current folder is no longer available.")
                                val completed = mutableListOf<Pair<String, String>>()
                                try {
                                    selectedRows.zip(items).forEach { (row, item) ->
                                        val oldName = row.name
                                        val newName = item.newName ?: error("Invalid rename plan.")
                                        if (oldName == newName) return@forEach
                                        val existingTarget = folder.findFile(newName)
                                        if (existingTarget != null && existingTarget.uri != row.file.uri) error("A file named '$newName' already exists.")
                                        if (!row.file.renameTo(newName)) error("Storage provider couldn't rename '$oldName'.")
                                        completed += oldName to newName
                                    }
                                    completed.size
                                } catch (failure: Exception) {
                                    val rollbackFailures = completed.asReversed().filter { (oldName, newName) ->
                                        val renamedFile = folder.findFile(newName)
                                        renamedFile == null || !renamedFile.renameTo(oldName)
                                    }
                                    if (rollbackFailures.isNotEmpty()) {
                                        error("Batch rename stopped. Manual recovery may be needed for: " + rollbackFailures.joinToString { it.second })
                                    }
                                    throw failure
                                }
                            }
                            selected = emptySet()
                            refresh++
                            Toast.makeText(context, "Renamed $renamedCount item(s)", Toast.LENGTH_LONG).show()
                        } catch (cancelled: kotlinx.coroutines.CancellationException) {
                            throw cancelled
                        } catch (error: Exception) {
                            Toast.makeText(context, error.localizedMessage ?: "Batch rename failed", Toast.LENGTH_LONG).show()
                        } finally {
                            busy = false
                        }
                    }
                }) { Text("Apply ${plan?.count { it.newName != null } ?: 0}") }
            },
            dismissButton = { TextButton(enabled = !busy, onClick = { batchRenameDialog = false }) { Text("Cancel") } }
        )
    }
    renameTarget?.let { target -> AlertDialog(onDismissRequest = { renameTarget = null }, title = { Text("Rename item") }, text = { OutlinedTextField(renameValue, { renameValue = it }, singleLine = true) }, confirmButton = {
        TextButton(onClick = { val name = renameValue.trim(); if (name.isNotEmpty()) work { if (!target.renameTo(name)) error("Rename isn't supported by this provider") }; renameTarget = null }) { Text("Rename") }
    }, dismissButton = { TextButton(onClick = { renameTarget = null }) { Text("Cancel") } }) }
}

/** Calculates SHA-256 in bounded memory and checks cancellation between chunks. */
private suspend fun calculateFileSha256(context: android.content.Context, file: DocumentFile): String = withContext(Dispatchers.IO) {
    val digest = Sha256Digest()
    val input = if (file.uri.scheme == "file") {
        File(file.uri.path ?: error("Missing file path")).inputStream()
    } else {
        context.contentResolver.openInputStream(file.uri) ?: error("Cannot read file")
    }
    input.use { stream ->
        val buffer = ByteArray(64 * 1024)
        while (true) {
            kotlinx.coroutines.currentCoroutineContext().ensureActive()
            val read = readStreamChunkSafely(stream, buffer)
            if (read < 0) break
            if (read > 0) digest.update(buffer, 0, read)
        }
    }
    digest.finishHex()
}

private fun listZipEntries(context: android.content.Context, file: DocumentFile): String {
    return runCatching {
        val input = if (file.uri.scheme == "file") {
            File(file.uri.path ?: error("Missing archive path")).inputStream()
        } else {
            context.contentResolver.openInputStream(file.uri) ?: error("Cannot read archive")
        }
        readZipEntryPreview(input)
    }.getOrElse { "Unable to read ZIP archive: " + (it.localizedMessage ?: "invalid archive") }
}
private fun resolveFileMimeType(providerMime: String?, name: String): String {
    val providerValue = providerMime?.trim()?.lowercase().orEmpty()
    if (providerValue.isNotBlank() && providerValue != "application/octet-stream") return providerValue
    return mimeTypeForFileName(name)
}

private fun mimeTypeForFileName(name: String): String {
    val extension = name.substringAfterLast('.', "").lowercase()
    return if (extension.isBlank()) "application/octet-stream"
    else android.webkit.MimeTypeMap.getSingleton().getMimeTypeFromExtension(extension)
        ?: "application/octet-stream"
}

private suspend fun extractZipSafely(context: android.content.Context, archive: DocumentFile, destination: DocumentFile) {
    val input = if (archive.uri.scheme == "file") {
        File(archive.uri.path ?: error("Missing archive path")).inputStream()
    } else {
        context.contentResolver.openInputStream(archive.uri) ?: error("Cannot read archive")
    }
    val createdItems = mutableListOf<DocumentFile>()
    try {
        var totalBytes = 0L
        var entries = 0
        input.use { source -> ZipInputStream(source).use { zip ->
            var entry = zip.nextEntry
            while (entry != null) {
                currentCoroutineContext().ensureActive()
                entries++
                require(entries <= 2000) { "Archive contains too many entries" }
                val parts = normalizeZipEntryPath(entry.name)
                require(parts.isNotEmpty()) { "Archive entry has no usable destination path" }
                if (entry.isDirectory) requireZipDirectoryEntryEmpty(zip)
                if (parts.isNotEmpty()) {
                    var parent = destination
                    parts.dropLast(1).forEach { segment ->
                        val existing = parent.findFile(segment)
                        parent = if (existing != null) {
                            require(existing.isDirectory) { "Archive path conflicts with an existing file: $segment" }
                            existing
                        } else {
                            (parent.createDirectory(segment) ?: error("Cannot create folder: $segment"))
                                .also { createdItems += it }
                        }
                    }
                    val name = parts.last()
                    val existing = parent.findFile(name)
                    if (entry.isDirectory) {
                        if (existing != null) {
                            require(existing.isDirectory) { "Archive folder conflicts with an existing file: $name" }
                        } else {
                            val created = parent.createDirectory(name) ?: error("Cannot create folder: $name")
                            createdItems += created
                        }
                    } else {
                        require(existing == null) { "A file or folder already exists with this name: $name" }
                        // Preserve a useful MIME type so Android and external apps can
                        // recognize extracted documents, images, audio and video files.
                        val target = parent.createFile(mimeTypeForFileName(name), name)
                            ?: error("Cannot create file: $name")
                        createdItems += target
                        val output = context.contentResolver.openOutputStream(target.uri)
                            ?: error("Cannot write file: $name")
                        output.use { out ->
                            val buffer = ByteArray(8192)
                            var written = 0L
                            while (true) {
                                currentCoroutineContext().ensureActive()
                                val read = readStreamChunkSafely(zip, buffer)
                                if (read < 0) break
                                if (read == 0) continue
                                written += read
                                totalBytes += read
                                require(written <= 100L * 1024 * 1024 && totalBytes <= 500L * 1024 * 1024) {
                                    "Archive extraction size limit reached"
                                }
                                out.write(buffer, 0, read)
                            }
                        }
                    }
                }
                zip.closeEntry()
                entry = zip.nextEntry
            }
        } }
    } catch (failure: Throwable) {
        createdItems.asReversed().forEach { created -> runCatching { created.delete() } }
        throw failure
    }
}

private fun resolveCurrentFolder(context: android.content.Context, rootUri: Uri?, currentUri: Uri?): DocumentFile? {
    if (currentUri?.scheme == "file") return documentFolder(context, currentUri)
    val root = rootUri?.let { documentFolder(context, it) } ?: return null
    return findFolder(root, currentUri) ?: root
}

private fun renderPdfPage(context: android.content.Context, file: DocumentFile, pageIndex: Int): PdfPreviewState? {
    return runCatching {
        val page = renderLuoPdfPage(context, file.uri, pageIndex)
        PdfPreviewState(page.bitmap, page.pageIndex, page.pageCount)
    }.getOrNull()
}

private fun documentFolder(context: android.content.Context, uri: Uri): DocumentFile? {
    return if (uri.scheme == "file") uri.path?.let { DocumentFile.fromFile(File(it)) }
    else DocumentFile.fromTreeUri(context, uri)
}

private fun findFolder(root: DocumentFile, target: Uri?): DocumentFile? {
    if (target == null || root.uri == target) return root
    root.listFiles().forEach { child ->
        if (child.uri == target) return child
        if (child.isDirectory) findFolder(child, target)?.let { return it }
    }
    return null
}

private suspend fun importInto(context: android.content.Context, uri: Uri, folder: DocumentFile): Boolean {
    return try {
        val name = context.contentResolver.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)
            ?.use { cursor -> if (cursor.moveToFirst()) cursor.getString(0) else null }
            ?.takeIf { it.isNotBlank() } ?: "Imported-" + System.currentTimeMillis()
        val safeName = uniqueSafeDocumentName(name, folder.listFiles().mapNotNull { it.name }.toSet())
        val mime = resolveFileMimeType(context.contentResolver.getType(uri), safeName)
        val target = folder.createFile(mime, safeName) ?: error("Cannot create destination")
        try {
            context.contentResolver.openInputStream(uri)?.use { input ->
                context.contentResolver.openOutputStream(target.uri)?.use { output ->
                    val buffer = ByteArray(64 * 1024)
                    while (true) {
                        currentCoroutineContext().ensureActive()
                        val read = readStreamChunkSafely(input, buffer)
                        if (read < 0) break
                        if (read > 0) output.write(buffer, 0, read)
                    }
                } ?: error("Cannot write destination")
            } ?: error("Cannot read source")
            true
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            target.delete()
            throw cancelled
        } catch (error: Exception) {
            target.delete()
            false
        }
    } catch (cancelled: kotlinx.coroutines.CancellationException) {
        throw cancelled
    } catch (error: Exception) {
        false
    }
}

private suspend fun transferDocuments(
    context: android.content.Context,
    sources: List<DocumentFile>,
    destination: DocumentFile,
    move: Boolean
): Pair<Int, Int> {
    var completed = 0
    var failed = 0
    for (source in sources) {
        currentCoroutineContext().ensureActive()
        // Track every created node, not just the root. SAF providers do not all
        // recursively delete non-empty directories, so root-only rollback can leak
        // partially copied folders after an error or cancellation.
        val createdItems = mutableListOf<DocumentFile>()
        try {
            val sourceId = runCatching { DocumentsContract.getDocumentId(source.uri) }.getOrNull()
            val destinationId = runCatching { DocumentsContract.getTreeDocumentId(destination.uri) }.getOrNull()
            if (sourceId != null && destinationId != null &&
                (destinationId == sourceId || destinationId.startsWith(sourceId.trimEnd('/') + "/"))) {
                error("A folder cannot be copied or moved into itself or one of its subfolders")
            }
            val destinationNames = destination.listFiles().mapNotNull { it.name?.lowercase() }.toMutableSet()
            copyDocumentTree(context, source, destination, 0, mutableSetOf(), createdItems, destinationNames)
            currentCoroutineContext().ensureActive()
            if (move && !source.delete()) {
                error("Couldn't remove the original item; the copied destination was rolled back")
            }
            completed++
            // Keep the new copy only after the entire transfer (and source deletion for MOVE) succeeds.
            createdItems.clear()
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            createdItems.asReversed().forEach { item -> runCatching { item.delete() } }
            throw cancelled
        } catch (error: Exception) {
            createdItems.asReversed().forEach { item -> runCatching { item.delete() } }
            failed++
        }
    }
    return completed to failed
}

private suspend fun copyDocumentTree(
    context: android.content.Context,
    source: DocumentFile,
    destination: DocumentFile,
    depth: Int,
    visited: MutableSet<String>,
    createdItems: MutableList<DocumentFile>,
    destinationNames: MutableSet<String>
): DocumentFile {
    require(depth <= 64) { "Folder nesting is too deep to copy safely" }
    require(visited.add(source.uri.toString())) { "A folder loop was detected" }
    val sourceName = source.name?.takeIf { it.isNotBlank() } ?: "Copied item"
    val targetName = uniqueSafeDocumentName(sourceName, destinationNames)
    val target = (if (source.isDirectory) destination.createDirectory(targetName)
        else destination.createFile(resolveFileMimeType(source.type, sourceName), targetName))
        ?: error("Couldn't create $targetName")
    destinationNames += targetName.lowercase()
    createdItems += target
    try {
        if (source.isDirectory) {
            val childDestinationNames = mutableSetOf<String>()
            for (child in source.listFiles()) {
                currentCoroutineContext().ensureActive()
                copyDocumentTree(context, child, target, depth + 1, visited, createdItems, childDestinationNames)
            }
        } else {
            context.contentResolver.openInputStream(source.uri)?.use { input ->
                context.contentResolver.openOutputStream(target.uri, "w")?.use { output ->
                    val buffer = ByteArray(64 * 1024)
                    while (true) {
                        currentCoroutineContext().ensureActive()
                        val read = readStreamChunkSafely(input, buffer)
                        if (read < 0) break
                        if (read > 0) output.write(buffer, 0, read)
                    }
                } ?: error("Couldn't write $targetName")
            } ?: error("Couldn't read $sourceName")
        }
        return target
    } catch (error: Exception) {
        target.delete()
        throw error
    } finally {
        visited.remove(source.uri.toString())
    }
}

private fun readOfficePreview(context: android.content.Context, file: DocumentFile, extension: String): String {
    return runCatching {
        val source = if (file.uri.scheme == "file") {
            File(file.uri.path ?: error("Missing file path")).inputStream()
        } else {
            context.contentResolver.openInputStream(file.uri) ?: error("Cannot read file")
        }
        source.use { input ->
            java.util.zip.ZipInputStream(input).use { zip ->
                val result = StringBuilder()
                var totalExpandedBytes = 0
                var scannedEntries = 0
                var matchedEntries = 0
                var entry = zip.nextEntry
                // Every entry is consumed through the same limits, including irrelevant
                // metadata/assets. closeEntry() must never drain an unbounded entry.
                while (entry != null && scannedEntries < 200 && matchedEntries < 30 && result.length < 100000) {
                    scannedEntries++
                    val wanted = when (extension) {
                        "docx" -> entry.name == "word/document.xml"
                        "pptx" -> entry.name.startsWith("ppt/slides/slide") && entry.name.endsWith(".xml")
                        "xlsx" -> entry.name == "xl/sharedStrings.xml" || (entry.name.startsWith("xl/worksheets/sheet") && entry.name.endsWith(".xml"))
                        else -> false
                    }
                    val remainingTotal = 8 * 1024 * 1024 - totalExpandedBytes
                    val entryBytes = readZipEntryLimited(zip, minOf(2 * 1024 * 1024, remainingTotal))
                    totalExpandedBytes += entryBytes.size
                    if (wanted) {
                        val xml = entryBytes.toString(Charsets.UTF_8)
                        val extracted = extractLuoOfficeXmlText(xml, extension)
                        if (extracted.isNotBlank()) result.append(extracted).append("\n")
                        matchedEntries++
                    }
                    zip.closeEntry()
                    entry = zip.nextEntry
                }
                if (result.isBlank()) {
                    if (entry != null && scannedEntries >= 200) "Office preview limited to the first 200 archive entries."
                    else "No readable text was found in this Office file."
                } else {
                    if (entry != null && (scannedEntries >= 200 || matchedEntries >= 30)) {
                        result.append("\n[Preview limited to the first 200 archive entries or 30 document sections]")
                    }
                    result.toString().take(100000)
                }
            }
        }
    }.getOrElse { "Office preview unavailable: " + (it.localizedMessage ?: "invalid document") }
}

private fun readTextPreview(context: android.content.Context, file: DocumentFile): String {
    return runCatching {
        context.contentResolver.openInputStream(file.uri)?.use { input ->
            val output = java.io.ByteArrayOutputStream()
            val buffer = ByteArray(8192)
            var total = 0
            while (total < 512 * 1024) {
                val read = readStreamChunkSafely(input, buffer, minOf(buffer.size, 512 * 1024 - total))
                if (read <= 0) break
                output.write(buffer, 0, read)
                total += read
            }
            val suffix = if (total >= 512 * 1024) "\n\n[Preview limited to 512 KB]" else ""
            output.toString(Charsets.UTF_8.name()) + suffix
        } ?: "Unable to read this file."
    }.getOrElse { "Preview unavailable: " + (it.localizedMessage ?: "read error") }
}

private fun launchExternalFile(context: android.content.Context, file: DocumentFile) {
    runCatching {
        val mime = resolveFileMimeType(file.type, file.name.orEmpty()).takeIf { it != "application/octet-stream" } ?: "*/*"
        val intent = Intent(Intent.ACTION_VIEW).apply { setDataAndType(file.uri, mime); addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION) }
        context.startActivity(Intent.createChooser(intent, "Open file"))
    }.onFailure { Toast.makeText(context, "No app can open this file", Toast.LENGTH_SHORT).show() }
}

private fun fileIcon(name: String) = when (name.substringAfterLast('.', "").lowercase()) {
    "pdf" -> Icons.Rounded.PictureAsPdf
    "doc", "docx", "txt", "rtf" -> Icons.Rounded.Description
    "jpg", "jpeg", "png", "webp", "gif", "bmp", "heic", "heif", "avif" -> Icons.Rounded.Image
    "mp3", "wav", "m4a", "flac", "aac", "ogg", "amr", "opus", "wma" -> Icons.Rounded.AudioFile
    "mp4", "m4v", "3gp", "3g2", "webm", "mkv", "mov", "avi", "ts", "mts", "m2ts", "ogv" -> Icons.Rounded.VideoFile
    "zip", "rar", "7z" -> Icons.Rounded.FolderZip
    else -> Icons.Rounded.InsertDriveFile
}
