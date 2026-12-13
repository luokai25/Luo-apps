package com.luo.apps

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import android.content.Intent
import android.graphics.Paint
import android.graphics.Bitmap
import android.graphics.pdf.PdfRenderer
import android.provider.OpenableColumns
import android.graphics.pdf.PdfDocument
import android.net.Uri
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import java.io.OutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID
import java.io.ByteArrayOutputStream
import java.util.zip.ZipInputStream

private val NotesBg = Color(0xFF090B10)
private val NotesText = Color(0xFFE9EDF4)
private val NotesMuted = Color(0xFFA3ADBA)
private val NoteTints = listOf(
    0xFF202A38.toInt(), 0xFF303044.toInt(), 0xFF3B302A.toInt(),
    0xFF243A35.toInt(), 0xFF3A2934.toInt(), 0xFF30383D.toInt()
)

private data class LuoNote(
    val id: String,
    val title: String,
    val body: String,
    val tags: String,
    val folder: String,
    val tint: Int,
    val pinned: Boolean,
    val archived: Boolean,
    val deleted: Boolean,
    val kind: String,
    val updatedAt: Long
)

private data class ExistingNoteContent(
    val title: String, val body: String, val tags: String, val folder: String,
    val tint: Int, val kind: String, val revisionAnchorAt: Long
)

private data class NoteRevision(
    val id: Long,
    val noteId: String,
    val title: String,
    val body: String,
    val tags: String,
    val folder: String,
    val tint: Int,
    val kind: String,
    val createdAt: Long
)

private class NotesStore(context: Context) : SQLiteOpenHelper(context, "luo_notes.db", null, 3) {
    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            """CREATE TABLE notes (
                id TEXT PRIMARY KEY NOT NULL,
                title TEXT NOT NULL,
                body TEXT NOT NULL,
                tags TEXT NOT NULL,
                folder TEXT NOT NULL DEFAULT 'Personal',
                tint INTEGER NOT NULL,
                pinned INTEGER NOT NULL,
                archived INTEGER NOT NULL,
                deleted INTEGER NOT NULL,
                kind TEXT NOT NULL,
                updated_at INTEGER NOT NULL,
                revision_anchor_at INTEGER NOT NULL DEFAULT 0
            )""".trimIndent()
        )
        db.execSQL("CREATE INDEX notes_updated_idx ON notes(updated_at DESC)")
        db.execSQL("CREATE INDEX notes_flags_idx ON notes(deleted, archived, pinned)")
        db.execSQL("""CREATE TABLE note_revisions (
            revision_id INTEGER PRIMARY KEY AUTOINCREMENT,
            note_id TEXT NOT NULL,
            title TEXT NOT NULL,
            body TEXT NOT NULL,
            tags TEXT NOT NULL,
            folder TEXT NOT NULL,
            tint INTEGER NOT NULL,
            kind TEXT NOT NULL,
            created_at INTEGER NOT NULL
        )""".trimIndent())
        db.execSQL("CREATE INDEX note_revisions_note_idx ON note_revisions(note_id, created_at DESC)")
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        if (oldVersion < 2) db.execSQL("ALTER TABLE notes ADD COLUMN folder TEXT NOT NULL DEFAULT 'Personal'")
        if (oldVersion < 3) {
            db.execSQL("ALTER TABLE notes ADD COLUMN revision_anchor_at INTEGER NOT NULL DEFAULT 0")
            db.execSQL("UPDATE notes SET revision_anchor_at=updated_at WHERE revision_anchor_at=0")
            db.execSQL("""CREATE TABLE note_revisions (
                revision_id INTEGER PRIMARY KEY AUTOINCREMENT,
                note_id TEXT NOT NULL,
                title TEXT NOT NULL,
                body TEXT NOT NULL,
                tags TEXT NOT NULL,
                folder TEXT NOT NULL,
                tint INTEGER NOT NULL,
                kind TEXT NOT NULL,
                created_at INTEGER NOT NULL
            )""".trimIndent())
            db.execSQL("CREATE INDEX note_revisions_note_idx ON note_revisions(note_id, created_at DESC)")
        }
    }

    fun save(note: LuoNote) {
        val now = System.currentTimeMillis()
        val previous = writableDatabase.rawQuery("SELECT title, body, tags, folder, tint, kind, revision_anchor_at FROM notes WHERE id=?", arrayOf(note.id)).use { cursor ->
            if (cursor.moveToFirst()) ExistingNoteContent(
                cursor.getString(0), cursor.getString(1), cursor.getString(2), cursor.getString(3),
                cursor.getInt(4), cursor.getString(5), cursor.getLong(6)
            ) else null
        }
        var revisionAnchor = previous?.revisionAnchorAt?.takeIf { it > 0L } ?: now
        if (previous != null) {
            val contentChanged = previous.title != note.title || previous.body != note.body || previous.tags != note.tags || previous.folder != note.folder || previous.tint != note.tint || previous.kind != note.kind
            val hasMeaningfulContent = previous.title.isNotBlank() || previous.body.isNotBlank() || previous.tags.isNotBlank()
            if (contentChanged && hasMeaningfulContent && now - revisionAnchor >= 120_000L) {
                insertRevision(note.id, previous.title, previous.body, previous.tags, previous.folder, previous.tint, previous.kind, now)
                revisionAnchor = now
            }
        }
        val values = ContentValues().apply {
            put("id", note.id)
            put("title", note.title)
            put("body", note.body)
            put("tags", note.tags)
            put("folder", note.folder.ifBlank { "Personal" })
            put("tint", note.tint)
            put("pinned", if (note.pinned) 1 else 0)
            put("archived", if (note.archived) 1 else 0)
            put("deleted", if (note.deleted) 1 else 0)
            put("kind", note.kind)
            put("updated_at", note.updatedAt)
            put("revision_anchor_at", revisionAnchor)
        }
        writableDatabase.insertWithOnConflict("notes", null, values, SQLiteDatabase.CONFLICT_REPLACE)
    }

    private fun insertRevision(noteId: String, title: String, body: String, tags: String, folder: String, tint: Int, kind: String, createdAt: Long) {
        val values = ContentValues().apply {
            put("note_id", noteId); put("title", title); put("body", body); put("tags", tags)
            put("folder", folder); put("tint", tint); put("kind", kind); put("created_at", createdAt)
        }
        writableDatabase.insert("note_revisions", null, values)
        writableDatabase.execSQL("DELETE FROM note_revisions WHERE note_id=? AND revision_id NOT IN (SELECT revision_id FROM note_revisions WHERE note_id=? ORDER BY created_at DESC, revision_id DESC LIMIT 30)", arrayOf(noteId, noteId))
    }

    fun saveRevision(note: LuoNote) {
        val now = System.currentTimeMillis()
        val latest = readableDatabase.rawQuery("SELECT title, body, tags, folder, tint, kind FROM note_revisions WHERE note_id=? ORDER BY created_at DESC, revision_id DESC LIMIT 1", arrayOf(note.id)).use { cursor ->
            if (cursor.moveToFirst()) listOf(cursor.getString(0), cursor.getString(1), cursor.getString(2), cursor.getString(3), cursor.getInt(4).toString(), cursor.getString(5)) else null
        }
        val current = listOf(note.title, note.body, note.tags, note.folder, note.tint.toString(), note.kind)
        if (latest != current) insertRevision(note.id, note.title, note.body, note.tags, note.folder, note.tint, note.kind, now)
        writableDatabase.execSQL("UPDATE notes SET revision_anchor_at=? WHERE id=?", arrayOf<Any>(now, note.id))
    }

    fun listRevisions(noteId: String): List<NoteRevision> {
        val result = mutableListOf<NoteRevision>()
        readableDatabase.rawQuery("SELECT revision_id, note_id, title, body, tags, folder, tint, kind, created_at FROM note_revisions WHERE note_id=? ORDER BY created_at DESC, revision_id DESC LIMIT 30", arrayOf(noteId)).use { cursor ->
            while (cursor.moveToNext()) result += NoteRevision(cursor.getLong(0), cursor.getString(1), cursor.getString(2), cursor.getString(3), cursor.getString(4), cursor.getString(5), cursor.getInt(6), cursor.getString(7), cursor.getLong(8))
        }
        return result
    }

    fun create(kind: String, folder: String): LuoNote {
        val note = LuoNote(UUID.randomUUID().toString(), "", "", "", folder.ifBlank { "Personal" }, NoteTints.first(), false, false, false, kind, System.currentTimeMillis())
        save(note)
        return note
    }

    fun list(filter: String, search: String, folder: String): List<LuoNote> {
        val clauses = mutableListOf<String>()
        val args = mutableListOf<String>()
        when (filter) {
            "PINNED" -> clauses += "deleted=0 AND archived=0 AND pinned=1"
            "ARCHIVED" -> clauses += "deleted=0 AND archived=1"
            "TRASH" -> clauses += "deleted=1"
            else -> clauses += "deleted=0 AND archived=0"
        }
        if (search.isNotBlank()) {
            clauses += "(title LIKE ? OR body LIKE ? OR tags LIKE ? OR folder LIKE ?)"
            val query = "%$search%"
            args += query; args += query; args += query; args += query
        }
        if (folder != "All folders") {
            clauses += "folder=?"
            args += folder
        }
        val cursor = readableDatabase.query(
            "notes", null, clauses.joinToString(" AND "), args.toTypedArray(),
            null, null, "pinned DESC, updated_at DESC"
        )
        val result = mutableListOf<LuoNote>()
        cursor.use {
            while (it.moveToNext()) {
                result += LuoNote(
                    id = it.getString(it.getColumnIndexOrThrow("id")),
                    title = it.getString(it.getColumnIndexOrThrow("title")),
                    body = it.getString(it.getColumnIndexOrThrow("body")),
                    tags = it.getString(it.getColumnIndexOrThrow("tags")),
                    folder = it.getString(it.getColumnIndexOrThrow("folder")),
                    tint = it.getInt(it.getColumnIndexOrThrow("tint")),
                    pinned = it.getInt(it.getColumnIndexOrThrow("pinned")) == 1,
                    archived = it.getInt(it.getColumnIndexOrThrow("archived")) == 1,
                    deleted = it.getInt(it.getColumnIndexOrThrow("deleted")) == 1,
                    kind = it.getString(it.getColumnIndexOrThrow("kind")),
                    updatedAt = it.getLong(it.getColumnIndexOrThrow("updated_at"))
                )
            }
        }
        return result
    }

    fun listFolders(): List<String> {
        val folders = mutableListOf<String>()
        readableDatabase.rawQuery("SELECT DISTINCT folder FROM notes WHERE deleted=0 AND archived=0 ORDER BY folder COLLATE NOCASE", null).use { cursor ->
            while (cursor.moveToNext()) folders += cursor.getString(0)
        }
        return folders
    }

    fun permanentlyDelete(id: String) {
        writableDatabase.delete("notes", "id=?", arrayOf(id))
    }
}


private fun exportFileName(note: LuoNote, extension: String): String {
    val base = note.title.trim().ifBlank { "Luo Note" }
        .filterNot { it == '/' || it == '\\' || it == ':' || it == '*' || it == '?' || it == '"' || it == '<' || it == '>' || it == '|' }
        .take(70)
    return "$base.$extension"
}

private fun noteExportText(note: LuoNote): List<String> {
    val lines = mutableListOf<String>()
    lines += note.title.ifBlank { "Untitled note" }
    lines += ""
    lines += "Folder: ${note.folder.ifBlank { "Personal" }}"
    if (note.tags.isNotBlank()) lines += "Tags: ${note.tags}"
    lines += "Updated: " + SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault()).format(Date(note.updatedAt))
    lines += ""
    if (note.kind == "CHECKLIST") {
        note.body.lines().filter { it.isNotBlank() }.forEach { raw ->
            val trimmed = raw.trim()
            val done = trimmed.startsWith("[x]", true)
            val label = if (trimmed.startsWith("[ ]") || done) trimmed.drop(3).trim() else trimmed
            lines += (if (done) "☑ " else "☐ ") + label
        }
    } else {
        lines += note.body.lines()
    }
    return lines
}

private fun writeNotePdf(output: OutputStream, note: LuoNote) {
    val document = PdfDocument()
    val pageWidth = 595
    val pageHeight = 842
    val margin = 48f
    val bodyPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = android.graphics.Color.rgb(38, 45, 56); textSize = 12f }
    val titlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = android.graphics.Color.rgb(20, 27, 38); textSize = 24f; typeface = android.graphics.Typeface.create("sans-serif", android.graphics.Typeface.BOLD) }
    val metaPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = android.graphics.Color.rgb(105, 116, 130); textSize = 9f }
    val lines = noteExportText(note)
    var pageNumber = 0
    var page: PdfDocument.Page? = null
    var canvas: android.graphics.Canvas? = null
    var y = 0f

    fun finishCurrentPage() {
        val currentCanvas = canvas ?: return
        currentCanvas.drawText("Created with Luo Notes · Page $pageNumber", margin, pageHeight - 24f, metaPaint)
        page?.let { document.finishPage(it) }
        page = null
        canvas = null
    }

    fun newPage() {
        finishCurrentPage()
        pageNumber++
        page = document.startPage(PdfDocument.PageInfo.Builder(pageWidth, pageHeight, pageNumber).create())
        canvas = page!!.canvas
        y = margin
        canvas!!.drawText("LUO NOTES", margin, y, metaPaint)
        y += 36f
    }

    try {
        newPage()
        val wrapped = mutableListOf<Pair<String, Boolean>>()
        lines.forEachIndexed { index, line ->
            val paint = if (index == 0) titlePaint else bodyPaint
            if (line.isEmpty()) {
                wrapped += "" to (index == 0)
            } else {
                var remaining = line
                while (remaining.isNotEmpty()) {
                    val count = paint.breakText(remaining, true, pageWidth - margin * 2, null).coerceAtLeast(1)
                    wrapped += remaining.substring(0, count) to (index == 0)
                    remaining = remaining.substring(count).trimStart()
                }
            }
        }
        wrapped.forEach { (line, isTitle) ->
            val paint = if (isTitle) titlePaint else bodyPaint
            val lineHeight = if (isTitle) 32f else 19f
            if (y + lineHeight > pageHeight - margin - 20f) newPage()
            if (line.isNotEmpty()) canvas!!.drawText(line, margin, y, paint)
            y += lineHeight
        }
        finishCurrentPage()
        document.writeTo(output)
    } finally {
        document.close()
    }
}

private fun xmlEscape(value: String): String {
    val xmlSafe = value.codePoints().toArray()
        .filter { codePoint ->
            codePoint == 0x9 || codePoint == 0xA || codePoint == 0xD ||
                codePoint in 0x20..0xD7FF || codePoint in 0xE000..0xFFFD ||
                codePoint in 0x10000..0x10FFFF
        }
        .joinToString("") { String(Character.toChars(it)) }
    return xmlSafe.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
}

private fun writeNoteDocx(output: OutputStream, note: LuoNote) {
    val paragraphs = noteExportText(note).flatMap { it.split('\n') }.mapIndexed { index, line ->
        val text = xmlEscape(line)
        val runProperties = if (index == 0) "<w:rPr><w:b/><w:sz w:val=\"32\"/></w:rPr>" else ""
        "<w:p><w:r>$runProperties<w:t xml:space=\"preserve\">$text</w:t></w:r></w:p>"
    }.joinToString("")
    ZipOutputStream(output).use { zip ->
        fun entry(name: String, content: String) {
            zip.putNextEntry(ZipEntry(name))
            zip.write(content.toByteArray(Charsets.UTF_8))
            zip.closeEntry()
        }
        entry("[Content_Types].xml", """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types">
<Default Extension="rels" ContentType="application/vnd.openxmlformats-package.relationships+xml"/>
<Default Extension="xml" ContentType="application/xml"/>
<Override PartName="/word/document.xml" ContentType="application/vnd.openxmlformats-officedocument.wordprocessingml.document.main+xml"/>
</Types>""")
        entry("_rels/.rels", """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
<Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument" Target="word/document.xml"/>
</Relationships>""")
        entry("word/document.xml", """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<w:document xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main"><w:body>$paragraphs<w:sectPr><w:pgSz w:w="11906" w:h="16838"/><w:pgMar w:top="1134" w:right="1134" w:bottom="1134" w:left="1134"/></w:sectPr></w:body></w:document>""")
    }
}

class NotesActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            MaterialTheme(
                colorScheme = darkColorScheme(
                    background = NotesBg,
                    surface = Color(0xFF171B22),
                    primary = NotesText,
                    onBackground = NotesText,
                    onSurface = NotesText
                )
            ) {
                LuoNotesScreen(onClose = { finish() })
            }
        }
    }
}

private data class NotesPdfPage(val bitmap: Bitmap, val pageIndex: Int, val pageCount: Int)

private fun notesDocumentName(context: Context, uri: Uri): String =
    runCatching {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) cursor.getString(0) else null
        }
    }.getOrNull() ?: uri.lastPathSegment?.substringAfterLast('/') ?: "Document"

private fun renderNotesPdfPage(context: Context, uri: Uri, pageIndex: Int): NotesPdfPage {
    val descriptor = context.contentResolver.openFileDescriptor(uri, "r") ?: error("Luo Notes couldn't open this PDF.")
    descriptor.use { pfd -> PdfRenderer(pfd).use { renderer ->
        require(renderer.pageCount > 0) { "This PDF has no readable pages." }
        val index = pageIndex.coerceIn(0, renderer.pageCount - 1)
        renderer.openPage(index).use { page ->
            val scale = minOf(1.5f, 1400f / maxOf(page.width, page.height).toFloat())
            val bitmap = Bitmap.createBitmap((page.width * scale).toInt().coerceAtLeast(1), (page.height * scale).toInt().coerceAtLeast(1), Bitmap.Config.ARGB_8888)
            bitmap.eraseColor(android.graphics.Color.WHITE)
            page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
            return NotesPdfPage(bitmap, index, renderer.pageCount)
        }
    } }
}

private fun readNotesDocxText(context: Context, uri: Uri): String {
    val input = context.contentResolver.openInputStream(uri) ?: error("Unable to read this Word document.")
    input.use { source -> ZipInputStream(source).use { zip ->
        var totalExpanded = 0
        var entries = 0
        var documentXml: ByteArray? = null
        var entry = zip.nextEntry
        while (entry != null) {
            entries++
            require(entries <= 200) { "This Word document contains too many package entries." }
            val bytes = ByteArrayOutputStream()
            val buffer = ByteArray(8192)
            var entryBytes = 0
            while (true) {
                val count = zip.read(buffer)
                if (count < 0) break
                if (count == 0) continue
                entryBytes += count
                totalExpanded += count
                require(entryBytes <= 2 * 1024 * 1024 && totalExpanded <= 8 * 1024 * 1024) {
                    "Word document exceeds Luo Notes' safe preview limits."
                }
                if (entry.name == "word/document.xml") bytes.write(buffer, 0, count)
            }
            if (entry.name == "word/document.xml") documentXml = bytes.toByteArray()
            zip.closeEntry()
            entry = zip.nextEntry
        }
        val xml = documentXml ?: error("This DOCX file has no main document content.")
        return extractLuoOfficeXmlText(xml.toString(Charsets.UTF_8), "docx")
    } }
}

@Composable
private fun LuoNotesScreen(onClose: () -> Unit) {
    val context = LocalContext.current
    val store = remember { NotesStore(context.applicationContext) }
    val scope = rememberCoroutineScope()
    var notes by remember { mutableStateOf<List<LuoNote>>(emptyList()) }
    var filter by remember { mutableStateOf("ALL") }
    var selectedFolder by remember { mutableStateOf("All folders") }
    var folderNames by remember { mutableStateOf(listOf("Personal")) }
    var search by remember { mutableStateOf("") }
    var draft by remember { mutableStateOf<LuoNote?>(null) }
    var refresh by remember { mutableIntStateOf(0) }
    var pendingExportNote by remember { mutableStateOf<LuoNote?>(null) }
    var documentUri by remember { mutableStateOf<Uri?>(null) }
    var documentName by remember { mutableStateOf("") }
    var documentKind by remember { mutableStateOf("") }
    var documentText by remember { mutableStateOf("") }
    var documentPdfPage by remember { mutableStateOf<NotesPdfPage?>(null) }
    var documentPageLoading by remember { mutableStateOf(false) }
    var documentError by remember { mutableStateOf<String?>(null) }
    var documentLoadJob by remember { mutableStateOf<Job?>(null) }
    val latestDocumentPdfPage by rememberUpdatedState(documentPdfPage)
    val latestDocumentLoadJob by rememberUpdatedState(documentLoadJob)

    fun closeDocumentPreview() {
        documentLoadJob?.cancel()
        documentLoadJob = null
        documentPdfPage?.bitmap?.let { if (!it.isRecycled) it.recycle() }
        documentPdfPage = null
        documentUri = null
        documentText = ""
        documentError = null
        documentPageLoading = false
    }

    fun loadDocumentPdfPage(pageIndex: Int) {
        val uri = documentUri ?: return
        documentLoadJob?.cancel()
        documentPageLoading = true
        documentError = null
        documentLoadJob = scope.launch {
            try {
                val page = withContext(Dispatchers.IO) { renderNotesPdfPage(context, uri, pageIndex) }
                if (documentUri == uri) {
                    val previous = documentPdfPage
                    documentPdfPage = page
                    previous?.bitmap?.let { if (!it.isRecycled) it.recycle() }
                } else {
                    page?.bitmap?.let { if (!it.isRecycled) it.recycle() }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                if (documentUri == uri) documentError = error.localizedMessage ?: "Unable to render this page."
            } finally {
                if (documentUri == uri) documentPageLoading = false
            }
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            latestDocumentLoadJob?.cancel()
            latestDocumentPdfPage?.bitmap?.let { if (!it.isRecycled) it.recycle() }
        }
    }
    var noteRevisions by remember { mutableStateOf<List<NoteRevision>>(emptyList()) }
    var showCreateMenu by remember { mutableStateOf(false) }
    val lifecycleOwner = context as? ComponentActivity
    val latestDraft by rememberUpdatedState(draft)

    val documentPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            runCatching { context.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
            documentLoadJob?.cancel()
            documentLoadJob = null
            documentPdfPage?.bitmap?.let { if (!it.isRecycled) it.recycle() }
            documentPdfPage = null
            documentUri = uri
            documentName = notesDocumentName(context, uri)
            documentError = null
            documentText = ""
            val mime = context.contentResolver.getType(uri).orEmpty().lowercase()
            val extension = documentName.substringAfterLast('.', "").lowercase()
            documentKind = if (mime == "application/pdf" || extension == "pdf") "PDF"
                else if (mime.contains("wordprocessingml") || extension == "docx") "DOCX" else "UNSUPPORTED"
            documentLoadJob = scope.launch {
                documentPageLoading = true
                try {
                    when (documentKind) {
                        "PDF" -> {
                            val page = withContext(Dispatchers.IO) { renderNotesPdfPage(context, uri, 0) }
                            if (documentUri == uri) documentPdfPage = page
                            else page?.bitmap?.let { if (!it.isRecycled) it.recycle() }
                        }
                        "DOCX" -> {
                            val text = withContext(Dispatchers.IO) { readNotesDocxText(context, uri) }
                            if (documentUri == uri) documentText = text
                        }
                        else -> documentError = "Luo Notes currently opens PDF and DOCX documents internally."
                    }
                } catch (cancelled: CancellationException) { throw cancelled }
                catch (error: Exception) {
                    if (documentUri == uri) documentError = error.localizedMessage ?: "This document couldn't be opened."
                } finally {
                    if (documentUri == uri) documentPageLoading = false
                }
            }
        }
    }

    val pdfExporter = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/pdf")) { uri ->
        val noteToExport = pendingExportNote
        pendingExportNote = null
        if (uri != null && noteToExport != null) {
            scope.launch {
                val result = withContext(Dispatchers.IO) {
                    runCatching { context.contentResolver.openOutputStream(uri)?.use { writeNotePdf(it, noteToExport) } ?: error("Unable to open destination") }
                }
                Toast.makeText(context, if (result.isSuccess) "PDF created successfully" else "Couldn't create PDF", Toast.LENGTH_LONG).show()
            }
        }
    }
    val wordExporter = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/vnd.openxmlformats-officedocument.wordprocessingml.document")) { uri ->
        val noteToExport = pendingExportNote
        pendingExportNote = null
        if (uri != null && noteToExport != null) {
            scope.launch {
                val result = withContext(Dispatchers.IO) {
                    runCatching { context.contentResolver.openOutputStream(uri)?.use { writeNoteDocx(it, noteToExport) } ?: error("Unable to open destination") }
                }
                Toast.makeText(context, if (result.isSuccess) "Word document created successfully" else "Couldn't create Word document", Toast.LENGTH_LONG).show()
            }
        }
    }

    suspend fun persistDraft(note: LuoNote): Boolean {
        return try {
            val saved = note.copy(updatedAt = System.currentTimeMillis())
            withContext(Dispatchers.IO) { store.save(saved) }
            true
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            Toast.makeText(context, "Couldn't save this note. Your text is still here; try again.", Toast.LENGTH_LONG).show()
            false
        }
    }

    LaunchedEffect(filter, search, selectedFolder, refresh) {
        try {
            val loaded = withContext(Dispatchers.IO) { store.list(filter, search.trim(), selectedFolder) to store.listFolders() }
            notes = loaded.first
            folderNames = loaded.second.ifEmpty { listOf("Personal") }
            if (selectedFolder != "All folders" && selectedFolder !in folderNames) selectedFolder = "All folders"
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            Toast.makeText(context, "Couldn't load notes. Check device storage and try again.", Toast.LENGTH_LONG).show()
        }
    }

    LaunchedEffect(draft) {
        val current = draft ?: return@LaunchedEffect
        delay(500)
        if (persistDraft(current)) refresh++
    }

    DisposableEffect(lifecycleOwner) {
        val owner = lifecycleOwner ?: return@DisposableEffect onDispose { }
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP) {
                latestDraft?.let { note ->
                    scope.launch {
                        if (persistDraft(note)) refresh++
                    }
                }
            }
        }
        owner.lifecycle.addObserver(observer)
        onDispose { owner.lifecycle.removeObserver(observer) }
    }

    fun openNote(note: LuoNote) { draft = note }

    fun closeNote() {
        val current = draft ?: return
        scope.launch {
            if (persistDraft(current)) {
                draft = null
                refresh++
            }
        }
    }

    fun createNote(kind: String, title: String = "", body: String = "", tags: String = "") {
        scope.launch {
            val created = withContext(Dispatchers.IO) {
                val fresh = store.create(kind, selectedFolder.takeUnless { it == "All folders" } ?: "Personal")
                if (title.isBlank() && body.isBlank() && tags.isBlank()) fresh
                else fresh.copy(title = title, body = body, tags = tags).also { store.save(it) }
            }
            draft = created
            showCreateMenu = false
        }
    }

    fun updateDraft(change: (LuoNote) -> LuoNote) {
        draft = draft?.let { change(it).copy(updatedAt = System.currentTimeMillis()) }
    }

    LuoGlassBackdrop {
        val current = draft
        if (current == null) {
            Column(
                Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().imePadding()
                    .padding(horizontal = 18.dp)
            ) {
                Row(
                    Modifier.fillMaxWidth().padding(top = 12.dp, bottom = 18.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Surface(
                        Modifier.size(42.dp).clip(RoundedCornerShape(15.dp)).clickable(onClick = onClose),
                        color = Color(0x35FFFFFF)
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(Icons.Rounded.ArrowBack, "Back", tint = NotesText)
                        }
                    }
                    Column(Modifier.weight(1f).padding(start = 13.dp)) {
                        Text("LUO NOTES", color = NotesText, fontSize = 13.sp, fontWeight = FontWeight.Bold, letterSpacing = 2.5.sp)
                        Text("A home for every thought", color = NotesMuted, fontSize = 11.sp)
                    }
                    IconButton(onClick = { documentPicker.launch(arrayOf("application/pdf", "application/vnd.openxmlformats-officedocument.wordprocessingml.document")) }) {
                        Icon(Icons.Rounded.FolderOpen, "Open PDF or Word document", tint = NotesText)
                    }
                    Box {
                        IconButton(onClick = { showCreateMenu = true }) {
                            Icon(Icons.Rounded.Add, "Create note or template", tint = NotesText)
                        }
                        DropdownMenu(expanded = showCreateMenu, onDismissRequest = { showCreateMenu = false }) {
                            DropdownMenuItem(text = { Text("Blank note") }, onClick = { createNote("NOTE") }, leadingIcon = { Icon(Icons.Rounded.StickyNote2, null) })
                            DropdownMenuItem(text = { Text("Checklist") }, onClick = { createNote("CHECKLIST") }, leadingIcon = { Icon(Icons.Rounded.Checklist, null) })
                            HorizontalDivider()
                            DropdownMenuItem(text = { Text("Meeting notes template") }, onClick = { createNote("NOTE", "Meeting notes", "Date:\nAttendees:\n\nAgenda\n\nDiscussion\n\nDecisions\n\nAction items\n[ ] ", "meeting") }, leadingIcon = { Icon(Icons.Rounded.Groups, null) })
                            DropdownMenuItem(text = { Text("Study notes template") }, onClick = { createNote("NOTE", "Study notes", "Topic:\n\nKey ideas\n\nQuestions\n\nSummary", "study") }, leadingIcon = { Icon(Icons.Rounded.School, null) })
                            DropdownMenuItem(text = { Text("Daily journal template") }, onClick = { createNote("NOTE", "Daily journal", "Today I am feeling...\n\nWhat happened today?\n\nOne thing I am grateful for:\n\nTomorrow I want to...", "journal") }, leadingIcon = { Icon(Icons.Rounded.AutoStories, null) })
                        }
                    }
                }
                Text("YOUR THOUGHTS", color = NotesMuted, fontSize = 10.sp, letterSpacing = 2.5.sp)
                Text("Capture it. Find it. Build on it.", color = NotesText, fontSize = 25.sp, fontWeight = FontWeight.Light, modifier = Modifier.padding(top = 5.dp, bottom = 14.dp))
                OutlinedTextField(
                    value = search,
                    onValueChange = { search = it },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    placeholder = { Text("Search notes, ideas and tags", color = NotesMuted) },
                    leadingIcon = { Icon(Icons.Rounded.Search, null, tint = NotesMuted) },
                    trailingIcon = {
                        if (search.isNotEmpty()) IconButton(onClick = { search = "" }) {
                            Icon(Icons.Rounded.Close, "Clear search", tint = NotesMuted)
                        }
                    },
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedTextColor = NotesText,
                        unfocusedTextColor = NotesText,
                        focusedBorderColor = Color(0x77FFFFFF),
                        unfocusedBorderColor = Color(0x35FFFFFF),
                        cursorColor = NotesText
                    )
                )
                Row(
                    Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(vertical = 12.dp),
                    horizontalArrangement = Arrangement.spacedBy(7.dp)
                ) {
                    listOf("ALL", "PINNED", "ARCHIVED", "TRASH").forEach { tab ->
                        FilterChip(
                            selected = filter == tab,
                            onClick = { filter = tab },
                            label = { Text(tab) }
                        )
                    }
                }
                Row(
                    Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(bottom = 12.dp),
                    horizontalArrangement = Arrangement.spacedBy(7.dp)
                ) {
                    FilterChip(selected = selectedFolder == "All folders", onClick = { selectedFolder = "All folders" }, label = { Text("All folders") })
                    folderNames.forEach { folderName ->
                        FilterChip(selected = selectedFolder == folderName, onClick = { selectedFolder = folderName }, label = { Text(folderName) })
                    }
                }
                if (notes.isEmpty()) {
                    Column(
                        Modifier.weight(1f).fillMaxWidth(),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center
                    ) {
                        Icon(Icons.Rounded.StickyNote2, null, tint = NotesMuted, modifier = Modifier.size(54.dp))
                        Text(
                            if (search.isNotBlank()) "No matching notes" else if (filter == "TRASH") "Trash is empty" else "Your next idea starts here",
                            color = NotesText, fontSize = 18.sp, modifier = Modifier.padding(top = 14.dp)
                        )
                        Text(
                            if (search.isNotBlank()) "Try another search." else "Create a note or checklist. Your notes stay on this device.",
                            color = NotesMuted, fontSize = 12.sp, modifier = Modifier.padding(top = 7.dp)
                        )
                        if (filter != "TRASH") {
                            Button(onClick = { createNote("NOTE") }, modifier = Modifier.padding(top = 18.dp)) {
                                Icon(Icons.Rounded.Add, null)
                                Spacer(Modifier.width(7.dp))
                                Text("Create note")
                            }
                        }
                    }
                } else {
                    LazyColumn(
                        modifier = Modifier.weight(1f),
                        contentPadding = PaddingValues(top = 2.dp, bottom = 96.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        items(notes, key = { it.id }) { note ->
                            NoteCard(
                                note = note,
                                onOpen = { openNote(note) },
                                onPin = {
                                    scope.launch {
                                        withContext(Dispatchers.IO) { store.save(note.copy(pinned = !note.pinned, updatedAt = System.currentTimeMillis())) }
                                        refresh++
                                    }
                                },
                                onArchive = {
                                    scope.launch {
                                        withContext(Dispatchers.IO) { store.save(note.copy(archived = !note.archived, updatedAt = System.currentTimeMillis())) }
                                        refresh++
                                    }
                                },
                                onDelete = {
                                    scope.launch {
                                        withContext(Dispatchers.IO) {
                                            if (filter == "TRASH") store.permanentlyDelete(note.id)
                                            else store.save(note.copy(deleted = true, updatedAt = System.currentTimeMillis()))
                                        }
                                        refresh++
                                    }
                                },
                                onRestore = {
                                    scope.launch {
                                        withContext(Dispatchers.IO) { store.save(note.copy(deleted = false, archived = false, updatedAt = System.currentTimeMillis())) }
                                        refresh++
                                    }
                                },
                                inTrash = filter == "TRASH"
                            )
                        }
                    }
                }
            }
            if (filter != "TRASH") {
                FloatingActionButton(
                    onClick = { createNote("NOTE") },
                    modifier = Modifier.align(Alignment.BottomEnd).navigationBarsPadding().padding(20.dp),
                    containerColor = NotesText,
                    contentColor = NotesBg
                ) { Icon(Icons.Rounded.Add, "New note") }
            }
        } else {
            NoteEditor(
                note = current,
                revisions = noteRevisions,
                onChange = ::updateDraft,
                onBack = ::closeNote,
                onHistory = {
                    noteRevisions = emptyList()
                    scope.launch { noteRevisions = withContext(Dispatchers.IO) { store.listRevisions(current.id) } }
                },
                onSaveVersion = {
                    scope.launch {
                        withContext(Dispatchers.IO) { store.saveRevision(current) }
                        noteRevisions = withContext(Dispatchers.IO) { store.listRevisions(current.id) }
                        Toast.makeText(context, "Version saved", Toast.LENGTH_SHORT).show()
                    }
                },
                onRestore = { revision ->
                    scope.launch {
                        withContext(Dispatchers.IO) { store.saveRevision(current) }
                        draft = current.copy(title = revision.title, body = revision.body, tags = revision.tags, folder = revision.folder, tint = revision.tint, kind = revision.kind, updatedAt = System.currentTimeMillis())
                        noteRevisions = withContext(Dispatchers.IO) { store.listRevisions(current.id) }
                        Toast.makeText(context, "Previous version restored", Toast.LENGTH_SHORT).show()
                    }
                },
                onProtect = {
                    val privateText = listOf(current.title, current.tags.takeIf { it.isNotBlank() }?.let { "Tags: $it" }, current.body)
                        .filterNotNull().filter { it.isNotBlank() }.joinToString("\n\n")
                    VaultIntents.openText(context, current.title.ifBlank { "Private note" }, privateText)
                },
                onShare = {
                    val text = listOf(current.title, current.body).filter { it.isNotBlank() }.joinToString("\n\n")
                    if (!LuoShare.shareText(context, text, current.title.ifBlank { "Luo note" }, "Share note")) {
                        Toast.makeText(context, "Couldn't share this note.", Toast.LENGTH_LONG).show()
                    }
                },
                onExportPdf = {
                    pendingExportNote = current
                    pdfExporter.launch(exportFileName(current, "pdf"))
                },
                onExportWord = {
                    pendingExportNote = current
                    wordExporter.launch(exportFileName(current, "docx"))
                },
                onArchive = {
                    val changed = current.copy(archived = !current.archived, updatedAt = System.currentTimeMillis())
                    scope.launch {
                        withContext(Dispatchers.IO) { store.save(changed) }
                        draft = null
                        refresh++
                    }
                },
                onDelete = {
                    val changed = current.copy(deleted = true, updatedAt = System.currentTimeMillis())
                    scope.launch {
                        withContext(Dispatchers.IO) { store.save(changed) }
                        draft = null
                        refresh++
                    }
                }
            )
        }
    }

    if (documentUri != null) {
        AlertDialog(
            onDismissRequest = { closeDocumentPreview() },
            title = { Text(documentName, maxLines = 1) },
            text = {
                Column(Modifier.fillMaxWidth()) {
                    when {
                        documentPageLoading -> LinearProgressIndicator(Modifier.fillMaxWidth())
                        documentError != null -> Text(documentError.orEmpty(), color = NotesMuted)
                        documentKind == "PDF" && documentPdfPage != null -> {
                            androidx.compose.foundation.Image(
                                bitmap = documentPdfPage!!.bitmap.asImageBitmap(),
                                contentDescription = "PDF page ${documentPdfPage!!.pageIndex + 1}",
                                modifier = Modifier.fillMaxWidth().heightIn(max = 430.dp),
                                contentScale = ContentScale.Fit
                            )
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                                TextButton(enabled = documentPdfPage!!.pageIndex > 0 && !documentPageLoading, onClick = {
                                    loadDocumentPdfPage(documentPdfPage!!.pageIndex - 1)
                                }) { Text("Previous") }
                                Text("${documentPdfPage!!.pageIndex + 1} / ${documentPdfPage!!.pageCount}", color = NotesMuted)
                                TextButton(enabled = documentPdfPage!!.pageIndex + 1 < documentPdfPage!!.pageCount && !documentPageLoading, onClick = {
                                    loadDocumentPdfPage(documentPdfPage!!.pageIndex + 1)
                                }) { Text("Next") }
                            }
                        }
                        documentKind == "DOCX" -> Text(documentText.ifBlank { "No readable text was found in this Word document." }, color = NotesText, modifier = Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState()))
                    }
                }
            },
            confirmButton = {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (documentKind == "DOCX" && documentText.isNotBlank() && documentError == null) {
                        TextButton(onClick = {
                            createNote("NOTE", documentName.substringBeforeLast('.').ifBlank { "Imported document" }, documentText, "imported")
                            closeDocumentPreview()
                        }) { Text("Import as note") }
                    }
                    TextButton(onClick = {
                        closeDocumentPreview()
                    }) { Text("Close") }
                }
            }
        )
    }
}

@Composable
private fun NoteCard(
    note: LuoNote,
    onOpen: () -> Unit,
    onPin: () -> Unit,
    onArchive: () -> Unit,
    onDelete: () -> Unit,
    onRestore: () -> Unit,
    inTrash: Boolean
) {
    var confirmPermanentDelete by remember { mutableStateOf(false) }
    var actionsOpen by remember { mutableStateOf(false) }
    LuoGlassPressable(
        onClick = onOpen,
        modifier = Modifier.fillMaxWidth().luoMotionGestures(
            swipeDirections = setOf(LuoMotionSwipe.LEFT, LuoMotionSwipe.RIGHT),
            onSwipe = { direction -> actionsOpen = direction == LuoMotionSwipe.LEFT },
            onLongPress = { actionsOpen = true }
        ),
        shape = RoundedCornerShape(20.dp)
    ) {
        Surface(
            modifier = Modifier.fillMaxWidth(),
            color = Color(note.tint),
            shape = RoundedCornerShape(20.dp),
            border = androidx.compose.foundation.BorderStroke(1.dp, Color(0x35FFFFFF))
        ) {
        Column(Modifier.padding(15.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    note.title.ifBlank { "Untitled note" },
                    color = NotesText, fontSize = 16.sp, fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.weight(1f), maxLines = 1
                )
                if (note.pinned && !inTrash) Icon(Icons.Rounded.PushPin, null, tint = Color(0xFFFFD66B), modifier = Modifier.size(16.dp))
                if (note.kind == "CHECKLIST") Icon(Icons.Rounded.Checklist, null, tint = NotesMuted, modifier = Modifier.padding(start = 5.dp).size(17.dp))
                Box {
                    IconButton(onClick = { actionsOpen = true }, modifier = Modifier.size(32.dp)) {
                        Icon(Icons.Rounded.MoreVert, "Note actions", tint = NotesMuted)
                    }
                    DropdownMenu(expanded = actionsOpen, onDismissRequest = { actionsOpen = false }) {
                        if (inTrash) {
                            DropdownMenuItem(text = { Text("Restore") }, onClick = { actionsOpen = false; onRestore() })
                            DropdownMenuItem(text = { Text("Delete permanently") }, onClick = { actionsOpen = false; confirmPermanentDelete = true })
                        } else {
                            DropdownMenuItem(text = { Text(if (note.pinned) "Unpin" else "Pin") }, onClick = { actionsOpen = false; onPin() })
                            DropdownMenuItem(text = { Text(if (note.archived) "Unarchive" else "Archive") }, onClick = { actionsOpen = false; onArchive() })
                            DropdownMenuItem(text = { Text("Move to trash") }, onClick = { actionsOpen = false; onDelete() })
                        }
                    }
                }
            }
            if (note.body.isNotBlank()) {
                Text(note.body, color = NotesText.copy(alpha = 0.82f), fontSize = 13.sp, maxLines = 3, modifier = Modifier.padding(top = 6.dp))
            } else {
                Text("No additional text", color = NotesMuted, fontSize = 12.sp, modifier = Modifier.padding(top = 6.dp))
            }
            if (note.tags.isNotBlank()) {
                Text(note.tags.split(",").joinToString("  ·  ") { it.trim() }, color = NotesMuted, fontSize = 10.sp, maxLines = 1, modifier = Modifier.padding(top = 9.dp))
            }
            Text(note.folder, color = NotesMuted, fontSize = 10.sp, maxLines = 1, modifier = Modifier.padding(top = 5.dp))
            Text(
                SimpleDateFormat("MMM d · h:mm a", Locale.getDefault()).format(Date(note.updatedAt)),
                color = NotesMuted, fontSize = 10.sp, modifier = Modifier.padding(top = 9.dp)
            )
        }
        }
    }
    if (confirmPermanentDelete) {
        AlertDialog(
            onDismissRequest = { confirmPermanentDelete = false },
            containerColor = Color(0xFF1A1F27),
            title = { Text("Delete this note permanently?", color = NotesText) },
            text = { Text("This action cannot be undone. The note and its checklist content will be erased from this device.", color = NotesMuted) },
            confirmButton = {
                TextButton(onClick = { confirmPermanentDelete = false; onDelete() }) {
                    Text("Delete permanently", color = Color(0xFFFFA2A2))
                }
            },
            dismissButton = {
                TextButton(onClick = { confirmPermanentDelete = false }) { Text("Cancel", color = NotesMuted) }
            }
        )
    }
}

@Composable
private fun NoteEditor(
    note: LuoNote,
    revisions: List<NoteRevision>,
    onChange: ((LuoNote) -> LuoNote) -> Unit,
    onBack: () -> Unit,
    onHistory: () -> Unit,
    onSaveVersion: () -> Unit,
    onRestore: (NoteRevision) -> Unit,
    onProtect: () -> Unit,
    onShare: () -> Unit,
    onExportPdf: () -> Unit,
    onExportWord: () -> Unit,
    onArchive: () -> Unit,
    onDelete: () -> Unit
) {
    var historyOpen by remember { mutableStateOf(false) }
    val editHistory = remember(note.id) { NoteUndoHistory<LuoNote>() }
    var canUndo by remember(note.id) { mutableStateOf(false) }
    var canRedo by remember(note.id) { mutableStateOf(false) }
    fun changeNote(change: (LuoNote) -> LuoNote) {
        val next = change(note)
        if (next != note) {
            editHistory.record(note, System.currentTimeMillis())
            canUndo = editHistory.canUndo
            canRedo = editHistory.canRedo
            onChange { next }
        }
    }
    fun undoNote() {
        val previous = editHistory.undo(note) ?: return
        canUndo = editHistory.canUndo
        canRedo = editHistory.canRedo
        onChange { previous }
    }
    fun redoNote() {
        val next = editHistory.redo(note) ?: return
        canUndo = editHistory.canUndo
        canRedo = editHistory.canRedo
        onChange { next }
    }
    Column(
        Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().imePadding()
            .background(NotesBg).padding(horizontal = 18.dp)
    ) {
        Row(
            Modifier.fillMaxWidth().padding(top = 8.dp, bottom = 12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(onClick = onBack) { Icon(Icons.Rounded.ArrowBack, "Back", tint = NotesText) }
            Column(Modifier.weight(1f)) {
                Text("LUO NOTES", color = NotesText, fontSize = 12.sp, fontWeight = FontWeight.Bold, letterSpacing = 2.sp)
                Text("Auto-saved on this device", color = NotesMuted, fontSize = 10.sp)
            }
            IconButton(onClick = onProtect) { Icon(Icons.Rounded.Lock, "Encrypt a copy in Luo Vault", tint = NotesText) }
            IconButton(onClick = onShare) { Icon(Icons.Rounded.Share, "Share note", tint = NotesText) }
            IconButton(onClick = { changeNote { it.copy(pinned = !it.pinned) } }) {
                Icon(Icons.Rounded.PushPin, "Pin note", tint = if (note.pinned) Color(0xFFFFD66B) else NotesMuted)
            }
            Box {
                var menuOpen by remember { mutableStateOf(false) }
                IconButton(onClick = { menuOpen = true }) { Icon(Icons.Rounded.MoreVert, "More actions", tint = NotesText) }
                DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                    DropdownMenuItem(text = { Text("Undo") }, onClick = { menuOpen = false; undoNote() }, enabled = canUndo, leadingIcon = { Icon(Icons.Rounded.Undo, null) })
                    DropdownMenuItem(text = { Text("Redo") }, onClick = { menuOpen = false; redoNote() }, enabled = canRedo, leadingIcon = { Icon(Icons.Rounded.Redo, null) })
                    DropdownMenuItem(text = { Text("Save version now") }, onClick = { menuOpen = false; onSaveVersion() }, leadingIcon = { Icon(Icons.Rounded.BookmarkAdd, null) })
                    DropdownMenuItem(text = { Text("Version history") }, onClick = { menuOpen = false; onHistory(); historyOpen = true }, leadingIcon = { Icon(Icons.Rounded.History, null) })
                    DropdownMenuItem(text = { Text("Export as PDF") }, onClick = { menuOpen = false; onExportPdf() }, leadingIcon = { Icon(Icons.Rounded.PictureAsPdf, null) })
                    DropdownMenuItem(text = { Text("Export as Word (.docx)") }, onClick = { menuOpen = false; onExportWord() }, leadingIcon = { Icon(Icons.Rounded.Description, null) })
                    DropdownMenuItem(text = { Text(if (note.archived) "Unarchive" else "Archive") }, onClick = { menuOpen = false; onArchive() })
                    DropdownMenuItem(text = { Text("Move to trash") }, onClick = { menuOpen = false; onDelete() })
                }
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(bottom = 12.dp)) {
            FilterChip(selected = note.kind == "NOTE", onClick = { changeNote { it.copy(kind = "NOTE") } }, label = { Text("Note") })
            FilterChip(selected = note.kind == "CHECKLIST", onClick = { changeNote { it.copy(kind = "CHECKLIST") } }, label = { Text("Checklist") })
            Spacer(Modifier.weight(1f))
            Text(if (note.kind == "CHECKLIST") "TASK LIST" else "QUICK NOTE", color = NotesMuted, fontSize = 9.sp, modifier = Modifier.align(Alignment.CenterVertically))
        }
        OutlinedTextField(
            value = note.title,
            onValueChange = { value -> changeNote { it.copy(title = value) } },
            modifier = Modifier.fillMaxWidth(),
            placeholder = { Text("Title", color = NotesMuted) },
            textStyle = androidx.compose.ui.text.TextStyle(color = NotesText, fontSize = 24.sp, fontWeight = FontWeight.SemiBold),
            singleLine = false,
            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
            colors = OutlinedTextFieldDefaults.colors(
                focusedTextColor = NotesText, unfocusedTextColor = NotesText,
                focusedBorderColor = Color.Transparent, unfocusedBorderColor = Color.Transparent,
                cursorColor = NotesText
            )
        )
        if (note.kind == "CHECKLIST") {
            val checklistLines = note.body.lines()
            val taskLines = checklistLines.filter { it.isNotBlank() }
            val completedTasks = taskLines.count { it.trimStart().startsWith("[x]", ignoreCase = true) }
            Column(
                Modifier.fillMaxWidth().weight(1f).padding(top = 8.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(7.dp)
            ) {
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        if (taskLines.isEmpty()) "NO TASKS YET" else "$completedTasks OF ${taskLines.size} COMPLETED",
                        color = NotesMuted,
                        fontSize = 10.sp,
                        letterSpacing = 1.3.sp,
                        modifier = Modifier.weight(1f)
                    )
                    if (taskLines.isNotEmpty()) {
                        Text(
                            "${(completedTasks * 100 / taskLines.size)}%",
                            color = NotesText,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                }
                if (checklistLines.none { it.isNotBlank() }) {
                    Text(
                        "Your checklist is ready. Add your first task below.",
                        color = NotesMuted,
                        fontSize = 13.sp,
                        modifier = Modifier.fillMaxWidth().padding(vertical = 22.dp, horizontal = 8.dp)
                    )
                }
                checklistLines.forEachIndexed { index, line ->
                    if (line.isNotBlank()) {
                    val trimmed = line.trimStart()
                    val hasMarker = trimmed.startsWith("[ ]") || trimmed.startsWith("[x]", ignoreCase = true)
                    val checked = trimmed.startsWith("[x]", ignoreCase = true)
                    val label = if (hasMarker) trimmed.drop(3).trimStart() else trimmed
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(
                            checked = checked,
                            onCheckedChange = { checkedNow ->
                                val lines = note.body.lines().toMutableList()
                                val prefix = if (checkedNow) "[x] " else "[ ] "
                                lines[index] = prefix + label
                                changeNote { it.copy(body = lines.joinToString("\n")) }
                            },
                            colors = CheckboxDefaults.colors(
                                checkedColor = NotesText,
                                uncheckedColor = NotesMuted,
                                checkmarkColor = NotesBg
                            )
                        )
                        OutlinedTextField(
                            value = label,
                            onValueChange = { value ->
                                val lines = note.body.lines().toMutableList()
                                lines[index] = (if (checked) "[x] " else "[ ] ") + value
                                changeNote { it.copy(body = lines.joinToString("\n")) }
                            },
                            modifier = Modifier.weight(1f),
                            singleLine = true,
                            placeholder = { Text("Task ${index + 1}", color = NotesMuted) },
                            textStyle = androidx.compose.ui.text.TextStyle(
                                color = if (checked) NotesMuted else NotesText,
                                fontSize = 14.sp,
                                textDecoration = if (checked) androidx.compose.ui.text.style.TextDecoration.LineThrough else null
                            ),
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedTextColor = NotesText, unfocusedTextColor = NotesText,
                                focusedBorderColor = Color(0x35FFFFFF), unfocusedBorderColor = Color.Transparent,
                                cursorColor = NotesText
                            )
                        )
                    }
                    }
                }
            }
        } else {
            OutlinedTextField(
                value = note.body,
                onValueChange = { value -> changeNote { it.copy(body = value) } },
                modifier = Modifier.fillMaxWidth().weight(1f).padding(top = 4.dp),
                placeholder = { Text("Start writing…", color = NotesMuted) },
                textStyle = androidx.compose.ui.text.TextStyle(color = NotesText, fontSize = 16.sp, lineHeight = 25.sp),
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedTextColor = NotesText, unfocusedTextColor = NotesText,
                    focusedBorderColor = Color.Transparent, unfocusedBorderColor = Color.Transparent,
                    cursorColor = NotesText
                )
            )
        }
        if (note.kind == "CHECKLIST") {
            TextButton(
                onClick = { changeNote { it.copy(body = it.body + if (it.body.isBlank()) "[ ] " else "\n[ ] ") } },
                modifier = Modifier.align(Alignment.Start)
            ) {
                Icon(Icons.Rounded.Add, null)
                Spacer(Modifier.width(5.dp))
                Text("Add checklist item")
            }
        }
        OutlinedTextField(
            value = note.folder,
            onValueChange = { value -> changeNote { it.copy(folder = value.trimStart()) } },
            modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
            singleLine = true,
            placeholder = { Text("Folder · e.g. Work, Ideas, Personal", color = NotesMuted) },
            leadingIcon = { Icon(Icons.Rounded.Folder, null, tint = NotesMuted) },
            colors = OutlinedTextFieldDefaults.colors(
                focusedTextColor = NotesText, unfocusedTextColor = NotesText,
                focusedBorderColor = Color(0x33FFFFFF), unfocusedBorderColor = Color(0x35FFFFFF),
                cursorColor = NotesText
            )
        )
        OutlinedTextField(
            value = note.tags,
            onValueChange = { value -> changeNote { it.copy(tags = value) } },
            modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
            singleLine = true,
            placeholder = { Text("Tags · comma separated", color = NotesMuted) },
            leadingIcon = { Icon(Icons.Rounded.Label, null, tint = NotesMuted) },
            colors = OutlinedTextFieldDefaults.colors(
                focusedTextColor = NotesText, unfocusedTextColor = NotesText,
                focusedBorderColor = Color(0x33FFFFFF), unfocusedBorderColor = Color(0x35FFFFFF),
                cursorColor = NotesText
            )
        )
        Row(
            Modifier.fillMaxWidth().padding(vertical = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text("COLOR", color = NotesMuted, fontSize = 9.sp, letterSpacing = 1.5.sp)
            NoteTints.forEach { tint ->
                Surface(
                    modifier = Modifier.size(27.dp).clip(RoundedCornerShape(50)).clickable { changeNote { it.copy(tint = tint) } },
                    color = Color(tint),
                    shape = RoundedCornerShape(50),
                    border = androidx.compose.foundation.BorderStroke(
                        if (note.tint == tint) 2.dp else 1.dp,
                        if (note.tint == tint) NotesText else Color(0x55FFFFFF)
                    )
                ) {}
            }
        }
    }
    if (historyOpen) {
        AlertDialog(
            onDismissRequest = { historyOpen = false },
            title = { Text("Version history") },
            text = {
                if (revisions.isEmpty()) {
                    Text("No older versions yet. Use ‘Save version now’ to keep a named point in time; automatic snapshots are created as you make meaningful edits.", color = NotesMuted)
                } else {
                    LazyColumn(Modifier.heightIn(max = 380.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        items(revisions, key = { it.id }) { revision ->
                            Column(Modifier.fillMaxWidth().background(Color(0xFF171B22), RoundedCornerShape(13.dp)).padding(12.dp)) {
                                Text(SimpleDateFormat("d MMM yyyy · HH:mm", Locale.getDefault()).format(Date(revision.createdAt)), color = NotesMuted, fontSize = 10.sp)
                                Text(revision.title.ifBlank { "Untitled version" }, color = NotesText, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(top = 4.dp))
                                Text(revision.body.take(180).ifBlank { "No body text" }, color = NotesMuted, fontSize = 11.sp, maxLines = 3, modifier = Modifier.padding(top = 4.dp))
                                TextButton(onClick = { editHistory.clear()
                                canUndo = false
                                canRedo = false
                                onRestore(revision); historyOpen = false }, modifier = Modifier.align(Alignment.End)) { Text("Restore this version") }
                            }
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { historyOpen = false }) { Text("Close") } }
        )
    }
}
