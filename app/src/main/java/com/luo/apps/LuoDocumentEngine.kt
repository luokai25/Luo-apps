package com.luo.apps

import android.content.Context
import android.net.Uri
import app.opendocument.core.DecodedFile
import app.opendocument.core.Document
import app.opendocument.core.Html
import app.opendocument.core.HtmlConfig
import app.opendocument.core.HtmlPage
import app.opendocument.core.HtmlService
import app.opendocument.core.Odr
import app.opendocument.core.PdfFile
import app.opendocument.core.TextFile
import java.io.File
import java.io.FileOutputStream
import java.io.InputStream
import java.util.UUID

internal data class LuoWordPage(val name: String, val relativePath: String)

internal class LuoWordSession(
    val id: String,
    val historyKey: String,
    var originalUri: Uri?,
    val fileName: String,
    val extension: String,
    val sourceFile: File,
    val sessionRoot: File,
    val renderDirectory: File,
    val pages: List<LuoWordPage>,
    val formatLabel: String,
    val canEdit: Boolean,
    val canAnnotate: Boolean,
    val readOnlyPreview: Boolean,
    val isCodeText: Boolean = false,
    var codeText: String? = null
) {
    val isPdf: Boolean get() = extension == "pdf"
    val canSave: Boolean get() = !readOnlyPreview && (canEdit || canAnnotate)
    val assetRoot: File get() = sessionRoot.parentFile ?: sessionRoot

    fun pageUrl(index: Int): String {
        val page = pages.getOrNull(index.coerceIn(0, pages.lastIndex)) ?: pages.first()
        val path = android.net.Uri.encode("rendered/${page.relativePath}", "/")
        return "https://appassets.androidplatform.net/luoword/$id/$path"
    }

    /**
     * Applies the editor's version-3 operation envelope to a fresh copy of the last saved source.
     * This makes a cancelled/failed export retry-safe: the live editor log is not consumed until
     * the destination write succeeds.
     */
    fun exportBytes(
        operations: String?,
        annotations: String?,
        editedText: String? = null,
        layoutSettings: LuoWordLayoutSettings? = null,
        spreadsheetOperations: String? = null
    ): ByteArray {
        if (isCodeText) {
            return LuoWordCodeEditor.export(extension, editedText ?: codeText.orEmpty())
        }
        val decoded = Odr.open(sourceFile.absolutePath)
        var document: Document? = null
        var textFile: TextFile? = null
        var pdfFile: PdfFile? = null
        try {
            document = when {
                decoded.isDocumentFile -> decoded.asDocumentFile().document()
                decoded.isCsvFile -> decoded.asCsvFile().document()
                decoded.isMarkdownFile -> decoded.asMarkdownFile().document()
                else -> null
            }
            textFile = if (decoded.isTextFile) decoded.asTextFile() else null
            pdfFile = if (decoded.isPdfFile) decoded.asPdfFile() else null

            return when {
                pdfFile != null -> {
                    if (canAnnotate && !annotations.isNullOrBlank() && annotations != "null") {
                        pdfFile.annotate(annotations)
                    } else {
                        sourceFile.readBytes()
                    }
                }
                document != null -> {
                    if (canEdit && !operations.isNullOrBlank() && operations != "null") {
                        document.edit(operations)
                    }
                    val saved = document.saveToMemory()
                    val laidOut = if (extension == "docx" && layoutSettings != null) {
                        LuoWordDocxLayoutEditor.apply(saved, layoutSettings)
                    } else saved
                    val tracked = if (extension == "docx" && layoutSettings?.trackChanges == true) {
                        LuoWordDocxTrackChanges.apply(sourceFile.readBytes(), laidOut, layoutSettings.revisionAuthor)
                    } else laidOut
                    if (extension in setOf("xlsx", "ods") && !spreadsheetOperations.isNullOrBlank()) {
                        LuoSpreadsheetPackageEditor.apply(tracked, extension, spreadsheetOperations)
                    } else tracked
                }
                textFile != null -> {
                    if (canEdit && !operations.isNullOrBlank() && operations != "null") {
                        textFile.edit(operations)
                    }
                    textFile.saveToMemory()
                }
                else -> sourceFile.readBytes()
            }
        } finally {
            runCatching { document?.close() }
            runCatching { textFile?.close() }
            runCatching { pdfFile?.close() }
            runCatching { decoded.close() }
        }
    }

    fun replaceSource(bytes: ByteArray) {
        val temporary = File(sessionRoot, "source-next.$extension")
        FileOutputStream(temporary).use { output ->
            output.write(bytes)
            output.fd.sync()
        }
        val current = sourceFile
        if (isCodeText) codeText = bytes.toString(Charsets.UTF_8)
        if (current.exists() && !current.delete()) {
            temporary.delete()
            throw IllegalStateException("Could not replace the saved document snapshot.")
        }
        if (!temporary.renameTo(current)) {
            temporary.copyTo(current, overwrite = true)
            temporary.delete()
        }
    }

    fun close() {
        runCatching { sessionRoot.deleteRecursively() }
    }
}

internal object LuoDocumentEngine {
    private const val MAX_DOCUMENT_BYTES = 128L * 1024L * 1024L
    private const val ENGINE_FOLDER = "luoword"

    fun openUri(
        context: Context,
        uri: Uri,
        displayName: String,
        historyKey: String,
        readOnlyPreview: Boolean = false
    ): LuoWordSession {
        val root = createSessionRoot(context)
        val extension = extensionOf(displayName)
        val source = File(root, "source.$extension")
        try {
            val input = context.contentResolver.openInputStream(uri)
                ?: throw IllegalArgumentException("Android could not open this document.")
            input.use { copyBounded(it, source) }
            return openPrepared(root, source, displayName, historyKey, readOnlyPreview, uri)
        } catch (error: Throwable) {
            root.deleteRecursively()
            throw error
        }
    }

    fun openFile(
        context: Context,
        file: File,
        displayName: String,
        historyKey: String,
        readOnlyPreview: Boolean = false,
        originalUri: Uri? = null
    ): LuoWordSession {
        val root = createSessionRoot(context)
        val extension = extensionOf(displayName)
        val source = File(root, "source.$extension")
        try {
            require(file.isFile) { "The selected document is no longer available." }
            require(file.length() <= MAX_DOCUMENT_BYTES) { "This document is larger than Luo Word's 128 MB mobile import limit." }
            file.inputStream().use { copyBounded(it, source) }
            return openPrepared(root, source, displayName, historyKey, readOnlyPreview, originalUri)
        } catch (error: Throwable) {
            root.deleteRecursively()
            throw error
        }
    }

    private fun openPrepared(
        root: File,
        source: File,
        displayName: String,
        historyKey: String,
        readOnlyPreview: Boolean,
        originalUri: Uri?
    ): LuoWordSession {
        var decoded: DecodedFile? = null
        var document: Document? = null
        var textFile: TextFile? = null
        var pdfFile: PdfFile? = null
        var service: HtmlService? = null
        try {
            val extension = extensionOf(displayName)
            if (extension in LuoWordCodeEditor.supportedExtensions) {
                val renderDirectory = File(root, "rendered").apply { mkdirs() }
                File(renderDirectory, "editor.html").writeText(LuoWordCodeEditor.html, Charsets.UTF_8)
                val sourceText = source.readText(Charsets.UTF_8)
                return LuoWordSession(
                    id = root.name,
                    historyKey = historyKey,
                    originalUri = originalUri,
                    fileName = displayName,
                    extension = extension,
                    sourceFile = source,
                    sessionRoot = root,
                    renderDirectory = renderDirectory,
                    pages = listOf(LuoWordPage("Source", "editor.html")),
                    formatLabel = labelFor(displayName),
                    canEdit = !readOnlyPreview,
                    canAnnotate = false,
                    readOnlyPreview = readOnlyPreview,
                    isCodeText = true,
                    codeText = sourceText
                )
            }

            if (LuoWordMediaPreview.isMedia(extension)) {
                val renderDirectory = File(root, "rendered").apply { mkdirs() }
                File(renderDirectory, "media.html").writeText(
                    LuoWordMediaPreview.mediaHtml(extension, displayName),
                    Charsets.UTF_8
                )
                return LuoWordSession(
                    id = root.name,
                    historyKey = historyKey,
                    originalUri = originalUri,
                    fileName = displayName,
                    extension = extension,
                    sourceFile = source,
                    sessionRoot = root,
                    renderDirectory = renderDirectory,
                    pages = listOf(LuoWordPage("Preview", "media.html")),
                    formatLabel = labelFor(displayName),
                    canEdit = false,
                    canAnnotate = false,
                    readOnlyPreview = true
                )
            }

            if (LuoWordMediaPreview.isArchive(extension)) {
                val renderDirectory = File(root, "rendered").apply { mkdirs() }
                File(renderDirectory, "archive.html").writeText(
                    LuoWordMediaPreview.archiveHtml(source, displayName),
                    Charsets.UTF_8
                )
                return LuoWordSession(
                    id = root.name,
                    historyKey = historyKey,
                    originalUri = originalUri,
                    fileName = displayName,
                    extension = extension,
                    sourceFile = source,
                    sessionRoot = root,
                    renderDirectory = renderDirectory,
                    pages = listOf(LuoWordPage("Archive", "archive.html")),
                    formatLabel = labelFor(displayName),
                    canEdit = false,
                    canAnnotate = false,
                    readOnlyPreview = true
                )
            }

            decoded = Odr.open(source.absolutePath)
            val capabilities = decoded.capabilities()
            require(capabilities.translateHtml) {
                if (extensionOf(displayName) == "html") {
                    "HTML files need a dedicated safe HTML adapter; this engine build does not decode them yet."
                } else {
                    "Luo Word cannot preview this file's format yet."
                }
            }

            document = when {
                decoded.isDocumentFile -> decoded.asDocumentFile().document()
                decoded.isCsvFile -> decoded.asCsvFile().document()
                decoded.isMarkdownFile -> decoded.asMarkdownFile().document()
                else -> null
            }
            textFile = if (decoded.isTextFile) decoded.asTextFile() else null
            pdfFile = if (decoded.isPdfFile) decoded.asPdfFile() else null

            val canEdit = !readOnlyPreview && (
                (document?.isEditable() == true && document.isSavable()) ||
                    (textFile?.isSavable() == true)
                )
            val canAnnotate = !readOnlyPreview && pdfFile?.isAnnotatable() == true

            val config = HtmlConfig().apply {
                editable = canEdit || canAnnotate
                embedImages = true
                textDocumentMargin = true
                allowExternalContent = false
                pageBorders = true
                textDocumentPagination = true
                textDocumentPageBorders = true
                lazyLayout = true
                lazyLoading = true
                pdfEnforcePermissions = true
                keyboardNavigation = true
                keyboardShortcuts = true
            }

            service = if (document != null) {
                Html.translate(document, config)
            } else {
                Html.translate(decoded, config)
            }

            val renderDirectory = File(root, "rendered").apply { mkdirs() }
            val rendered = service.bringOffline(renderDirectory.absolutePath)
            val pages = rendered.pages().map { page ->
                LuoWordPage(page.name, relativePagePath(renderDirectory, page))
            }
            require(pages.isNotEmpty()) { "The document engine returned no preview pages." }

            return LuoWordSession(
                id = root.name,
                historyKey = historyKey,
                originalUri = originalUri,
                fileName = displayName,
                extension = extensionOf(displayName),
                sourceFile = source,
                sessionRoot = root,
                renderDirectory = renderDirectory,
                pages = pages,
                formatLabel = labelFor(displayName),
                canEdit = canEdit,
                canAnnotate = canAnnotate,
                readOnlyPreview = readOnlyPreview
            )
        } catch (error: Throwable) {
            root.deleteRecursively()
            throw error
        } finally {
            // The offline HTML is self-contained. Native handles are no longer needed by the
            // WebView; saves reopen a fresh handle from sourceFile to keep retries deterministic.
            runCatching { service?.close() }
            runCatching { document?.close() }
            runCatching { textFile?.close() }
            runCatching { pdfFile?.close() }
            runCatching { decoded?.close() }
        }
    }

    private fun createSessionRoot(context: Context): File {
        val parent = File(context.filesDir, ENGINE_FOLDER).apply { mkdirs() }
        return File(parent, UUID.randomUUID().toString()).apply { mkdirs() }
    }

    private fun copyBounded(input: InputStream, destination: File) {
        var total = 0L
        FileOutputStream(destination).use { output ->
            val buffer = ByteArray(64 * 1024)
            while (true) {
                val count = readStreamChunkSafely(input, buffer)
                if (count < 0) break
                total += count
                require(total <= MAX_DOCUMENT_BYTES) {
                    "This document is larger than Luo Word's 128 MB mobile import limit."
                }
                output.write(buffer, 0, count)
            }
            output.fd.sync()
        }
    }

    private fun relativePagePath(renderDirectory: File, page: HtmlPage): String {
        val declared = File(page.path)
        val resolved = if (declared.isAbsolute) declared else File(renderDirectory, page.path)
        val root = renderDirectory.canonicalFile
        val file = resolved.canonicalFile
        require(file.path.startsWith(root.path + File.separator) || file == root) {
            "The document renderer returned a page outside its private workspace."
        }
        require(file.isFile) { "A rendered document page is missing." }
        return file.relativeTo(root).invariantSeparatorsPath
    }

    fun extensionOf(name: String): String {
        val candidate = name.substringAfterLast('.', "bin").lowercase()
        return candidate.filter { it.isLetterOrDigit() }.take(12).ifBlank { "bin" }
    }

    private fun labelFor(name: String): String = when (extensionOf(name)) {
        "pdf" -> "PDF document"
        "docx", "doc", "odt", "rtf" -> "Word document"
        "xlsx", "xls", "ods", "csv" -> "Spreadsheet"
        "pptx", "ppt", "odp" -> "Presentation"
        "txt", "md", "markdown" -> "Text document"
        "html", "htm" -> "HTML document"
        "json" -> "JSON data"
        "xml" -> "XML document"
        "zip", "jar", "apk", "rar", "7z", "tar", "gz", "tgz", "cfb" -> "Archive"
        "png", "jpg", "jpeg", "webp", "bmp", "gif", "tif", "tiff", "heic", "heif", "avif", "svg", "jxl" -> "Image"
        "mp3", "m4a", "ogg", "wav", "flac" -> "Audio"
        "mp4", "mov", "3gp", "mkv", "avi" -> "Video"
        else -> "Document"
    }
}
