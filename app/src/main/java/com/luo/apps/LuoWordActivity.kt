package com.luo.apps

import android.content.ClipData
import android.content.Intent
import android.database.Cursor
import android.net.Uri
import android.os.Bundle
import android.provider.OpenableColumns
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.util.Base64
import java.io.ByteArrayOutputStream
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.documentfile.provider.DocumentFile
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ChevronLeft
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.Clear
import androidx.compose.material.icons.rounded.Create
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.DocumentScanner
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.Highlight
import androidx.compose.material.icons.rounded.Preview
import androidx.compose.material.icons.rounded.RateReview
import androidx.compose.material.icons.rounded.Redo
import androidx.compose.material.icons.rounded.Save
import androidx.compose.material.icons.rounded.Undo
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.lifecycleScope
import androidx.webkit.WebViewAssetLoader
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener
import java.io.ByteArrayInputStream
import java.io.File
import java.security.MessageDigest
import java.text.DateFormat
import java.util.Date
import kotlin.coroutines.resume

class LuoWordActivity : ComponentActivity() {
    companion object {
        const val EXTRA_FILE_PATH = "com.luo.apps.luoword.FILE_PATH"
        const val EXTRA_FILE_NAME = "com.luo.apps.luoword.FILE_NAME"
        const val EXTRA_HISTORY_KEY = "com.luo.apps.luoword.HISTORY_KEY"
        const val EXTRA_READ_ONLY = "com.luo.apps.luoword.READ_ONLY"
    }

    private var activeSession by mutableStateOf<LuoWordSession?>(null)
    private var activeWebView: WebView? = null
    private var busy by mutableStateOf(false)
    private var errorMessage by mutableStateOf<String?>(null)
    private var pageIndex by mutableStateOf(0)
    private var showReview by mutableStateOf(false)
    private var showHistory by mutableStateOf(false)
    private var showRedactionWarning by mutableStateOf(false)
    private var showSignaturePad by mutableStateOf(false)
    private var showLayoutDialog by mutableStateOf(false)
    private var layoutSettings by mutableStateOf<LuoWordLayoutSettings?>(null)
    private var inputDialogAction by mutableStateOf<String?>(null)
    private var inputDraft by mutableStateOf("")
    private var pendingSaveAction: (() -> Unit)? = null
    private var pendingMergeUris: List<Uri> = emptyList()
    private var reviewChanges by mutableStateOf<List<LuoWordChange>>(emptyList())
    private var historyEntries by mutableStateOf<List<LuoWordHistoryEntry>>(emptyList())
    private var spreadsheetOperations by mutableStateOf<List<JSONObject>>(emptyList())
    private var spreadsheetRedoOperations by mutableStateOf<List<JSONObject>>(emptyList())

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val authenticatedLaunch = AppLockLaunchTokenStore.consume(
            intent.getStringExtra(AppLockActivity.EXTRA_AUTHENTICATION_TOKEN)
        )
        if (AppLockPrefs.isEnabled(this) && !authenticatedLaunch) {
            val gate = Intent(this, AppLockActivity::class.java)
                .putExtra(AppLockActivity.EXTRA_TARGET, LuoWordActivity::class.java.simpleName)
                .addFlags(intent.flags and Intent.FLAG_GRANT_READ_URI_PERMISSION)
            gate.action = intent.action
            val incomingUri = intent.data
            if (incomingUri != null) {
                val incomingType = intent.type ?: contentResolver.getType(incomingUri)
                if (incomingType != null) gate.setDataAndType(incomingUri, incomingType) else gate.data = incomingUri
                gate.clipData = intent.clipData ?: ClipData.newRawUri("Luo Word", incomingUri)
                gate.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            } else {
                gate.clipData = intent.clipData
            }
            intent.getStringExtra(EXTRA_FILE_PATH)?.let { gate.putExtra(EXTRA_FILE_PATH, it) }
            intent.getStringExtra(EXTRA_FILE_NAME)?.let { gate.putExtra(EXTRA_FILE_NAME, it) }
            intent.getStringExtra(EXTRA_HISTORY_KEY)?.let { gate.putExtra(EXTRA_HISTORY_KEY, it) }
            if (intent.hasExtra(EXTRA_READ_ONLY)) gate.putExtra(EXTRA_READ_ONLY, intent.getBooleanExtra(EXTRA_READ_ONLY, false))
            startActivity(gate)
            finish()
            return
        }
        setContent {
            val openLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
                if (uri != null) openUri(uri)
            }
            val saveLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("*/*")) { uri ->
                if (uri != null) saveToUri(uri)
            }
            val mergeSaveLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/pdf")) { uri ->
                if (uri != null) saveMergedPdfs(uri)
            }
            val mergeLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
                if (uris.size >= 2) {
                    pendingMergeUris = uris
                    mergeSaveLauncher.launch("Luo-merged.pdf")
                } else if (uris.isNotEmpty()) {
                    errorMessage = "Select at least two PDFs to merge."
                }
            }
            val imageLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
                if (uri != null) insertImage(uri)
            }

            MaterialTheme(colorScheme = darkColorScheme(
                background = LuoPalette.background, surface = LuoPalette.surface,
                primary = LuoPalette.silverHighlight, onBackground = LuoPalette.text, onSurface = LuoPalette.text
            )) { LuoGlassBackdrop {
            LuoWordScreen(
                session = activeSession,
                pageIndex = pageIndex,
                busy = busy,
                errorMessage = errorMessage,
                showReview = showReview,
                reviewChanges = reviewChanges,
                showHistory = showHistory,
                showRedactionWarning = showRedactionWarning,
                showSignaturePad = showSignaturePad,
                showLayoutDialog = showLayoutDialog,
                layoutSettings = layoutSettings,
                inputDialogAction = inputDialogAction,
                inputDraft = inputDraft,
                historyEntries = historyEntries,
                onOpen = { openLauncher.launch(arrayOf("*/*")) },
                onScan = { startActivity(Intent(this@LuoWordActivity, DocumentScanActivity::class.java)) },
                onOcr = { startActivity(Intent(this@LuoWordActivity, LuoScannerActivity::class.java)) },
                onSave = {
                    requestSave {
                        activeSession?.takeIf { it.canSave }?.let { session ->
                            val original = session.originalUri
                            if (original != null) saveToUri(original) else saveLauncher.launch(session.fileName)
                        }
                    }
                },
                onSaveCopy = {
                    requestSave { activeSession?.takeIf { it.canSave }?.let { saveLauncher.launch(it.fileName) } }
                },
                onMerge = { mergeLauncher.launch(arrayOf("application/pdf")) },
                onRedact = { runPageScript("window.luoRedaction && window.luoRedaction.toggle()") },
                onClearRedactions = { runPageScript("window.luoRedaction && window.luoRedaction.clear()") },
                onSignature = { showSignaturePad = true },
                onSaveSignature = { strokes ->
                    applySignature(strokes)
                    showSignaturePad = false
                },
                onDismissSignature = { showSignaturePad = false },
                onInputDialogValueChange = { inputDraft = it },
                onOpenComment = { inputDraft = ""; inputDialogAction = "comment" },
                onOpenReplace = {
                    inputDraft = ""
                    inputDialogAction = if (activeSession?.isPdf == true) "pdf-replace" else "replace"
                },
                onConfirmInputDialog = {
                    val value = inputDraft
                    val shouldClose = when (inputDialogAction) {
                        "comment" -> {
                            val encoded = JSONObject.quote(value)
                            runPageScript("window.luoWordActions && window.luoWordActions.insertComment($encoded, 'Luo')")
                            true
                        }
                        "replace" -> {
                            val encoded = JSONObject.quote(value)
                            runPageScript("window.luoWordActions && window.luoWordActions.replace($encoded)")
                            true
                        }
                        "pdf-replace" -> {
                            val encoded = JSONObject.quote(value)
                            runPageScript("window.luoRedaction && window.luoRedaction.replaceSelection($encoded)")
                            true
                        }
                        "pdf-transform-image" -> {
                            val values = value.split(',').map { it.trim().toFloatOrNull() }
                            if (values.size != 4 || values.any { it == null }) {
                                errorMessage = "Enter dx,dy,scaleX,scaleY (for example 12,8,1.2,1.2)."
                                false
                            } else {
                                val v = values.map { it!! }
                                runPageScript("window.luoRedaction && window.luoRedaction.transformSelectedImage(" +
                                    v[0] + "," + v[1] + "," + v[2] + "," + v[3] + ")")
                                true
                            }
                        }
                        "sheet-sort", "sheet-filter", "sheet-clear-filter" -> {
                            queueSpreadsheetOperation(inputDialogAction.orEmpty(), value)
                        }
                        "font-size", "font-family", "text-color",
                        "pdf-font-size", "pdf-font-family", "pdf-text-color" ->
                            applyCustomFormat(inputDialogAction.orEmpty(), value)
                        else -> true
                    }
                    if (shouldClose) {
                        inputDialogAction = null
                        inputDraft = ""
                    }
                },
                onDismissInputDialog = { inputDialogAction = null; inputDraft = "" },
                onEditorAction = { action -> performEditorAction(action) },
                onOpenLayout = { showLayoutDialog = true },
                onApplyLayout = {
                    layoutSettings = it
                    showLayoutDialog = false
                    Toast.makeText(this@LuoWordActivity, "Layout settings applied. Use Preview to inspect the export.", Toast.LENGTH_SHORT).show()
                },
                onDismissLayout = { showLayoutDialog = false },
                onInsertImage = { imageLauncher.launch(arrayOf("image/png", "image/jpeg", "image/gif")) },
                onConfirmRedaction = { confirmRedactionSave() },
                onCancelRedaction = { cancelRedactionSave() },
                onPreview = { previewExport() },
                onReview = { openReview() },
                onHistory = { openHistory() },
                onRestore = { restoreVersion(it) },
                onDismissReview = { showReview = false },
                onDismissHistory = { showHistory = false },
                onDismissError = { errorMessage = null },
                onPageChange = { pageIndex = it.coerceIn(0, (activeSession?.pages?.size ?: 1) - 1) },
                onUndo = {
                    if (spreadsheetOperations.isNotEmpty()) {
                        spreadsheetRedoOperations = spreadsheetRedoOperations + spreadsheetOperations.last()
                        spreadsheetOperations = spreadsheetOperations.dropLast(1)
                    } else runPageScript("(function(){if(window.luoCodeEditor){window.luoCodeEditor.undo();}else if(window.odr&&odr.editing){odr.editing.undo();}else if(window.odr&&odr.annotation){odr.annotation.undo();}})()")
                },
                onRedo = {
                    if (spreadsheetRedoOperations.isNotEmpty()) {
                        spreadsheetOperations = spreadsheetOperations + spreadsheetRedoOperations.last()
                        spreadsheetRedoOperations = spreadsheetRedoOperations.dropLast(1)
                    } else runPageScript("(function(){if(window.luoCodeEditor){window.luoCodeEditor.redo();}else if(window.odr&&odr.editing){odr.editing.redo();}else if(window.odr&&odr.annotation){odr.annotation.redo();}})()")
                },
                onHighlight = { runPageScript("window.odr && odr.annotation && odr.annotation.press('highlight')") },
                onUnderline = { runPageScript("window.odr && odr.annotation && odr.annotation.press('underline')") },
                onInk = { runPageScript("window.odr && odr.annotation && odr.annotation.press('ink')") },
                onRotatePage = { runPageScript("(function(){var i=window.luoRedaction?window.luoRedaction.currentPageIndex():-1;if(i>=0)odr.annotation.rotatePage(i,90);})()") },
                onRemovePage = { runPageScript("(function(){var i=window.luoRedaction?window.luoRedaction.currentPageIndex():-1;if(i>=0)odr.annotation.removePage(i);})()") },
                onInsertPage = { runPageScript("(function(){var i=window.luoRedaction?window.luoRedaction.currentPageIndex():-1;if(i>=0)odr.annotation.insertPage(i+1);})()") },
                onMovePageBack = { runPageScript("(function(){var i=window.luoRedaction?window.luoRedaction.currentPageIndex():-1;if(i>0)odr.annotation.movePage(i,i-1);})()") },
                onMovePageForward = { runPageScript("(function(){var i=window.luoRedaction?window.luoRedaction.currentPageIndex():-1;var p=odr.annotation.getPages();if(i>=0&&i<p.length-1)odr.annotation.movePage(i,i+1);})()") },
                onWebViewReady = { activeWebView = it }
            )
            } }
        }

        val internalPath = intent.getStringExtra(EXTRA_FILE_PATH)
        if (!internalPath.isNullOrBlank()) {
            val file = File(internalPath)
            val name = intent.getStringExtra(EXTRA_FILE_NAME) ?: file.name
            val key = intent.getStringExtra(EXTRA_HISTORY_KEY) ?: historyKeyFor(file.absolutePath, name)
            openFile(file, name, key, intent.getBooleanExtra(EXTRA_READ_ONLY, false))
        } else {
            intent.data?.let { openUri(it) }
        }
    }

    private fun openUri(uri: Uri) {
        val name = queryDisplayName(uri) ?: uri.lastPathSegment?.substringAfterLast('/') ?: "Document"
        val key = historyKeyFor(uri.toString(), name)
        openDocumentTask { LuoDocumentEngine.openUri(this@LuoWordActivity, uri, name, key) }
    }

    private fun openFile(file: File, name: String, key: String, readOnly: Boolean, originalUri: Uri? = null) {
        openDocumentTask { LuoDocumentEngine.openFile(this@LuoWordActivity, file, name, key, readOnly, originalUri) }
    }

    private fun openDocumentTask(create: suspend () -> LuoWordSession) {
        lifecycleScope.launch {
            busy = true
            errorMessage = null
            try {
                val next = withContext(Dispatchers.IO) { create() }
                val previous = activeSession
                activeSession = next
                pageIndex = 0
                layoutSettings = null
                spreadsheetOperations = emptyList()
                spreadsheetRedoOperations = emptyList()
                showLayoutDialog = false
                historyEntries = LuoWordHistoryStore.entries(this@LuoWordActivity, next.historyKey)
                previous?.close()
            } catch (error: Throwable) {
                errorMessage = error.message ?: "The document could not be opened."
            } finally {
                busy = false
            }
        }
    }

    private fun insertImage(uri: Uri) {
        lifecycleScope.launch {
            busy = true
            errorMessage = null
            try {
                val image = withContext(Dispatchers.IO) {
                    val allowedTypes = if (activeSession?.isPdf == true) setOf("image/png", "image/jpeg")
                        else setOf("image/png", "image/jpeg", "image/gif")
                    val type = contentResolver.getType(uri)
                        ?.lowercase()
                        ?.takeIf { it in allowedTypes }
                        ?: throw IllegalArgumentException(
                            if (activeSession?.isPdf == true) "PDF image replacement supports PNG and JPEG."
                            else "Luo Word currently inserts PNG, JPEG and GIF images."
                        )
                    val bytes = contentResolver.openInputStream(uri)?.use { input ->
                        ByteArrayOutputStream().use { output ->
                            val buffer = ByteArray(8 * 1024)
                            var total = 0
                            while (true) {
                                val count = readStreamChunkSafely(input, buffer)
                                if (count < 0) break
                                total += count
                                require(total <= 10 * 1024 * 1024) { "Choose an image smaller than 10 MB." }
                                output.write(buffer, 0, count)
                            }
                            output.toByteArray()
                        }
                    } ?: throw IllegalArgumentException("Android could not read the selected image.")
                    require(bytes.isNotEmpty()) { "The selected image is empty." }
                    type to Base64.encodeToString(bytes, Base64.NO_WRAP)
                }
                val type = JSONObject.quote(image.first)
                val data = JSONObject.quote(image.second)
                if (activeSession?.isPdf == true) {
                    runPageScript("window.luoRedaction && window.luoRedaction.replaceSelectedImage($data,$type)")
                } else {
                    runPageScript("window.luoWordActions && window.luoWordActions.run('insertImage',{data:$data,type:$type,width:'8cm'})")
                }
            } catch (error: Throwable) {
                errorMessage = error.message ?: "The image could not be inserted."
            } finally {
                busy = false
            }
        }
    }

    private fun queueSpreadsheetOperation(action: String, raw: String): Boolean {
        try {
            val parts = raw.split(',')
            val operation = when (action) {
                "sheet-sort" -> {
                    require(parts.size == 3) { "Use range,column,asc|desc (example A1:D20,B,asc)." }
                    val direction = parts[2].trim().lowercase()
                    require(direction in setOf("asc", "desc")) { "Sort direction must be asc or desc." }
                    JSONObject().put("type", "sort").put("range", parts[0].trim())
                        .put("column", parts[1].trim()).put("ascending", direction == "asc").put("hasHeader", true)
                }
                "sheet-filter" -> {
                    require(parts.size == 3) { "Use range,column,value1;value2 (example A1:D20,B,Open)." }
                    val values = parts[2].split(';').map { it.trim() }
                    if (activeSession?.extension == "ods") {
                        require(values.size == 1) { "ODS filters currently support one exact value per column." }
                    }
                    require(values.all { it.length <= 255 }) { "Filter values must be 255 characters or fewer." }
                    JSONObject().put("type", "filter").put("range", parts[0].trim())
                        .put("column", parts[1].trim()).put("hasHeader", true).put("values", JSONArray(values))
                }
                "sheet-clear-filter" -> {
                    require(parts.size in 1..2) { "Use range or range,column." }
                    JSONObject().put("type", "clearFilter").put("range", parts[0].trim())
                        .put("column", parts.getOrNull(1)?.trim().orEmpty())
                }
                else -> return false
            }
            spreadsheetOperations = spreadsheetOperations + operation
            spreadsheetRedoOperations = emptyList()
            Toast.makeText(this, "Spreadsheet operation queued. Preview to inspect; Save to commit.", Toast.LENGTH_SHORT).show()
            return true
        } catch (error: IllegalArgumentException) {
            errorMessage = error.message ?: "The spreadsheet operation is invalid."
            return false
        }
    }

    private fun performEditorAction(action: String) {
        val script = when (action) {
            "bold" -> "window.luoWordActions && window.luoWordActions.toggle('bold')"
            "italic" -> "window.luoWordActions && window.luoWordActions.toggle('italic')"
            "underline" -> "window.luoWordActions && window.luoWordActions.toggle('underline')"
            "strike" -> "window.luoWordActions && window.luoWordActions.toggle('strikethrough')"
            "superscript" -> "window.luoWordActions && window.luoWordActions.toggle('superscript')"
            "subscript" -> "window.luoWordActions && window.luoWordActions.toggle('subscript')"
            "highlight-text" -> "window.luoWordActions && window.luoWordActions.format({highlight:'#fff176'})"
            "align-justify" -> "window.luoWordActions && window.luoWordActions.format({align:'justify'})"
            "cell-fill" -> "window.luoWordActions && window.luoWordActions.format({fill:'#eaf2ff'})"
            "font-12" -> "window.luoWordActions && window.luoWordActions.format({size:'12pt'})"
            "font-16" -> "window.luoWordActions && window.luoWordActions.format({size:'16pt'})"
            "font-20" -> "window.luoWordActions && window.luoWordActions.format({size:'20pt'})"
            "font-arial" -> "window.luoWordActions && window.luoWordActions.format({font:'Arial'})"
            "font-georgia" -> "window.luoWordActions && window.luoWordActions.format({font:'Georgia'})"
            "color-blue" -> "window.luoWordActions && window.luoWordActions.format({color:'#2878c8'})"
            "color-black" -> "window.luoWordActions && window.luoWordActions.format({color:'#111111'})"
            "align-left" -> "window.luoWordActions && window.luoWordActions.format({align:'left'})"
            "align-center" -> "window.luoWordActions && window.luoWordActions.format({align:'center'})"
            "align-right" -> "window.luoWordActions && window.luoWordActions.format({align:'right'})"
            "delete" -> "window.luoWordActions && window.luoWordActions.deleteSelection()"
            "pdf-remove-selection" -> "window.luoRedaction && window.luoRedaction.removeSelection()"
            "pdf-remove-image" -> "window.luoRedaction && window.luoRedaction.removeSelectedImage()"
            "pdf-transform-image" -> { inputDraft = "12,8,1.2,1.2"; inputDialogAction = "pdf-transform-image"; return }
            "sheet-sort" -> { inputDraft = "A1:D20,B,asc"; inputDialogAction = "sheet-sort"; return }
            "sheet-filter" -> { inputDraft = "A1:D20,B,Open"; inputDialogAction = "sheet-filter"; return }
            "sheet-clear-filter" -> { inputDraft = "A1:D20,B"; inputDialogAction = "sheet-clear-filter"; return }
            "pdf-bold" -> "window.luoRedaction && window.luoRedaction.formatSelection({bold:true})"
            "pdf-italic" -> "window.luoRedaction && window.luoRedaction.formatSelection({italic:true})"
            "pdf-12pt" -> "window.luoRedaction && window.luoRedaction.formatSelection({sizePt:12})"
            "pdf-blue" -> "window.luoRedaction && window.luoRedaction.formatSelection({color:'#2878c8'})"
            "pdf-arial" -> "window.luoRedaction && window.luoRedaction.formatSelection({fontFamily:'Arial'})"
            "custom-font-size" -> { inputDraft = ""; inputDialogAction = "font-size"; return }
            "custom-font-family" -> { inputDraft = ""; inputDialogAction = "font-family"; return }
            "custom-text-color" -> { inputDraft = ""; inputDialogAction = "text-color"; return }
            "pdf-custom-font-size" -> { inputDraft = ""; inputDialogAction = "pdf-font-size"; return }
            "pdf-custom-font-family" -> { inputDraft = ""; inputDialogAction = "pdf-font-family"; return }
            "pdf-custom-text-color" -> { inputDraft = ""; inputDialogAction = "pdf-text-color"; return }
            "insert-table" -> "window.luoWordActions && window.luoWordActions.run('insertTable',{rows:2,columns:2})"
            "insert-table-row" -> "window.luoWordActions && window.luoWordActions.run('insertTableRow',{count:1})"
            "delete-table-row" -> "window.luoWordActions && window.luoWordActions.run('removeTableRow',{})"
            "insert-table-column" -> "window.luoWordActions && window.luoWordActions.run('insertTableColumn',{count:1})"
            "delete-table-column" -> "window.luoWordActions && window.luoWordActions.run('removeTableColumn',{})"
            "insert-sheet" -> "window.luoWordActions && window.luoWordActions.run('insertSheet',{})"
            "delete-sheet" -> "window.luoWordActions && window.luoWordActions.run('removeSheet',{})"
            "insert-row" -> "window.luoWordActions && window.luoWordActions.run('insertRows','above')"
            "delete-rows" -> "window.luoWordActions && window.luoWordActions.run('deleteRows',{})"
            "insert-columns" -> "window.luoWordActions && window.luoWordActions.run('insertColumns','left')"
            "delete-columns" -> "window.luoWordActions && window.luoWordActions.run('deleteColumns',{})"
            "insert-slide" -> "window.luoWordActions && window.luoWordActions.run('insertSlide',{})"
            "delete-slide" -> "window.luoWordActions && window.luoWordActions.run('removeSlide',{})"
            "move-slide-left" -> "window.luoWordActions && window.luoWordActions.run('moveSlide',{index:Math.max(0,$pageIndex-1)})"
            "move-slide-right" -> "window.luoWordActions && window.luoWordActions.run('moveSlide',{index:$pageIndex+1})"
            "insert-textbox" -> "window.luoWordActions && window.luoWordActions.run('insertTextBox',{width:'8cm',height:'2cm'})"
            "move-sheet-left" -> "window.luoWordActions && window.luoWordActions.run('moveSheet',{index:0})"
            "move-sheet-right" -> "window.luoWordActions && window.luoWordActions.run('moveSheet',{index:Math.max(0,odr.editing.sheetNames().length-1)})"
            "remove-table" -> "window.luoWordActions && window.luoWordActions.run('removeTable',{})"
            else -> return
        }
        runPageScript(script)
    }

    private fun applyCustomFormat(action: String, rawValue: String): Boolean {
        val value = rawValue.trim()
        try {
            when (action) {
                "font-size" -> {
                    val size = value.removeSuffix("pt").toFloatOrNull()
                        ?: throw IllegalArgumentException("Enter a font size such as 11, 12 or 14.")
                    require(size in 4f..200f) { "Font size must be between 4 pt and 200 pt." }
                    runPageScript("window.luoWordActions && window.luoWordActions.format({size:'" + size + "pt'})")
                }
                "font-family" -> {
                    require(value.length in 1..80 && value.lineSequence().count() == 1) {
                        "Enter a font family name (up to 80 characters)."
                    }
                    runPageScript("window.luoWordActions && window.luoWordActions.format({font:" + JSONObject.quote(value) + "})")
                }
                "text-color" -> {
                    require(value.matches(Regex("^#[0-9a-fA-F]{6}$"))) { "Use a six-digit color such as #2878C8." }
                    runPageScript("window.luoWordActions && window.luoWordActions.format({color:" + JSONObject.quote(value) + "})")
                }
                "pdf-font-size" -> {
                    val size = value.removeSuffix("pt").toFloatOrNull()
                        ?: throw IllegalArgumentException("Enter a PDF font size such as 11, 12 or 14.")
                    require(size in 4f..96f) { "PDF replacement text must be between 4 pt and 96 pt." }
                    runPageScript("window.luoRedaction && window.luoRedaction.formatSelection({sizePt:$size})")
                }
                "pdf-font-family" -> {
                    require(value.length in 1..80 && value.lineSequence().count() == 1) {
                        "Enter a font family name (up to 80 characters)."
                    }
                    runPageScript("window.luoRedaction && window.luoRedaction.formatSelection({fontFamily:" + JSONObject.quote(value) + "})")
                }
                "pdf-text-color" -> {
                    require(value.matches(Regex("^#[0-9a-fA-F]{6}$"))) { "Use a six-digit color such as #2878C8." }
                    runPageScript("window.luoRedaction && window.luoRedaction.formatSelection({color:" + JSONObject.quote(value) + "})")
                }
            }
            return true
        } catch (error: IllegalArgumentException) {
            errorMessage = error.message ?: "The formatting value is invalid."
            return false
        }
    }

    private fun applySignature(strokes: List<List<Float>>) {
        if (strokes.isEmpty()) return
        val payload = JSONObject().put("strokes", JSONArray().apply {
            strokes.forEach { points ->
                put(JSONArray().apply { points.forEach { put(it.toDouble()) } })
            }
        }).toString()
        val encodedPayload = JSONObject.quote(payload)
        runPageScript(
            "if(window.odr&&odr.annotation){odr.annotation.setStamp(JSON.parse($encodedPayload));odr.annotation.press('stamp');}"
        )
    }

    private fun requestSave(saveAction: () -> Unit) {
        val session = activeSession ?: return
        if (!session.isPdf) {
            saveAction()
            return
        }
        lifecycleScope.launch {
            busy = true
            try {
                val redactions = readPageValue("window.luoRedaction ? window.luoRedaction.get() : null")
                val areaMarks = LuoPdfNativeEditor.areaRedactionsOnly(redactions)
                val hasRedactions = !areaMarks.isNullOrBlank() && areaMarks != "null" &&
                    runCatching { JSONArray(areaMarks).length() > 0 }.getOrDefault(false)
                if (hasRedactions) {
                    pendingSaveAction = saveAction
                    showRedactionWarning = true
                } else {
                    saveAction()
                }
            } catch (error: Throwable) {
                errorMessage = error.message ?: "The PDF redaction marks could not be checked."
            } finally {
                busy = false
            }
        }
    }

    private fun confirmRedactionSave() {
        val action = pendingSaveAction
        pendingSaveAction = null
        showRedactionWarning = false
        action?.invoke()
    }

    private fun cancelRedactionSave() {
        pendingSaveAction = null
        showRedactionWarning = false
    }

    private fun saveToUri(uri: Uri) {
        val session = activeSession ?: return
        lifecycleScope.launch {
            busy = true
            errorMessage = null
            try {
                val operations = if (session.canEdit && !session.isCodeText) {
                    readPageValue("window.odr && odr.editing ? JSON.stringify(odr.editing.getOperations()) : null")
                } else null
                val editedText = if (session.isCodeText) {
                    readPageValue("window.luoCodeEditor ? window.luoCodeEditor.getText() : null")
                } else null
                val annotations = if (session.isPdf) {
                    readPageValue("window.odr && odr.annotation ? JSON.stringify(odr.annotation.getAnnotations()) : null")
                } else null
                val redactions = if (session.isPdf) {
                    readPageValue("window.luoRedaction ? window.luoRedaction.get() : null")
                } else null
                val spreadsheetJson = JSONArray(spreadsheetOperations).toString()
                val rawBytes = withContext(Dispatchers.IO) {
                    session.exportBytes(operations, annotations, editedText, layoutSettings, spreadsheetJson)
                }
                val bytes = if (session.isPdf) {
                    withContext(Dispatchers.IO) {
                        val nativeEdited = LuoPdfNativeEditor.apply(this@LuoWordActivity, rawBytes, redactions, annotations)
                        val areaMarks = LuoPdfNativeEditor.areaRedactionsOnly(redactions)
                        LuoPdfPermanentRedactor.redact(this@LuoWordActivity, nativeEdited, areaMarks, annotations)
                    }
                } else rawBytes

                withContext(Dispatchers.IO) {
                    val output = contentResolver.openOutputStream(uri, "wt")
                        ?: throw IllegalStateException("Android could not create the selected output file.")
                    output.use { it.write(bytes); it.flush() }
                    LuoWordHistoryStore.capture(this@LuoWordActivity, session.historyKey, session.sourceFile, session.fileName)
                    session.replaceSource(bytes)
                }
                session.originalUri = uri

                if (session.isPdf || session.extension in setOf("xlsx", "ods")) {
                    val replacement = withContext(Dispatchers.IO) {
                        LuoDocumentEngine.openFile(
                            this@LuoWordActivity,
                            session.sourceFile,
                            session.fileName,
                            session.historyKey,
                            originalUri = uri
                        )
                    }
                    activeSession = replacement
                    pageIndex = pageIndex.coerceIn(0, replacement.pages.lastIndex)
                    session.close()
                    spreadsheetOperations = emptyList()
                    spreadsheetRedoOperations = emptyList()
                } else if (session.isCodeText) {
                    runPageScript("window.luoCodeEditor && window.luoCodeEditor.committed()")
                } else {
                    runPageScript("window.odr && odr.editing && odr.editing.committed()")
                }
                historyEntries = LuoWordHistoryStore.entries(this@LuoWordActivity, session.historyKey)
                Toast.makeText(this@LuoWordActivity, "Saved " + session.fileName, Toast.LENGTH_SHORT).show()
            } catch (error: Throwable) {
                errorMessage = error.message ?: "The document could not be saved."
            } finally {
                busy = false
            }
        }
    }

    private fun saveMergedPdfs(destinationUri: Uri) {
        val uris = pendingMergeUris
        pendingMergeUris = emptyList()
        if (uris.size < 2) return
        lifecycleScope.launch {
            busy = true
            try {
                val sources = uris.map { uri ->
                    DocumentFile.fromSingleUri(this@LuoWordActivity, uri)
                        ?: throw IllegalArgumentException("One of the selected PDFs is unavailable.")
                }
                val destination = DocumentFile.fromSingleUri(this@LuoWordActivity, destinationUri)
                    ?: throw IllegalArgumentException("The merged PDF destination is unavailable.")
                val result = withContext(Dispatchers.IO) {
                    performLuoPdfTool(this@LuoWordActivity, sources, destination, "MERGE", "")
                }
                Toast.makeText(this@LuoWordActivity, result, Toast.LENGTH_LONG).show()
                openUri(destinationUri)
            } catch (error: Throwable) {
                errorMessage = error.message ?: "The PDFs could not be merged."
            } finally {
                busy = false
            }
        }
    }

    private fun previewExport() {
        val session = activeSession ?: return
        lifecycleScope.launch {
            busy = true
            errorMessage = null
            try {
                val operations = if (session.canEdit && !session.isCodeText) {
                    readPageValue("window.odr && odr.editing ? JSON.stringify(odr.editing.getOperations()) : null")
                } else null
                val editedText = if (session.isCodeText) {
                    readPageValue("window.luoCodeEditor ? window.luoCodeEditor.getText() : null")
                } else null
                val annotations = if (session.isPdf) {
                    readPageValue("window.odr && odr.annotation ? JSON.stringify(odr.annotation.getAnnotations()) : null")
                } else null
                val redactions = if (session.isPdf) {
                    readPageValue("window.luoRedaction ? window.luoRedaction.get() : null")
                } else null
                val spreadsheetJson = JSONArray(spreadsheetOperations).toString()
                val rawBytes = withContext(Dispatchers.IO) {
                    session.exportBytes(operations, annotations, editedText, layoutSettings, spreadsheetJson)
                }
                val bytes = if (session.isPdf) {
                    withContext(Dispatchers.IO) {
                        val nativeEdited = LuoPdfNativeEditor.apply(this@LuoWordActivity, rawBytes, redactions, annotations)
                        val areaMarks = LuoPdfNativeEditor.areaRedactionsOnly(redactions)
                        LuoPdfPermanentRedactor.redact(this@LuoWordActivity, nativeEdited, areaMarks, annotations)
                    }
                } else rawBytes
                val previewFile = withContext(Dispatchers.IO) {
                    File(cacheDir, "luoword-preview-" + System.currentTimeMillis() + "." + session.extension).apply {
                        writeBytes(bytes)
                    }
                }
                startActivity(Intent(this@LuoWordActivity, LuoWordActivity::class.java).apply {
                    putExtra(EXTRA_FILE_PATH, previewFile.absolutePath)
                    putExtra(EXTRA_FILE_NAME, session.fileName)
                    putExtra(EXTRA_HISTORY_KEY, session.historyKey)
                    putExtra(EXTRA_READ_ONLY, true)
                })
            } catch (error: Throwable) {
                errorMessage = error.message ?: "The export preview could not be generated."
            } finally {
                busy = false
            }
        }
    }

    private fun openReview() {
        val session = activeSession ?: return
        lifecycleScope.launch {
            try {
                if (session.isCodeText) {
                    val editedText = readPageValue("window.luoCodeEditor ? window.luoCodeEditor.getText() : null")
                    reviewChanges = if (editedText != null && editedText != session.codeText) {
                        listOf(LuoWordChange("Source changes", "The source text differs from the saved version.", "edit"))
                    } else emptyList()
                } else {
                    val operations = if (session.canEdit) {
                        readPageValue("window.odr && odr.editing ? JSON.stringify(odr.editing.getOperations()) : null")
                    } else null
                    val annotations = if (session.isPdf) {
                        readPageValue("window.odr && odr.annotation ? JSON.stringify(odr.annotation.getAnnotations()) : null")
                    } else null
                    val redactions = if (session.isPdf) {
                        readPageValue("window.luoRedaction ? window.luoRedaction.get() : null")
                    } else null
                    reviewChanges = LuoWordReviewParser.parse(operations, annotations, redactions)
                    layoutSettings?.takeIf { session.extension == "docx" }?.let { settings ->
                        val details = buildList {
                            if (listOf(settings.marginTopMm, settings.marginRightMm, settings.marginBottomMm, settings.marginLeftMm).any { it != null }) add("Page margins updated")
                            if (settings.paragraphBeforePt != null || settings.paragraphAfterPt != null || settings.lineSpacing != null) add("Paragraph and line spacing updated")
                            if (settings.headerText.isNotEmpty()) add("Header text updated")
                            if (settings.footerText.isNotEmpty()) add("Footer text updated")
                            if (settings.pageNumbers) add("Automatic page numbering enabled")
                            if (settings.trackChanges) add("Native Word Track Changes enabled for supported text paragraphs")
                        }.joinToString(" · ").ifBlank { "DOCX layout settings applied" }
                        reviewChanges = reviewChanges + LuoWordChange("Document layout", details, "layout")
                    }
                }
                showReview = true
            } catch (error: Throwable) {
                errorMessage = error.message ?: "Review information could not be loaded."
            }
        }
    }

    private fun openHistory() {
        val session = activeSession ?: return
        historyEntries = LuoWordHistoryStore.entries(this, session.historyKey)
        showHistory = true
    }

    private fun restoreVersion(entry: LuoWordHistoryEntry) {
        val current = activeSession ?: return
        showHistory = false
        lifecycleScope.launch {
            busy = true
            try {
                withContext(Dispatchers.IO) {
                    LuoWordHistoryStore.capture(this@LuoWordActivity, current.historyKey, current.sourceFile, current.fileName)
                }
                val restored = withContext(Dispatchers.IO) {
                    LuoDocumentEngine.openFile(
                        this@LuoWordActivity,
                        entry.file,
                        current.fileName,
                        current.historyKey,
                        originalUri = current.originalUri
                    )
                }
                activeSession = restored
                pageIndex = 0
                current.close()
                historyEntries = LuoWordHistoryStore.entries(this@LuoWordActivity, current.historyKey)
                Toast.makeText(this@LuoWordActivity, "Previous version restored", Toast.LENGTH_SHORT).show()
            } catch (error: Throwable) {
                errorMessage = error.message ?: "The previous version could not be restored."
            } finally {
                busy = false
            }
        }
    }

    private fun runPageScript(script: String) {
        activeWebView?.evaluateJavascript(script, null)
    }

    private suspend fun readPageValue(script: String): String? =
        suspendCancellableCoroutine { continuation ->
            val view = activeWebView
            if (view == null) {
                continuation.resume(null)
                return@suspendCancellableCoroutine
            }
            view.post {
                view.evaluateJavascript(script) { raw ->
                    if (continuation.isActive) continuation.resume(unwrapJavascriptResult(raw))
                }
            }
        }

    private fun unwrapJavascriptResult(raw: String?): String? {
        if (raw.isNullOrBlank() || raw == "null") return null
        return runCatching {
            when (val value = JSONTokener(raw).nextValue()) {
                null, JSONObject.NULL -> null
                is String -> value
                is JSONObject, is JSONArray -> value.toString()
                else -> value.toString()
            }
        }.getOrElse { raw }
    }

    private fun queryDisplayName(uri: Uri): String? {
        var cursor: Cursor? = null
        return try {
            cursor = contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
            if (cursor != null && cursor.moveToFirst()) cursor.getString(cursor.getColumnIndexOrThrow(OpenableColumns.DISPLAY_NAME)) else null
        } catch (_: Throwable) {
            null
        } finally {
            cursor?.close()
        }
    }

    private fun historyKeyFor(identity: String, name: String): String {
        val bytes = MessageDigest.getInstance("SHA-256").digest((identity + "|" + name).toByteArray(Charsets.UTF_8))
        return bytes.joinToString("") { "%02x".format(it) }
    }

    override fun onDestroy() {
        runCatching { activeWebView?.stopLoading() }
        runCatching { activeWebView?.destroy() }
        activeWebView = null
        activeSession?.close()
        activeSession = null
        super.onDestroy()
    }
}

internal data class LuoWordChange(val title: String, val detail: String, val kind: String)

internal object LuoWordReviewParser {
    fun parse(operationsJson: String?, annotationsJson: String?, redactionsJson: String? = null): List<LuoWordChange> {
        val changes = mutableListOf<LuoWordChange>()
        if (!operationsJson.isNullOrBlank() && operationsJson != "null") {
            runCatching {
                val operations = JSONObject(operationsJson).optJSONArray("ops") ?: JSONArray()
                for (index in 0 until operations.length()) {
                    val operation = operations.optJSONObject(index) ?: continue
                    val type = operation.optString("op", "edit")
                    val detail = when (type) {
                        "insertText", "insertRun" -> operation.optString("text", "New text")
                        "deleteText" -> operation.optString("text", operation.optString("from", "Selected text"))
                        "setContent" -> "Document text replaced"
                        "format", "setStyle", "setParagraphStyle" -> "Text or paragraph formatting changed"
                        "insertImage" -> "Image inserted"
                        "removeElement" -> "Document element removed"
                        "insertTable" -> "Table inserted"
                        "insertComment" -> "Comment added"
                        "insertRows", "deleteRows" -> "Spreadsheet rows changed"
                        "insertColumns", "deleteColumns" -> "Spreadsheet columns changed"
                        "insertSlide", "removeSlide", "moveSlide" -> "Presentation slides changed"
                        else -> type.replaceFirstChar { it.uppercase() }
                    }
                    val title = when (type) {
                        "insertText", "insertRun", "insertImage", "insertTable", "insertComment" -> "Addition"
                        "deleteText", "removeElement", "removeSlide", "deleteRows", "deleteColumns" -> "Removal"
                        else -> "Revision"
                    }
                    changes += LuoWordChange(title, detail.take(180), type)
                }
            }
        }
        if (!annotationsJson.isNullOrBlank() && annotationsJson != "null") {
            runCatching {
                val annotations = JSONObject(annotationsJson).optJSONArray("annotations") ?: JSONArray()
                for (index in 0 until annotations.length()) {
                    val annotation = annotations.optJSONObject(index) ?: continue
                    changes += LuoWordChange(
                        "PDF annotation",
                        annotation.optString("type", "Mark") + " on page " + (annotation.optInt("page", 0) + 1),
                        "annotation"
                    )
                }
            }
        }
        if (!redactionsJson.isNullOrBlank() && redactionsJson != "null") {
            runCatching {
                val redactions = JSONArray(redactionsJson)
                for (index in 0 until redactions.length()) {
                    val mark = redactions.optJSONObject(index) ?: continue
                    val pageLabel = "page " + (mark.optInt("page", 0) + 1)
                    val replacement = mark.optString("replacementText", "")
                    val selected = mark.optString("selectedText", "")
                    when {
                        replacement.isNotEmpty() && replacement == selected -> {
                            val font = mark.optString("fontFamily", "original font")
                            val sizeRatio = mark.optDouble("fontSizeRatio", Double.NaN)
                            val pageWidth = mark.optDouble("pageWidth", Double.NaN)
                            val sizePt = sizeRatio * pageWidth * 0.75
                            changes += LuoWordChange(
                                "PDF typography revision",
                                "Restyled selected text on $pageLabel · $font" +
                                    if (sizePt.isFinite() && sizePt > 0) " · ${(sizePt * 10).toInt() / 10f} pt" else "",
                                "pdf-format"
                            )
                        }
                        replacement.isNotEmpty() -> changes += LuoWordChange(
                            "PDF text replacement",
                            (selected.take(70) + " → " + replacement.take(90) + " · " + pageLabel),
                            "pdf-replace"
                        )
                        else -> changes += LuoWordChange(
                            "Pending permanent redaction",
                            if (selected.isNotEmpty()) "Removed selected text on $pageLabel" else "Blackout area on $pageLabel",
                            "redaction"
                        )
                    }
                }
            }
        }
        return changes
    }
}

internal data class LuoWordHistoryEntry(val file: File) {
    val timestamp: Long get() = file.lastModified()
    val displayTime: String get() = DateFormat.getDateTimeInstance().format(Date(timestamp))
}

internal object LuoWordHistoryStore {
    private const val MAX_VERSIONS = 12
    private const val MAX_TOTAL_BYTES = 96L * 1024L * 1024L

    fun entries(context: android.content.Context, key: String): List<LuoWordHistoryEntry> {
        val directory = File(File(context.filesDir, "luoword-history"), key)
        return directory.listFiles()?.filter { it.isFile }?.sortedByDescending { it.lastModified() }
            ?.map { LuoWordHistoryEntry(it) } ?: emptyList()
    }

    fun capture(context: android.content.Context, key: String, source: File, displayName: String) {
        if (!source.isFile || source.length() == 0L) return
        val directory = File(File(context.filesDir, "luoword-history"), key).apply { mkdirs() }
        val safeName = displayName.substringAfterLast('/').replace(Regex("[^A-Za-z0-9._-]"), "_").take(80)
        val snapshot = File(directory, System.currentTimeMillis().toString() + "-" + safeName)
        source.copyTo(snapshot, overwrite = true)
        val versions = directory.listFiles()?.filter { it.isFile }?.sortedByDescending { it.lastModified() }.orEmpty()
        var total = 0L
        versions.forEachIndexed { index, file ->
            total += file.length()
            if (index >= MAX_VERSIONS || total > MAX_TOTAL_BYTES) file.delete()
        }
    }
}

@Composable
private fun LuoWordScreen(
    session: LuoWordSession?,
    pageIndex: Int,
    busy: Boolean,
    errorMessage: String?,
    showReview: Boolean,
    reviewChanges: List<LuoWordChange>,
    showHistory: Boolean,
    showRedactionWarning: Boolean,
    showSignaturePad: Boolean,
    showLayoutDialog: Boolean,
    layoutSettings: LuoWordLayoutSettings?,
    inputDialogAction: String?,
    inputDraft: String,
    historyEntries: List<LuoWordHistoryEntry>,
    onOpen: () -> Unit,
    onScan: () -> Unit,
    onOcr: () -> Unit,
    onSave: () -> Unit,
    onSaveCopy: () -> Unit,
    onMerge: () -> Unit,
    onRedact: () -> Unit,
    onClearRedactions: () -> Unit,
    onSignature: () -> Unit,
    onSaveSignature: (List<List<Float>>) -> Unit,
    onDismissSignature: () -> Unit,
    onInputDialogValueChange: (String) -> Unit,
    onOpenComment: () -> Unit,
    onOpenReplace: () -> Unit,
    onConfirmInputDialog: () -> Unit,
    onDismissInputDialog: () -> Unit,
    onEditorAction: (String) -> Unit,
    onOpenLayout: () -> Unit,
    onApplyLayout: (LuoWordLayoutSettings) -> Unit,
    onDismissLayout: () -> Unit,
    onInsertImage: () -> Unit,
    onConfirmRedaction: () -> Unit,
    onCancelRedaction: () -> Unit,
    onPreview: () -> Unit,
    onReview: () -> Unit,
    onHistory: () -> Unit,
    onRestore: (LuoWordHistoryEntry) -> Unit,
    onDismissReview: () -> Unit,
    onDismissHistory: () -> Unit,
    onDismissError: () -> Unit,
    onPageChange: (Int) -> Unit,
    onUndo: () -> Unit,
    onRedo: () -> Unit,
    onHighlight: () -> Unit,
    onUnderline: () -> Unit,
    onInk: () -> Unit,
    onRotatePage: () -> Unit,
    onRemovePage: () -> Unit,
    onInsertPage: () -> Unit,
    onMovePageBack: () -> Unit,
    onMovePageForward: () -> Unit,
    onWebViewReady: (WebView?) -> Unit
) {
    val context = LocalContext.current
    MaterialTheme {
        Surface(modifier = Modifier.fillMaxSize(), color = LuoThemeColor(Color(0xFF07090D))) {
            Column(
                modifier = Modifier.fillMaxSize().padding(horizontal = 14.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        modifier = Modifier.size(44.dp).clip(RoundedCornerShape(14.dp))
                            .background(LuoPalette.surface)
                            .border(1.dp, LuoThemeColor(Color(0xFF596779)), RoundedCornerShape(14.dp)),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(Icons.Rounded.Description, contentDescription = null, tint = LuoPalette.silverHighlight, modifier = Modifier.size(25.dp))
                    }
                    Column(modifier = Modifier.weight(1f).padding(start = 11.dp)) {
                        Text("Luo Word", color = Color.White, fontSize = 21.sp, fontWeight = FontWeight.Bold)
                        Text(session?.fileName ?: "Document workspace", color = LuoThemeColor(Color(0xFF9BA8B8)), fontSize = 12.sp, maxLines = 1)
                    }
                    IconButton(onClick = onOpen, enabled = !busy) {
                        Icon(Icons.Rounded.FolderOpen, contentDescription = "Open document", tint = LuoPalette.silverHighlight)
                    }
                }

                if (session == null) {
                    LuoWordEmptyState(onOpen, onScan, onOcr)
                } else {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(7.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        LuoWordTag(session.formatLabel)
                        LuoWordTag(if (session.canEdit) "Editable" else if (session.canAnnotate) "PDF markup" else "Read only")
                        LuoWordTag(session.pages.size.toString() + " views")
                    }
                    if (session.canEdit && session.extension in setOf("docx", "pptx", "odt", "odp")) {
                        Text(
                            "Object editing: tap a supported image or frame, then drag its handles to move or resize. Press Delete to remove it.",
                            color = LuoThemeColor(Color(0xFF9BA8B8)),
                            fontSize = 11.sp
                        )
                    }

                    if (session.pages.size > 1) {
                        Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center) {
                            IconButton(onClick = { onPageChange(pageIndex - 1) }, enabled = pageIndex > 0) {
                                Icon(Icons.Rounded.ChevronLeft, contentDescription = "Previous page", tint = Color.White)
                            }
                            Text((pageIndex + 1).toString() + " / " + session.pages.size, color = LuoThemeColor(Color(0xFFD9E4F0)), fontSize = 13.sp, fontWeight = FontWeight.Medium)
                            IconButton(onClick = { onPageChange(pageIndex + 1) }, enabled = pageIndex < session.pages.lastIndex) {
                                Icon(Icons.Rounded.ChevronRight, contentDescription = "Next page", tint = Color.White)
                            }
                        }
                    }

                    Box(
                        modifier = Modifier.weight(1f).fillMaxWidth()
                            .clip(RoundedCornerShape(18.dp))
                            .background(LuoThemeColor(Color(0xFFE9EDF2)))
                            .border(1.dp, LuoThemeColor(Color(0xFF596779)), RoundedCornerShape(18.dp))
                    ) {
                        androidx.compose.runtime.key(session.id) {
                            AndroidView(
                                modifier = Modifier.fillMaxSize(),
                                factory = { viewContext ->
                                    val assetLoader = WebViewAssetLoader.Builder()
                                        .addPathHandler("/luoword/", WebViewAssetLoader.InternalStoragePathHandler(viewContext, session.assetRoot))
                                        .build()
                                    WebView(viewContext).apply {
                                        setBackgroundColor(android.graphics.Color.TRANSPARENT)
                                        settings.javaScriptEnabled = true
                                        settings.domStorageEnabled = true
                                        settings.allowFileAccess = false
                                        settings.allowContentAccess = false
                                        settings.allowFileAccessFromFileURLs = false
                                        settings.allowUniversalAccessFromFileURLs = false
                                        settings.mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
                                        settings.javaScriptCanOpenWindowsAutomatically = false
                                        settings.setSupportMultipleWindows(false)
                                        settings.mediaPlaybackRequiresUserGesture = true
                                        settings.safeBrowsingEnabled = true
                                        webViewClient = object : WebViewClient() {
                                            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                                                val target = request.url
                                                return target.scheme != "https" ||
                                                    target.host != "appassets.androidplatform.net" ||
                                                    target.path?.startsWith("/luoword/") != true
                                            }

                                            override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? {
                                                val target = request.url
                                                val allowed = target.scheme == "https" &&
                                                    target.host == "appassets.androidplatform.net" &&
                                                    target.path?.startsWith("/luoword/") == true
                                                if (!allowed) {
                                                    return WebResourceResponse("text/plain", "UTF-8", ByteArrayInputStream(byteArrayOf()))
                                                }
                                                return assetLoader.shouldInterceptRequest(target)
                                                    ?: WebResourceResponse("text/plain", "UTF-8", ByteArrayInputStream(byteArrayOf()))
                                            }

                                            override fun onPageFinished(view: WebView, url: String?) {
                                                if (session.canEdit && !session.isCodeText && !session.isPdf) {
                                                    view.evaluateJavascript(LuoWordEditingBridge.installScript, null)
                                                }
                                                if (session.isPdf) {
                                                    view.evaluateJavascript(LuoPdfRedactionOverlay.installScript, null)
                                                }
                                                if (session.isCodeText) {
                                                    val format = JSONObject.quote(session.extension)
                                                    val source = JSONObject.quote(session.codeText.orEmpty())
                                                    val readOnly = session.readOnlyPreview
                                                    view.evaluateJavascript(
                                                        "window.luoCodeEditor.setFormat($format);window.luoCodeEditor.setText($source);window.luoCodeEditor.setReadOnly($readOnly);",
                                                        null
                                                    )
                                                }
                                            }
                                        }
                                        tag = session.pageUrl(pageIndex)
                                        loadUrl(session.pageUrl(pageIndex))
                                        onWebViewReady(this)
                                    }
                                },
                                update = { view ->
                                    val target = session.pageUrl(pageIndex)
                                    if (view.tag != target) {
                                        view.tag = target
                                        view.loadUrl(target)
                                    }
                                    onWebViewReady(view)
                                },
                                onRelease = { view ->
                                    view.stopLoading()
                                    view.destroy()
                                    onWebViewReady(null)
                                }
                            )
                        }
                    }

                    if (session.canEdit || session.canAnnotate) {
                        Row(
                            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(7.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            LuoWordToolButton("Undo", Icons.Rounded.Undo, onUndo, busy)
                            LuoWordToolButton("Redo", Icons.Rounded.Redo, onRedo, busy)
                            if (session.canEdit && !session.isPdf && !session.isCodeText) {
                                if (session.extension == "docx") {
                                    LuoWordToolButton("Page layout", Icons.Rounded.Description, onOpenLayout, busy)
                                }
                                LuoWordToolButton("Bold", Icons.Rounded.Create, { onEditorAction("bold") }, busy)
                                LuoWordToolButton("Italic", Icons.Rounded.Create, { onEditorAction("italic") }, busy)
                                LuoWordToolButton("Underline", Icons.Rounded.Description, { onEditorAction("underline") }, busy)
                                LuoWordToolButton("Strike", Icons.Rounded.Create, { onEditorAction("strike") }, busy)
                                LuoWordToolButton("Highlight text", Icons.Rounded.Highlight, { onEditorAction("highlight-text") }, busy)
                                LuoWordToolButton("Super", Icons.Rounded.Create, { onEditorAction("superscript") }, busy)
                                LuoWordToolButton("Sub", Icons.Rounded.Create, { onEditorAction("subscript") }, busy)
                                LuoWordToolButton("12 pt", Icons.Rounded.Create, { onEditorAction("font-12") }, busy)
                                LuoWordToolButton("16 pt", Icons.Rounded.Create, { onEditorAction("font-16") }, busy)
                                LuoWordToolButton("20 pt", Icons.Rounded.Create, { onEditorAction("font-20") }, busy)
                                LuoWordToolButton("Custom size", Icons.Rounded.Create, { onEditorAction("custom-font-size") }, busy)
                                LuoWordToolButton("Custom font", Icons.Rounded.Create, { onEditorAction("custom-font-family") }, busy)
                                LuoWordToolButton("Custom color", Icons.Rounded.Highlight, { onEditorAction("custom-text-color") }, busy)
                                LuoWordToolButton("Arial", Icons.Rounded.Create, { onEditorAction("font-arial") }, busy)
                                LuoWordToolButton("Georgia", Icons.Rounded.Create, { onEditorAction("font-georgia") }, busy)
                                LuoWordToolButton("Blue", Icons.Rounded.Create, { onEditorAction("color-blue") }, busy)
                                LuoWordToolButton("Black", Icons.Rounded.Create, { onEditorAction("color-black") }, busy)
                                LuoWordToolButton("Left", Icons.Rounded.ChevronLeft, { onEditorAction("align-left") }, busy)
                                LuoWordToolButton("Center", Icons.Rounded.Description, { onEditorAction("align-center") }, busy)
                                LuoWordToolButton("Right", Icons.Rounded.ChevronRight, { onEditorAction("align-right") }, busy)
                                LuoWordToolButton("Justify", Icons.Rounded.Description, { onEditorAction("align-justify") }, busy)
                                LuoWordToolButton("Delete selection", Icons.Rounded.Delete, { onEditorAction("delete") }, busy)
                                LuoWordToolButton("Replace", Icons.Rounded.Create, onOpenReplace, busy)
                                LuoWordToolButton("Comment", Icons.Rounded.RateReview, onOpenComment, busy)
                                LuoWordToolButton("Insert image", Icons.Rounded.Description, onInsertImage, busy)
                            }
                            if (session.canEdit && !session.isPdf && !session.isCodeText &&
                                session.extension in setOf("docx", "doc", "odt", "rtf", "txt", "md", "markdown")) {
                                LuoWordToolButton("Insert table", Icons.Rounded.Description, { onEditorAction("insert-table") }, busy)
                                LuoWordToolButton("Add row", Icons.Rounded.ChevronRight, { onEditorAction("insert-table-row") }, busy)
                                LuoWordToolButton("Remove row", Icons.Rounded.Delete, { onEditorAction("delete-table-row") }, busy)
                                LuoWordToolButton("Add column", Icons.Rounded.ChevronRight, { onEditorAction("insert-table-column") }, busy)
                                LuoWordToolButton("Remove column", Icons.Rounded.Delete, { onEditorAction("delete-table-column") }, busy)
                                LuoWordToolButton("Remove table", Icons.Rounded.Delete, { onEditorAction("remove-table") }, busy)
                            }
                            if (session.canEdit && !session.isPdf && !session.isCodeText &&
                                session.extension in setOf("xlsx", "xls", "ods", "csv")) {
                                LuoWordToolButton("Insert row", Icons.Rounded.ChevronRight, { onEditorAction("insert-row") }, busy)
                                LuoWordToolButton("Delete rows", Icons.Rounded.Delete, { onEditorAction("delete-rows") }, busy)
                                LuoWordToolButton("Insert column", Icons.Rounded.ChevronRight, { onEditorAction("insert-columns") }, busy)
                                LuoWordToolButton("Delete columns", Icons.Rounded.Delete, { onEditorAction("delete-columns") }, busy)
                                LuoWordToolButton("New sheet", Icons.Rounded.Description, { onEditorAction("insert-sheet") }, busy)
                                LuoWordToolButton("Remove sheet", Icons.Rounded.Delete, { onEditorAction("delete-sheet") }, busy)
                                LuoWordToolButton("Move sheet first", Icons.Rounded.ChevronLeft, { onEditorAction("move-sheet-left") }, busy)
                                LuoWordToolButton("Move sheet last", Icons.Rounded.ChevronRight, { onEditorAction("move-sheet-right") }, busy)
                                LuoWordToolButton("Cell fill", Icons.Rounded.Highlight, { onEditorAction("cell-fill") }, busy)
                                if (session.extension in setOf("xlsx", "ods")) {
                                    LuoWordToolButton("Sort range", Icons.Rounded.ChevronRight, { onEditorAction("sheet-sort") }, busy)
                                    LuoWordToolButton("Filter range", Icons.Rounded.Description, { onEditorAction("sheet-filter") }, busy)
                                    LuoWordToolButton("Clear filter", Icons.Rounded.Clear, { onEditorAction("sheet-clear-filter") }, busy)
                                }
                            }
                            if (session.canEdit && !session.isPdf && !session.isCodeText &&
                                session.extension in setOf("pptx", "ppt", "odp")) {
                                LuoWordToolButton("New slide", Icons.Rounded.Description, { onEditorAction("insert-slide") }, busy)
                                LuoWordToolButton("Remove slide", Icons.Rounded.Delete, { onEditorAction("delete-slide") }, busy)
                                LuoWordToolButton("Move slide left", Icons.Rounded.ChevronLeft, { onEditorAction("move-slide-left") }, busy)
                                LuoWordToolButton("Move slide right", Icons.Rounded.ChevronRight, { onEditorAction("move-slide-right") }, busy)
                                LuoWordToolButton("Text box", Icons.Rounded.Create, { onEditorAction("insert-textbox") }, busy)
                            }
                            if (session.canAnnotate) {
                                LuoWordToolButton("Bold text", Icons.Rounded.Create, { onEditorAction("pdf-bold") }, busy)
                                LuoWordToolButton("Italic text", Icons.Rounded.Create, { onEditorAction("pdf-italic") }, busy)
                                LuoWordToolButton("12 pt", Icons.Rounded.Create, { onEditorAction("pdf-12pt") }, busy)
                                LuoWordToolButton("Custom size", Icons.Rounded.Create, { onEditorAction("pdf-custom-font-size") }, busy)
                                LuoWordToolButton("Custom font", Icons.Rounded.Create, { onEditorAction("pdf-custom-font-family") }, busy)
                                LuoWordToolButton("Custom color", Icons.Rounded.Highlight, { onEditorAction("pdf-custom-text-color") }, busy)
                                LuoWordToolButton("Blue text", Icons.Rounded.Create, { onEditorAction("pdf-blue") }, busy)
                                LuoWordToolButton("Arial", Icons.Rounded.Create, { onEditorAction("pdf-arial") }, busy)
                                LuoWordToolButton("Highlight", Icons.Rounded.Highlight, onHighlight, busy)
                                LuoWordToolButton("Underline", Icons.Rounded.Description, onUnderline, busy)
                                LuoWordToolButton("Draw", Icons.Rounded.RateReview, onInk, busy)
                                LuoWordToolButton("Rotate", Icons.Rounded.ChevronRight, onRotatePage, busy)
                                LuoWordToolButton("Insert page", Icons.Rounded.Description, onInsertPage, busy)
                                LuoWordToolButton("Move left", Icons.Rounded.ChevronLeft, onMovePageBack, busy)
                                LuoWordToolButton("Move right", Icons.Rounded.ChevronRight, onMovePageForward, busy)
                                LuoWordToolButton("Remove page", Icons.Rounded.ChevronLeft, onRemovePage, busy)
                                LuoWordToolButton("Remove selected", Icons.Rounded.Delete, { onEditorAction("pdf-remove-selection") }, busy)
                                LuoWordToolButton("Replace selected", Icons.Rounded.Create, onOpenReplace, busy)
                                LuoWordToolButton("Delete tapped image", Icons.Rounded.Delete, { onEditorAction("pdf-remove-image") }, busy)
                                LuoWordToolButton("Move/resize tapped image", Icons.Rounded.Create, { onEditorAction("pdf-transform-image") }, busy)
                                LuoWordToolButton("Replace tapped image", Icons.Rounded.Description, onInsertImage, busy)
                                LuoWordToolButton("Redact area", Icons.Rounded.Delete, onRedact, busy)
                                LuoWordToolButton("Clear marks", Icons.Rounded.Clear, onClearRedactions, busy)
                                LuoWordToolButton("Signature", Icons.Rounded.Create, onSignature, busy)
                                LuoWordToolButton("Merge PDFs", Icons.Rounded.FolderOpen, onMerge, busy)
                            }
                            LuoWordToolButton("Review", Icons.Rounded.RateReview, onReview, busy)
                            LuoWordToolButton("History", Icons.Rounded.History, onHistory, busy)
                            LuoWordToolButton("Preview", Icons.Rounded.Preview, onPreview, busy || !session.canSave)
                            LuoWordToolButton("Save copy", Icons.Rounded.Save, onSaveCopy, busy || !session.canSave)
                            LuoWordToolButton("Save", Icons.Rounded.Save, onSave, busy || !session.canSave, primary = true)
                        }
                    } else {
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text("PREVIEW ONLY", color = LuoThemeColor(Color(0xFF8FC7FF)), fontWeight = FontWeight.SemiBold)
                            Spacer(Modifier.width(10.dp))
                            Text(
                                "Viewing is available; editing is not supported for this format.",
                                color = LuoThemeColor(Color(0xFF9EACBD)),
                                fontSize = 12.sp
                            )
                        }
                    }
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(
                            onClick = onScan,
                            modifier = Modifier.weight(1f),
                            enabled = !busy,
                            border = androidx.compose.foundation.BorderStroke(1.dp, LuoThemeColor(Color(0xFF46566A))),
                            colors = ButtonDefaults.outlinedButtonColors(contentColor = LuoThemeColor(Color(0xFFDCEBFA)))
                        ) {
                            Icon(Icons.Rounded.DocumentScanner, contentDescription = null, modifier = Modifier.size(17.dp))
                            Text(" Scan pages", fontSize = 12.sp)
                        }
                        OutlinedButton(
                            onClick = onOcr,
                            modifier = Modifier.weight(1f),
                            enabled = !busy,
                            border = androidx.compose.foundation.BorderStroke(1.dp, LuoThemeColor(Color(0xFF46566A))),
                            colors = ButtonDefaults.outlinedButtonColors(contentColor = LuoThemeColor(Color(0xFFDCEBFA)))
                        ) {
                            Icon(Icons.Rounded.Description, contentDescription = null, modifier = Modifier.size(17.dp))
                            Text(" OCR to text", fontSize = 12.sp)
                        }
                    }
                }

                if (busy) {
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator(modifier = Modifier.size(17.dp), color = LuoPalette.silverHighlight, strokeWidth = 2.dp)
                        Text("  Processing document…", color = LuoThemeColor(Color(0xFF9BA8B8)), fontSize = 12.sp)
                    }
                }
            }
        }
    }

    if (showSignaturePad) {
        LuoSignaturePadDialog(
            onDismiss = onDismissSignature,
            onSave = onSaveSignature
        )
    }

    if (showLayoutDialog && session?.extension == "docx") {
        LuoWordLayoutDialog(
            initial = layoutSettings,
            onApply = onApplyLayout,
            onDismiss = onDismissLayout
        )
    }

    if (inputDialogAction != null) {
        val title = when (inputDialogAction) {
            "comment" -> "Add document comment"
            "font-size", "pdf-font-size" -> "Set exact font size"
            "font-family", "pdf-font-family" -> "Set font family"
            "text-color", "pdf-text-color" -> "Set text color"
            "pdf-transform-image" -> "Move or resize selected PDF image"
            "sheet-sort" -> "Sort spreadsheet rows"
            "sheet-filter" -> "Filter spreadsheet rows"
            "sheet-clear-filter" -> "Clear spreadsheet filter"
            else -> "Replace selected content"
        }
        val label = when (inputDialogAction) {
            "comment" -> "Comment"
            "font-size", "pdf-font-size" -> "Font size in points (e.g. 12)"
            "font-family", "pdf-font-family" -> "Font family (e.g. Arial)"
            "text-color", "pdf-text-color" -> "Hex color (e.g. #2878C8)"
            "pdf-transform-image" -> "dx,dy,scaleX,scaleY in PDF points"
            "sheet-sort" -> "A1 range,column,asc|desc"
            "sheet-filter" -> if (session?.extension == "ods") "A1 range,column,exact value" else "A1 range,column,value1;value2"
            "sheet-clear-filter" -> "A1 range[,column]"
            else -> "Replacement text"
        }
        AlertDialog(
            onDismissRequest = onDismissInputDialog,
            containerColor = LuoPalette.surface,
            title = { Text(title, color = Color.White, fontWeight = FontWeight.Bold) },
            text = {
                OutlinedTextField(
                    value = inputDraft,
                    onValueChange = onInputDialogValueChange,
                    label = { Text(label) },
                    minLines = 2,
                    maxLines = 5
                )
            },
            confirmButton = {
                TextButton(onClick = onConfirmInputDialog, enabled = inputDraft.isNotBlank()) {
                    Text(
                        when (inputDialogAction) {
                            "comment" -> "Add comment"
                            "font-size", "font-family", "text-color", "pdf-font-size", "pdf-font-family", "pdf-text-color",
                            "pdf-transform-image", "sheet-sort", "sheet-filter", "sheet-clear-filter" -> "Apply"
                            else -> "Replace"
                        },
                        color = LuoThemeColor(Color(0xFF8FC7FF))
                    )
                }
            },
            dismissButton = {
                TextButton(onClick = onDismissInputDialog) { Text("Cancel", color = LuoThemeColor(Color(0xFFB8C4D2))) }
            }
        )
    }

    if (showRedactionWarning) {
        AlertDialog(
            onDismissRequest = onCancelRedaction,
            containerColor = LuoThemeColor(Color(0xFF111722)),
            title = { Text("Permanent PDF redaction", color = Color.White, fontWeight = FontWeight.Bold) },
            text = {
                Text(
                    "The black areas will be burned into the PDF pages. The exported file is rasterized, removing the original text layer, links, forms, attachments and hidden page content. This cannot be undone in the redacted copy. Luo Word keeps the pre-redaction source in local version history.",
                    color = LuoThemeColor(Color(0xFFD5DEE8))
                )
            },
            confirmButton = {
                TextButton(onClick = onConfirmRedaction) { Text("Continue", color = LuoThemeColor(Color(0xFF8FC7FF))) }
            },
            dismissButton = {
                TextButton(onClick = onCancelRedaction) { Text("Cancel", color = LuoThemeColor(Color(0xFFB8C4D2))) }
            }
        )
    }

    if (showReview) {
        AlertDialog(
            onDismissRequest = onDismissReview,
            containerColor = LuoThemeColor(Color(0xFF111722)),
            title = { Text("Document review", color = Color.White, fontWeight = FontWeight.Bold) },
            text = {
                if (reviewChanges.isEmpty()) {
                    Text("No unsaved edits or annotations are recorded in this session.", color = LuoThemeColor(Color(0xFFB8C4D2)))
                } else {
                    LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        item {
                            Text(
                                "Luo Word review log · additions, removals and revisions. Native Microsoft Word Track Changes markup is not yet written.",
                                color = LuoThemeColor(Color(0xFF9BA8B8)),
                                fontSize = 12.sp
                            )
                        }
                        items(reviewChanges) { change ->
                            val markerColor = when (change.title) {
                                "Addition" -> LuoThemeColor(Color(0xFF78D6A5))
                                "Removal", "Pending permanent redaction" -> LuoThemeColor(Color(0xFFFF8A80))
                                "Revision", "Document layout", "PDF typography revision" -> LuoThemeColor(Color(0xFF8FC7FF))
                                else -> LuoThemeColor(Color(0xFFC2B2FF))
                            }
                            Column(
                                modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp))
                                    .background(LuoThemeColor(Color(0xFF1B2634))).padding(11.dp)
                            ) {
                                Text(change.title.uppercase(), color = markerColor, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                                Text(change.detail, color = LuoThemeColor(Color(0xFFE4EAF1)), fontSize = 13.sp)
                            }
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = onDismissReview) { Text("Close", color = LuoThemeColor(Color(0xFF8FC7FF))) } }
        )
    }

    if (showHistory) {
        AlertDialog(
            onDismissRequest = onDismissHistory,
            containerColor = LuoThemeColor(Color(0xFF111722)),
            title = { Text("Version history", color = Color.White, fontWeight = FontWeight.Bold) },
            text = {
                if (historyEntries.isEmpty()) {
                    Text("Saved versions will appear here after the first successful save.", color = LuoThemeColor(Color(0xFFB8C4D2)))
                } else {
                    LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        items(historyEntries) { entry ->
                            Row(
                                modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp))
                                    .background(LuoThemeColor(Color(0xFF1B2634))).padding(10.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(entry.file.name.substringAfter('-', entry.file.name), color = Color.White, fontSize = 12.sp, maxLines = 1)
                                    Text(entry.displayTime, color = LuoThemeColor(Color(0xFF9BA8B8)), fontSize = 11.sp)
                                }
                                TextButton(onClick = { onRestore(entry) }) { Text("Restore", color = LuoThemeColor(Color(0xFF8FC7FF))) }
                            }
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = onDismissHistory) { Text("Close", color = LuoThemeColor(Color(0xFF8FC7FF))) } }
        )
    }

    if (errorMessage != null) {
        AlertDialog(
            onDismissRequest = onDismissError,
            containerColor = LuoThemeColor(Color(0xFF111722)),
            title = { Text("Luo Word", color = Color.White) },
            text = { Text(errorMessage, color = LuoThemeColor(Color(0xFFD5DEE8))) },
            confirmButton = { TextButton(onClick = onDismissError) { Text("OK", color = LuoThemeColor(Color(0xFF8FC7FF))) } }
        )
    }
}

@Composable
private fun LuoWordEmptyState(onOpen: () -> Unit, onScan: () -> Unit, onOcr: () -> Unit) {
    Column(modifier = Modifier.fillMaxSize(), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
        Box(
            modifier = Modifier.size(86.dp).clip(RoundedCornerShape(28.dp))
                .background(LuoThemeColor(Color(0xFF151D28)))
                .border(1.dp, LuoThemeColor(Color(0xFF53667C)), RoundedCornerShape(28.dp)),
            contentAlignment = Alignment.Center
        ) {
            Icon(Icons.Rounded.Description, contentDescription = null, tint = LuoThemeColor(Color(0xFF8FC7FF)), modifier = Modifier.size(43.dp))
        }
        Spacer(Modifier.height(18.dp))
        Text("Your document workspace", color = Color.White, fontSize = 19.sp, fontWeight = FontWeight.Bold)
        Text(
            "Open a PDF, Word file, spreadsheet, presentation, image or supported attachment.",
            color = LuoThemeColor(Color(0xFF9BA8B8)),
            fontSize = 13.sp,
            lineHeight = 19.sp
        )
        Spacer(Modifier.height(20.dp))
        Button(onClick = onOpen, colors = ButtonDefaults.buttonColors(containerColor = LuoThemeColor(Color(0xFF315F91)), contentColor = Color.White)) {
            Icon(Icons.Rounded.FolderOpen, contentDescription = null)
            Text("  Open document")
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = onScan, colors = ButtonDefaults.outlinedButtonColors(contentColor = LuoThemeColor(Color(0xFFDCEBFA)))) {
                Icon(Icons.Rounded.DocumentScanner, contentDescription = null, modifier = Modifier.size(17.dp))
                Text(" Scan")
            }
            OutlinedButton(onClick = onOcr, colors = ButtonDefaults.outlinedButtonColors(contentColor = LuoThemeColor(Color(0xFFDCEBFA)))) {
                Text(" OCR")
            }
        }
    }
}

@Composable
private fun LuoWordTag(label: String) {
    Text(
        label,
        modifier = Modifier.clip(CircleShape).background(LuoThemeColor(Color(0xFF172333)))
            .border(1.dp, LuoThemeColor(Color(0xFF40536B)), CircleShape).padding(horizontal = 10.dp, vertical = 5.dp),
        color = LuoThemeColor(Color(0xFFC9DDF2)),
        fontSize = 10.sp,
        fontWeight = FontWeight.Medium
    )
}

@Composable
private fun LuoWordToolButton(
    label: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    onClick: () -> Unit,
    disabled: Boolean,
    primary: Boolean = false
) {
    OutlinedButton(
        onClick = onClick,
        enabled = !disabled,
        shape = RoundedCornerShape(13.dp),
        border = androidx.compose.foundation.BorderStroke(1.dp, if (primary) LuoThemeColor(Color(0xFF5E91C5)) else LuoThemeColor(Color(0xFF3A485B))),
        colors = ButtonDefaults.outlinedButtonColors(
            containerColor = if (primary) LuoThemeColor(Color(0xFF244B73)) else LuoThemeColor(Color(0xFF111923)),
            contentColor = LuoThemeColor(Color(0xFFE1ECF8)),
            disabledContentColor = LuoThemeColor(Color(0xFF667384))
        ),
        contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 10.dp, vertical = 7.dp)
    ) {
        Icon(icon, contentDescription = null, modifier = Modifier.size(15.dp))
        Text(" " + label, fontSize = 11.sp)
    }
}
