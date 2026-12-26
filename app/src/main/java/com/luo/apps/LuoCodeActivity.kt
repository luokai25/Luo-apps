package com.luo.apps

import android.content.Context
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.compose.setContent
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.OffsetMapping
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.input.TransformedText
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.documentfile.provider.DocumentFile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.Job
import org.json.JSONObject
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.nio.charset.StandardCharsets
import java.util.Locale

private val CodeBg get() = LuoPalette.background
private val CodePanel get() = LuoPalette.surface
private val CodePanel2 get() = LuoPalette.surfaceRaised
private val CodeText get() = LuoPalette.text
private val CodeMuted get() = LuoPalette.muted
private val CodeBlue get() = LuoThemeColor(Color(0xFF82B8FF))
private val CodeGreen get() = LuoThemeColor(Color(0xFF9ED7B0))
private val CodePurple get() = LuoThemeColor(Color(0xFFC6A7FF))
private val CodeOrange get() = LuoThemeColor(Color(0xFFFFC58A))
private const val CODE_MAX_FILE_BYTES = 1_500_000L
private const val LUO_MODULE_BUILD_GUIDANCE = """
You are Claude Code working inside Luo Code in Luo Apps. When the user's task is to create a standalone app intended to appear inside the Luo Apps launcher, build a Luo App Module in this selected project folder.
A valid module must contain a root file named luo.app.json with JSON fields: id (2–40 lowercase letters/numbers/hyphens, starts with a letter or number), name (1–40 printable characters), version (semantic version such as 1.0.0), entry (exactly index.html), description (optional), icon (optional local PNG/JPG/WebP path such as icon.png), and permissions (an empty array).
Create a distinctive square 512x512 icon.png for the module when practical and reference it with the manifest icon field. Keep the icon inside the project folder; do not use remote images.
Create a polished responsive offline-first web app using index.html, styles.css, app.js and local assets only. Do not use remote CDNs, external scripts, external fonts, network APIs, iframes, service workers, eval, or native Android bridges. The runtime blocks network access and grants no device permissions. Keep the app self-contained, accessible, touch-friendly and optimized for phone screens. Never add secrets, signing keys, .env files, or credentials.
Do not create luo.app.json for ordinary code-editing tasks unless the user explicitly asks to create a launcher app. After implementation, explain that the user must review and apply the changed files, then use "Publish project as Luo App" to install it.
"""

private data class CodeTab(
    val uri: Uri,
    val name: String,
    val text: String,
    val dirty: Boolean = false,
    val undo: List<String> = emptyList(),
    val redo: List<String> = emptyList()
)

private data class CodeEntry(val file: DocumentFile, val name: String, val directory: Boolean, val size: Long)

private val codeExtensions = setOf(
    "kt", "kts", "java", "py", "js", "mjs", "ts", "tsx", "jsx", "json", "xml",
    "html", "htm", "css", "scss", "sql", "sh", "bash", "md", "txt", "yaml",
    "yml", "toml", "ini", "properties", "gradle", "c", "h", "cpp", "hpp",
    "cs", "go", "rs", "rb", "php", "swift", "dart", "lua", "r"
)

class LuoCodeActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            MaterialTheme(colorScheme = darkColorScheme(
                background = CodeBg, surface = CodePanel, primary = LuoPalette.silverHighlight,
                onBackground = CodeText, onSurface = CodeText
            )) { LuoGlassBackdrop { LuoCodeScreen(onClose = ::finish) } }
        }
    }
}

@Composable
private fun LuoCodeScreen(onClose: () -> Unit) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val scope = rememberCoroutineScope()
    val prefs = remember { context.getSharedPreferences("luo_code_workspace", Context.MODE_PRIVATE) }
    var rootUri by remember { mutableStateOf(prefs.getString("project_tree_uri", null)) }
    var rootFolder by remember { mutableStateOf(rootUri?.let { DocumentFile.fromTreeUri(context, Uri.parse(it)) }) }
    var currentFolder by remember { mutableStateOf(rootFolder) }
    var entries by remember { mutableStateOf<List<CodeEntry>>(emptyList()) }
    var tabs by remember { mutableStateOf<List<CodeTab>>(emptyList()) }
    var activeUri by remember { mutableStateOf<Uri?>(null) }
    var busy by remember { mutableStateOf(false) }
    var notice by remember { mutableStateOf<String?>(null) }
    var createDialog by remember { mutableStateOf(false) }
    var folderMode by remember { mutableStateOf(false) }
    var newName by remember { mutableStateOf("") }
    var renameEntry by remember { mutableStateOf<CodeEntry?>(null) }
    var renameText by remember { mutableStateOf("") }
    var deleteEntry by remember { mutableStateOf<CodeEntry?>(null) }
    var searchVisible by remember { mutableStateOf(false) }
    var searchText by remember { mutableStateOf("") }
    var searchCursor by remember { mutableIntStateOf(0) }
    var consoleVisible by remember { mutableStateOf(false) }
    var consoleOutput by remember { mutableStateOf("Luo Code console ready.") }
    var runDialog by remember { mutableStateOf(false) }
    var commandDialog by remember { mutableStateOf(false) }
    var commandInput by remember { mutableStateOf("/claude") }
    var agentSetupDialog by remember { mutableStateOf(false) }
    var agentHostUrl by remember { mutableStateOf("") }
    var agentHostToken by remember { mutableStateOf("") }
    var agentApiKey by remember { mutableStateOf("") }
    var agentTesting by remember { mutableStateOf(false) }
    var agentStatus by remember { mutableStateOf("No Agent Host configured.") }
    var pendingClaudePrompt by remember { mutableStateOf("") }
    var agentSessionId by remember { mutableStateOf<String?>(null) }
    var agentSessionDialog by remember { mutableStateOf(false) }
    var agentSessionInput by remember { mutableStateOf("") }
    var agentSessionBusy by remember { mutableStateOf(false) }
    var agentPermissionId by remember { mutableStateOf<String?>(null) }
    var agentPermissionSummary by remember { mutableStateOf("") }
    var agentChangesSummary by remember { mutableStateOf("") }
    var agentDiffDialog by remember { mutableStateOf(false) }
    var agentDiffPath by remember { mutableStateOf("") }
    var agentDiffPreview by remember { mutableStateOf("") }
    var agentDiffLoading by remember { mutableStateOf(false) }
    var agentApplyConfirm by remember { mutableStateOf(false) }
    var modulePublishConfirm by remember { mutableStateOf(false) }
    var moduleRollbackConfirm by remember { mutableStateOf(false) }
    var modulePreviewLoading by remember { mutableStateOf(false) }
    var modulePreview by remember { mutableStateOf<LuoAppModuleInstallPreview?>(null) }
    var modulePublishing by remember { mutableStateOf(false) }
    var modulePublishStatus by remember { mutableStateOf("") }
    val agentChanges = remember { mutableStateListOf<LuoAgentChange>() }
    val agentReviewedPaths = remember { mutableStateListOf<String>() }
    val agentSessionMessages = remember { mutableStateListOf<String>() }
    var agentStreamJob by remember { mutableStateOf<Job?>(null) }

    val folderPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) {
            runCatching {
                context.contentResolver.takePersistableUriPermission(
                    uri,
                    android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION or android.content.Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                )
            }
            rootUri = uri.toString()
            rootFolder = DocumentFile.fromTreeUri(context, uri)
            currentFolder = rootFolder
            prefs.edit().putString("project_tree_uri", uri.toString()).apply()
        }
    }

    val active = tabs.firstOrNull { it.uri == activeUri }
    var editorValue by remember(active?.uri) { mutableStateOf(TextFieldValue(active?.text.orEmpty())) }
    LaunchedEffect(active?.uri, active?.text) {
        if (active != null && editorValue.text != active.text) editorValue = TextFieldValue(active.text)
    }

    suspend fun reload(folder: DocumentFile?) {
        if (folder == null) { entries = emptyList(); return }
        busy = true
        val result = withContext(Dispatchers.IO) {
            runCatching {
                folder.listFiles().take(1200).map {
                    CodeEntry(it, it.name ?: "Unnamed", it.isDirectory, it.length())
                }.sortedWith(compareBy<CodeEntry> { !it.directory }.thenBy { it.name.lowercase(Locale.ROOT) })
            }
        }
        result.onSuccess { entries = it }.onFailure { notice = it.message ?: "Could not read this folder." }
        busy = false
    }

    fun addAgentMessage(message: String) {
        if (agentSessionMessages.size >= 60) agentSessionMessages.removeAt(0)
        agentSessionMessages.add(message)
    }

    fun handleAgentEvent(type: String, data: JSONObject) {
        when (type) {
            "session_ready" -> addAgentMessage("Connected to Claude Code " + data.optString("claudeCodeVersion"))
            "turn_started" -> {
                agentSessionBusy = true
                addAgentMessage("Claude started a " + data.optString("mode", "plan") + " turn.")
            }
            "assistant_text" -> data.optString("text").takeIf { it.isNotBlank() }?.let(::addAgentMessage)
            "tool_started" -> addAgentMessage("Tool: " + data.optString("name"))
            "permission_request" -> {
                agentPermissionId = data.optString("requestId").takeIf { it.isNotBlank() }
                agentPermissionSummary = data.optString("toolName") + "\n" + (data.optJSONObject("input")?.toString(2) ?: "{}")
            }
            "turn_result" -> {
                val cost = data.optDouble("totalCostUsd", Double.NaN)
                addAgentMessage(if (cost.isNaN()) "Claude finished this turn." else "Turn finished. Estimated cost: $" + String.format(Locale.US, "%.4f", cost))
            }
            "turn_finished" -> agentSessionBusy = false
            "turn_error" -> {
                agentSessionBusy = false
                addAgentMessage("Agent error: " + data.optString("message"))
            }
        }
    }

    fun startAgentSession() {
        val folder = rootFolder
        if (folder == null) {
            agentStatus = "Choose a project folder in Luo Code before starting a session."
            return
        }
        if (agentTesting) return
        agentTesting = true
        agentStatus = "Syncing project files and starting an isolated Claude worker…"
        scope.launch {
            try {
                val config = withContext(Dispatchers.IO) { LuoAgentSecrets.load(context) }
                    ?: throw IllegalStateException("Save the Agent Host settings first.")
                val files = LuoAgentProjectSync.collect(context, folder)
                val userTask = pendingClaudePrompt.ifBlank {
                    "Inspect this project and propose a clear implementation plan. Do not make edits until I approve execution."
                }
                val prompt = LUO_MODULE_BUILD_GUIDANCE + "\n\nUSER TASK:\n" + userTask
                val session = LuoAgentClient.createSession(config, files, prompt).getOrThrow()
                agentSessionId = session.id
                agentSessionMessages.clear()
                agentPermissionId = null
                agentChangesSummary = ""
                agentChanges.clear()
                agentReviewedPaths.clear()
                addAgentMessage("Synced " + files.size + " project files. Claude is preparing the plan.")
                agentSessionDialog = true
                agentSetupDialog = false
                agentSessionBusy = true
                agentStreamJob?.cancel()
                agentStreamJob = scope.launch {
                    runCatching {
                        LuoAgentClient.streamEvents(config, session.id, 0) { type, data ->
                            scope.launch { handleAgentEvent(type, data) }
                        }
                    }.onFailure { error ->
                        scope.launch {
                            agentSessionBusy = false
                            addAgentMessage("Event stream disconnected: " + (error.message ?: "network error"))
                        }
                    }
                }
                agentStatus = "Claude session started."
            } catch (error: Exception) {
                agentStatus = "Could not start Claude: " + (error.message ?: "unknown error")
            } finally {
                agentTesting = false
            }
        }
    }

    fun sendAgentPrompt(mode: String) {
        val id = agentSessionId ?: return
        val prompt = agentSessionInput.trim()
        if (prompt.isEmpty() || agentSessionBusy) return
        agentSessionInput = ""
        addAgentMessage("You: " + prompt)
        agentSessionBusy = true
        scope.launch {
            val config = withContext(Dispatchers.IO) { LuoAgentSecrets.load(context) }
            val result = config?.let { LuoAgentClient.sendMessage(it, id, prompt, mode) }
            if (result?.isFailure != false) {
                agentSessionBusy = false
                addAgentMessage("Could not send message: " + (result?.exceptionOrNull()?.message ?: "Agent settings unavailable"))
            }
        }
    }

    fun resolveAgentPermission(allow: Boolean) {
        val id = agentSessionId ?: return
        val requestId = agentPermissionId ?: return
        agentPermissionId = null
        scope.launch {
            val config = withContext(Dispatchers.IO) { LuoAgentSecrets.load(context) }
            val result = config?.let { LuoAgentClient.resolvePermission(it, id, requestId, allow) }
            if (result?.isFailure != false) addAgentMessage("Permission decision failed: " + (result?.exceptionOrNull()?.message ?: "settings unavailable"))
            else addAgentMessage(if (allow) "Approved this tool request once." else "Denied this tool request.")
        }
    }

    fun cancelAgentTurn() {
        val id = agentSessionId ?: return
        scope.launch {
            val config = withContext(Dispatchers.IO) { LuoAgentSecrets.load(context) }
            config?.let { LuoAgentClient.cancel(it, id) }
            agentSessionBusy = false
        }
    }

    fun refreshAgentChanges() {
        val id = agentSessionId ?: return
        scope.launch {
            val config = withContext(Dispatchers.IO) { LuoAgentSecrets.load(context) }
            val result = config?.let { LuoAgentClient.getChanges(it, id) }
            val loaded = result?.getOrNull()
            if (loaded != null) {
                agentChanges.clear()
                agentChanges.addAll(loaded)
                agentReviewedPaths.clear()
                agentDiffDialog = false
                agentDiffPreview = ""
                agentChangesSummary = if (loaded.isEmpty()) "No project changes yet." else "${loaded.size} file change(s) ready for review."
            } else {
                agentChangesSummary = "Could not load changes: " + (result?.exceptionOrNull()?.message ?: "settings unavailable")
            }
        }
    }

    fun previewAgentChange(change: LuoAgentChange) {
        val id = agentSessionId ?: return
        val folder = rootFolder ?: return
        agentDiffPath = change.path
        agentDiffPreview = ""
        agentDiffDialog = true
        agentDiffLoading = true
        scope.launch {
            try {
                val config = withContext(Dispatchers.IO) { LuoAgentSecrets.load(context) }
                    ?: throw IllegalStateException("Agent Host settings unavailable.")
                require(change.status in setOf("added", "modified", "deleted")) { "Unknown change type." }
                val parts = change.path.split("/")
                require(parts.isNotEmpty() && parts.none { it.isBlank() || it == "." || it == ".." || it.contains("\\") }) {
                    "Unsafe project path."
                }
                var localFile: DocumentFile? = folder
                for (part in parts) localFile = localFile?.findFile(part)
                val localBytes = if (change.status == "added") null else {
                    val file = localFile?.takeIf { it.isFile }
                        ?: throw IllegalStateException("The original local file is missing.")
                    require(file.length() in 0L..5_000_000L) { "Local file exceeds the 5 MB safe review limit." }
                    context.contentResolver.openInputStream(file.uri)?.use { input ->
                        val output = ByteArrayOutputStream()
                        val buffer = ByteArray(8192)
                        var total = 0
                        while (true) {
                            val count = input.read(buffer)
                            if (count < 0) break
                            total += count
                            require(total <= 5_000_000) { "Local file exceeds the 5 MB safe review limit." }
                            output.write(buffer, 0, count)
                        }
                        output.toByteArray()
                    } ?: throw IllegalStateException("Could not read the local file.")
                }
                val remoteBytes = if (change.status == "deleted") null
                    else LuoAgentClient.readFile(config, id, change.path).getOrThrow().also {
                        require(it.size <= 5_000_000) { "Claude's output exceeds the 5 MB safe review limit." }
                        require(matchesAgentReviewedHash(it, change.currentHash)) {
                            "Claude's output changed after the file list was refreshed. Refresh the file list before reviewing."
                        }
                    }
                val localMatchesBase = if (localBytes == null) true
                    else matchesAgentReviewedHash(localBytes, change.baseHash)
                val oldText = localBytes?.let { String(it, StandardCharsets.UTF_8) }
                val newText = remoteBytes?.let { String(it, StandardCharsets.UTF_8) }
                val isBinary = localBytes?.contains(0.toByte()) == true || remoteBytes?.contains(0.toByte()) == true
                val localSize = localBytes?.size ?: 0
                val remoteSize = remoteBytes?.size ?: 0
                val staleWarning = if (!localMatchesBase) {
                    "⚠ Local file changed since Claude received the project. Applying this change will be skipped as a conflict.\n\n"
                } else ""
                agentDiffPreview = staleWarning + if (isBinary || localSize > 262144 || remoteSize > 262144) {
                    "Content diff is unavailable for this binary or large file.\n" +
                        "Status: ${change.status}\nLocal size: $localSize bytes\nClaude size: $remoteSize bytes\n" +
                        "The remote content hash was verified against the reviewed file list."
                } else {
                    LuoCodeDiff.preview(oldText, newText)
                }
                if (change.path !in agentReviewedPaths) agentReviewedPaths.add(change.path)
            } catch (error: Exception) {
                agentDiffPreview = "Preview unavailable: " + (error.message ?: "unknown error")
            } finally {
                agentDiffLoading = false
            }
        }
    }

    fun applyAgentChanges() {
        val id = agentSessionId ?: return
        val folder = rootFolder ?: return
        if (tabs.isNotEmpty()) {
            agentChangesSummary = "Close all editor tabs before applying changes. This prevents stale tabs from overwriting Claude's updates."
            return
        }
        if (agentChanges.isEmpty() || agentTesting) return
        agentTesting = true
        scope.launch {
            try {
                val config = withContext(Dispatchers.IO) { LuoAgentSecrets.load(context) }
                    ?: throw IllegalStateException("Agent Host settings unavailable.")
                val summary = LuoAgentProjectSync.applyChanges(context, folder, agentChanges.toList()) { path ->
                    LuoAgentClient.readFile(config, id, path).getOrThrow()
                }
                agentChangesSummary = buildString {
                    append("Applied ").append(summary.applied.size).append(" change(s).")
                    if (summary.conflicts.isNotEmpty()) {
                        append("\nSkipped/conflicted files:\n")
                        append(summary.conflicts.joinToString("\n"))
                    }
                }
                agentChanges.clear()
                reload(currentFolder)
            } catch (error: Exception) {
                agentChangesSummary = "Could not apply changes: " + (error.message ?: "unknown error")
            } finally {
                agentTesting = false
            }
        }
    }

    fun publishLuoModule() {
        val folder = rootFolder ?: return
        if (agentChanges.isNotEmpty()) {
            modulePublishStatus = "Apply all reviewed Claude changes to the project folder before publishing."
            return
        }
        if (modulePublishing) return
        modulePublishing = true
        scope.launch {
            try {
                val manifest = withContext(Dispatchers.IO) { LuoAppModuleStore.install(context, folder) }
                modulePublishStatus = "Published ${manifest.name} v${manifest.version}. It will appear in the Luo Apps launcher." +
                    if (LuoAppModuleStore.hasRollback(context, manifest.id)) " Previous version preserved for rollback." else ""
            } catch (error: Exception) {
                modulePublishStatus = "Publish failed: " + (error.message ?: "unknown error")
            } finally {
                modulePublishing = false
            }
        }
    }

    fun closeAgentSession() {
        val id = agentSessionId
        agentStreamJob?.cancel()
        agentStreamJob = null
        agentSessionDialog = false
        agentSessionBusy = false
        agentPermissionId = null
        agentSessionId = null
        if (id != null) scope.launch {
            val config = withContext(Dispatchers.IO) { LuoAgentSecrets.load(context) }
            if (config != null) {
                LuoAgentClient.cancel(config, id)
                LuoAgentClient.closeSession(config, id)
            }
        }
    }

    LaunchedEffect(rootUri, currentFolder?.uri) { reload(currentFolder) }

    suspend fun save(tab: CodeTab): Boolean = withContext(Dispatchers.IO) {
        runCatching {
            val bytes = tab.text.toByteArray(StandardCharsets.UTF_8)
            require(bytes.size <= CODE_MAX_FILE_BYTES) { "Editor file limit is 1.5 MB." }
            val stream = context.contentResolver.openOutputStream(tab.uri, "wt") ?: error("Storage provider refused the write.")
            stream.use { it.write(bytes); it.flush() }
        }.isSuccess
    }

    fun editText(value: String) {
        val uri = activeUri ?: return
        tabs = tabs.map { tab ->
            if (tab.uri != uri || tab.text == value) tab
            else tab.copy(text = value, dirty = true, undo = boundedCodeHistory(tab.undo + tab.text, value), redo = emptyList())
        }
    }

    LaunchedEffect(tabs.map { Triple(it.uri, it.text, it.dirty) }) {
        val pending = tabs.filter { it.dirty }
        if (pending.isEmpty()) return@LaunchedEffect
        delay(1300)
        val savedUris = pending.filter { save(it) }.map { it.uri }.toSet()
        tabs = tabs.map { if (it.uri in savedUris) it.copy(dirty = false) else it }
        if (savedUris.size != pending.size) notice = "Auto-save failed for one or more files. Unsaved tabs remain open."
    }

    fun openCodeFile(entry: CodeEntry) {
        val extension = entry.name.substringAfterLast('.', "").lowercase(Locale.ROOT)
        if (extension !in codeExtensions && entry.name.lowercase(Locale.ROOT) !in setOf("dockerfile", ".gitignore")) {
            notice = "This file type is not enabled for source editing."
            return
        }
        tabs.firstOrNull { it.uri == entry.file.uri }?.let { activeUri = it.uri; return }
        scope.launch {
            busy = true
            val loaded = withContext(Dispatchers.IO) {
                runCatching {
                    require(entry.size <= CODE_MAX_FILE_BYTES) { "File is larger than the 1.5 MB editor limit." }
                    context.contentResolver.openInputStream(entry.file.uri)?.use { readCodeText(it) } ?: error("Could not open file.")
                }
            }
            loaded.onSuccess {
                if (tabs.size >= 8) {
                    notice = "Close a tab before opening another. Luo Code keeps up to 8 tabs to protect memory."
                } else {
                    val tab = CodeTab(entry.file.uri, entry.name, it)
                    tabs = tabs + tab
                    activeUri = tab.uri
                }
            }.onFailure { notice = it.message ?: "Could not open file." }
            busy = false
        }
    }

    fun createItem() {
        val name = newName.trim()
        if (!validCodeName(name)) { notice = "Use a valid name with letters, numbers, dot, dash or underscore."; return }
        val folder = currentFolder ?: return
        scope.launch {
            val created = withContext(Dispatchers.IO) {
                runCatching {
                    require(folder.findFile(name) == null) { "An item with this name already exists." }
                    val result = if (folderMode) folder.createDirectory(name) else folder.createFile(codeMime(name), name)
                    result ?: error("Storage provider could not create this item.")
                }
            }
            created.onSuccess {
                if (!folderMode) openCodeFile(CodeEntry(it, name, false, 0L))
                reload(currentFolder)
            }.onFailure { notice = it.message ?: "Could not create item." }
            createDialog = false
            newName = ""
        }
    }

    fun renameItem() {
        val target = renameEntry ?: return
        val name = renameText.trim()
        if (!validCodeName(name)) { notice = "Invalid file or folder name."; return }
        scope.launch {
            val ok = withContext(Dispatchers.IO) { runCatching { target.file.renameTo(name) }.getOrDefault(false) }
            if (ok) {
                tabs = tabs.filterNot { it.uri == target.file.uri }
                if (activeUri == target.file.uri) activeUri = null
                reload(currentFolder)
            } else notice = "The storage provider rejected the rename."
            renameEntry = null
        }
    }

    fun deleteItem() {
        val target = deleteEntry ?: return
        scope.launch {
            val ok = withContext(Dispatchers.IO) { runCatching { target.file.delete() }.getOrDefault(false) }
            if (ok) {
                tabs = tabs.filterNot { it.uri == target.file.uri }
                if (activeUri == target.file.uri) activeUri = null
                reload(currentFolder)
            } else notice = "Could not delete this item."
            deleteEntry = null
        }
    }

    Column(Modifier.fillMaxSize().background(Color.Transparent).padding(horizontal = 14.dp, vertical = 10.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            CodeIconButton(Icons.Rounded.ArrowBack, "Back", onClose)
            Column(Modifier.weight(1f).padding(start = 11.dp)) {
                Text("LUO CODE", color = CodeText, fontSize = 13.sp, fontWeight = FontWeight.Bold, letterSpacing = 2.sp)
                Text("Mobile development workspace", color = CodeMuted, fontSize = 10.sp)
            }
            CodeIconButton(Icons.Rounded.FolderOpen, "Open project", { folderPicker.launch(null) })
            Spacer(Modifier.width(6.dp))
            CodeIconButton(Icons.Rounded.PlayArrow, "Run JavaScript", { runDialog = true })
        }

        Spacer(Modifier.height(12.dp))
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(7.dp)) {
            CodeChip("New file", Icons.Rounded.NoteAdd) { folderMode = false; createDialog = true }
            CodeChip("New folder", Icons.Rounded.CreateNewFolder) { folderMode = true; createDialog = true }
            CodeChip("Find", Icons.Rounded.Search) { searchVisible = !searchVisible }
            CodeChip("Console", Icons.Rounded.Terminal) { consoleVisible = !consoleVisible }
            CodeChip("/claude", Icons.Rounded.AutoAwesome) { commandInput = "/claude"; commandDialog = true }
            CodeChip("Save", Icons.Rounded.Save) {
                val tab = tabs.firstOrNull { it.uri == activeUri }
                if (tab == null) notice = "Open a source file first."
                else scope.launch {
                    if (save(tab)) {
                        tabs = tabs.map { if (it.uri == tab.uri) it.copy(dirty = false) else it }
                        notice = "Saved " + tab.name
                    } else notice = "Save failed. Check folder permission and available storage."
                }
            }
        }

        if (searchVisible && active != null) {
            Spacer(Modifier.height(7.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(searchText, { searchText = it; searchCursor = 0 }, Modifier.weight(1f), singleLine = true, placeholder = { Text("Find in this file") }, colors = codeColors())
                TextButton(onClick = {
                    val matches = findCodeMatches(editorValue.text, searchText)
                    if (matches.isNotEmpty()) {
                        searchCursor = (searchCursor - 1).mod(matches.size)
                        editorValue = editorValue.copy(selection = androidx.compose.ui.text.TextRange(matches[searchCursor], matches[searchCursor] + searchText.length))
                    }
                }) { Text("Prev") }
                TextButton(onClick = {
                    val matches = findCodeMatches(editorValue.text, searchText)
                    if (matches.isNotEmpty()) {
                        searchCursor = (searchCursor + 1).mod(matches.size)
                        editorValue = editorValue.copy(selection = androidx.compose.ui.text.TextRange(matches[searchCursor], matches[searchCursor] + searchText.length))
                    }
                }) { Text("Next") }
            }
        }

        if (tabs.isNotEmpty()) {
            Spacer(Modifier.height(8.dp))
            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                tabs.forEach { tab ->
                    Surface(
                        shape = RoundedCornerShape(11.dp),
                        color = if (tab.uri == activeUri) CodePanel2 else CodePanel,
                        border = if (tab.uri == activeUri) BorderStroke(1.dp, LuoThemeColor(Color(0x6682B8FF))) else null,
                        modifier = Modifier.clickable { activeUri = tab.uri }
                    ) {
                        Row(Modifier.padding(horizontal = 10.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text(tab.name + if (tab.dirty) " •" else "", color = CodeText, fontSize = 11.sp)
                            Spacer(Modifier.width(6.dp))
                            Icon(Icons.Rounded.Close, "Close tab", tint = CodeMuted, modifier = Modifier.size(14.dp).clickable {
                                scope.launch {
                                    val latest = tabs.firstOrNull { it.uri == tab.uri }
                                    val canClose = latest == null || !latest.dirty || save(latest)
                                    if (canClose) {
                                        tabs = tabs.filterNot { it.uri == tab.uri }
                                        if (activeUri == tab.uri) activeUri = tabs.lastOrNull()?.uri
                                    } else notice = "Could not save " + tab.name + ". The tab was kept open."
                                }
                            })
                        }
                    }
                }
            }
        }

        Spacer(Modifier.height(9.dp))
        if (active != null) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(active.name, color = CodeText, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                Text(if (active.dirty) "Unsaved" else "Saved", color = if (active.dirty) CodeOrange else CodeGreen, fontSize = 10.sp)
                TextButton(enabled = active.undo.isNotEmpty(), onClick = {
                    val tab = tabs.firstOrNull { it.uri == activeUri } ?: return@TextButton
                    val previous = tab.undo.last()
                    tabs = tabs.map { if (it.uri == tab.uri) it.copy(text = previous, dirty = true, undo = it.undo.dropLast(1), redo = boundedCodeHistory(it.redo + it.text, previous)) else it }
                    editorValue = TextFieldValue(previous)
                }) { Text("Undo") }
                TextButton(enabled = active.redo.isNotEmpty(), onClick = {
                    val tab = tabs.firstOrNull { it.uri == activeUri } ?: return@TextButton
                    val next = tab.redo.last()
                    tabs = tabs.map { if (it.uri == tab.uri) it.copy(text = next, dirty = true, redo = it.redo.dropLast(1), undo = boundedCodeHistory(it.undo + it.text, next)) else it }
                    editorValue = TextFieldValue(next)
                }) { Text("Redo") }
            }
            Surface(Modifier.weight(1f).fillMaxWidth(), color = LuoThemeColor(Color(0xFF0C1017)), shape = RoundedCornerShape(17.dp), border = BorderStroke(1.dp, LuoThemeColor(Color(0x22384C67)))) {
                Row(Modifier.fillMaxSize().padding(top = 9.dp, bottom = 9.dp)) {
                    val lineCount = editorValue.text.count { it == '\n' } + 1
                    Text((1..lineCount).joinToString("\n"), color = LuoThemeColor(Color(0xFF586579)), fontFamily = FontFamily.Monospace, fontSize = 12.sp, lineHeight = 20.sp, textAlign = androidx.compose.ui.text.style.TextAlign.End, modifier = Modifier.width(39.dp).padding(end = 9.dp, top = 4.dp))
                    BasicTextField(
                        value = editorValue,
                        onValueChange = { editorValue = it; editText(it.text) },
                        modifier = Modifier.weight(1f).fillMaxHeight().padding(end = 9.dp),
                        textStyle = TextStyle(color = CodeText, fontFamily = FontFamily.Monospace, fontSize = 12.sp, lineHeight = 20.sp),
                        cursorBrush = Brush.verticalGradient(listOf(CodeBlue, CodeBlue)),
                        keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.None, autoCorrect = false),
                        visualTransformation = remember(active.name) {
                            VisualTransformation { source -> TransformedText(codeHighlight(source, active.name), OffsetMapping.Identity) }
                        }
                    )
                }
            }
        } else {
            Surface(Modifier.weight(1f).fillMaxWidth(), color = CodePanel, shape = RoundedCornerShape(19.dp)) {
                Column(Modifier.fillMaxSize().padding(16.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Rounded.Code, null, tint = CodeBlue, modifier = Modifier.size(23.dp))
                        Spacer(Modifier.width(9.dp))
                        Text("PROJECT EXPLORER", color = CodeText, fontSize = 11.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.3.sp)
                        Spacer(Modifier.weight(1f))
                        if (busy) CircularProgressIndicator(Modifier.size(17.dp), strokeWidth = 2.dp)
                    }
                    Spacer(Modifier.height(10.dp))
                    if (rootFolder == null) {
                        Text("Choose a project folder to begin. Luo Code only accesses the folder you select; it does not scan your storage.", color = CodeMuted, fontSize = 13.sp, lineHeight = 20.sp)
                        Spacer(Modifier.height(14.dp))
                        Button(onClick = { folderPicker.launch(null) }, colors = ButtonDefaults.buttonColors(containerColor = CodeBlue, contentColor = CodeBg)) { Text("Open project") }
                    } else {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            TextButton(onClick = { currentFolder = currentFolder?.parentFile ?: rootFolder }, enabled = currentFolder?.uri != rootFolder?.uri) {
                                Icon(Icons.Rounded.ArrowUpward, null); Text("Up")
                            }
                            Text(currentFolder?.name ?: "Project", color = CodeMuted, fontSize = 11.sp, maxLines = 1)
                            Spacer(Modifier.weight(1f))
                            Text(entries.size.toString() + " items", color = CodeMuted, fontSize = 10.sp)
                        }
                        LazyColumn(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                            items(entries, key = { it.file.uri.toString() }) { entry ->
                                var menu by remember(entry.file.uri) { mutableStateOf(false) }
                                Row(
                                    Modifier.fillMaxWidth().background(CodePanel2, RoundedCornerShape(11.dp))
                                        .clickable { if (entry.directory) { currentFolder = entry.file } else openCodeFile(entry) }
                                        .padding(start = 10.dp, end = 3.dp, top = 8.dp, bottom = 8.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Icon(if (entry.directory) Icons.Rounded.Folder else Icons.Rounded.InsertDriveFile, null, tint = if (entry.directory) CodeBlue else CodeMuted, modifier = Modifier.size(19.dp))
                                    Column(Modifier.weight(1f).padding(start = 9.dp)) {
                                        Text(entry.name, color = CodeText, fontSize = 12.sp, maxLines = 1)
                                        Text(if (entry.directory) "Folder" else codeFileSize(entry.size), color = CodeMuted, fontSize = 10.sp)
                                    }
                                    Box {
                                        IconButton(onClick = { menu = true }) { Icon(Icons.Rounded.MoreVert, "File options", tint = CodeMuted) }
                                        DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                                            DropdownMenuItem(text = { Text("Open") }, onClick = { menu = false; if (entry.directory) currentFolder = entry.file else openCodeFile(entry) })
                                            DropdownMenuItem(text = { Text("Rename") }, onClick = { menu = false; renameEntry = entry; renameText = entry.name })
                                            DropdownMenuItem(text = { Text("Delete") }, onClick = { menu = false; deleteEntry = entry })
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        if (consoleVisible) {
            Spacer(Modifier.height(8.dp))
            Surface(Modifier.fillMaxWidth().heightIn(min = 75.dp, max = 160.dp), color = LuoThemeColor(Color(0xFF10151E)), shape = RoundedCornerShape(13.dp)) {
                Column(Modifier.padding(11.dp)) {
                    Text("OUTPUT", color = CodeBlue, fontSize = 10.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.3.sp)
                    Spacer(Modifier.height(5.dp))
                    Text(consoleOutput, color = CodeMuted, fontFamily = FontFamily.Monospace, fontSize = 11.sp, lineHeight = 16.sp)
                }
            }
        }
    }

    if (createDialog) AlertDialog(
        onDismissRequest = { createDialog = false },
        title = { Text(if (folderMode) "New folder" else "New source file") },
        text = { OutlinedTextField(newName, { newName = it.take(80) }, singleLine = true, placeholder = { Text(if (folderMode) "src" else "Main.kt") }, colors = codeColors()) },
        confirmButton = { TextButton(onClick = ::createItem) { Text("Create") } },
        dismissButton = { TextButton(onClick = { createDialog = false }) { Text("Cancel") } }
    )
    if (renameEntry != null) AlertDialog(
        onDismissRequest = { renameEntry = null },
        title = { Text("Rename item") },
        text = { OutlinedTextField(renameText, { renameText = it.take(80) }, singleLine = true, colors = codeColors()) },
        confirmButton = { TextButton(onClick = ::renameItem) { Text("Rename") } },
        dismissButton = { TextButton(onClick = { renameEntry = null }) { Text("Cancel") } }
    )
    if (deleteEntry != null) AlertDialog(
        onDismissRequest = { deleteEntry = null },
        title = { Text("Delete " + (deleteEntry?.name ?: "item") + "?") },
        text = { Text("The selected storage provider may permanently delete this item. This cannot always be undone.") },
        confirmButton = { TextButton(onClick = ::deleteItem) { Text("Delete", color = LuoThemeColor(Color(0xFFFF9292))) } },
        dismissButton = { TextButton(onClick = { deleteEntry = null }) { Text("Cancel") } }
    )
    if (commandDialog) AlertDialog(
        onDismissRequest = { commandDialog = false },
        title = { Text("Luo Code command") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Run a supported slash command for this project.", color = CodeMuted, fontSize = 12.sp)
                OutlinedTextField(
                    value = commandInput,
                    onValueChange = { commandInput = it.take(500) },
                    singleLine = true,
                    placeholder = { Text("/claude build a weather app") },
                    colors = codeColors()
                )
            }
        },
        confirmButton = {
            TextButton(onClick = {
                val prompt = parseClaudeCommand(commandInput)
                commandDialog = false
                if (prompt != null) {
                    pendingClaudePrompt = prompt
                    LuoAgentSecrets.load(context)?.let {
                        agentHostUrl = it.baseUrl
                        agentHostToken = it.hostToken
                        agentApiKey = it.apiKey
                    }
                    agentSetupDialog = true
                } else notice = "Unknown command. /claude is the first supported agent command."
            }) { Text("Continue") }
        },
        dismissButton = { TextButton(onClick = { commandDialog = false }) { Text("Cancel") } }
    )
    if (agentSetupDialog) AlertDialog(
        onDismissRequest = { if (!agentTesting) agentSetupDialog = false },
        title = { Text("Connect Claude Code") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(9.dp)) {
                Text("Connect Luo Code to your dedicated Linux Agent Host.", color = CodeMuted, fontSize = 12.sp)
                OutlinedTextField(
                    value = agentHostUrl,
                    onValueChange = { agentHostUrl = it.take(300) },
                    label = { Text("Agent Host HTTPS URL") },
                    placeholder = { Text("https://agent.example.com") },
                    singleLine = true,
                    colors = codeColors()
                )
                OutlinedTextField(
                    value = agentHostToken,
                    onValueChange = { agentHostToken = it.take(512) },
                    label = { Text("Luo Agent Host token") },
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    colors = codeColors()
                )
                OutlinedTextField(
                    value = agentApiKey,
                    onValueChange = { agentApiKey = it.take(512) },
                    label = { Text("Your Anthropic API key") },
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    colors = codeColors()
                )
                if (pendingClaudePrompt.isNotBlank()) {
                    Text("First task: " + pendingClaudePrompt.take(180), color = CodeBlue, fontSize = 12.sp)
                }
                Text("Credentials are encrypted with Android Keystore. The connection test sends no API key.", color = CodeMuted, fontSize = 11.sp)
                Text(agentStatus, color = if (agentStatus.startsWith("Host reachable")) CodeGreen else CodeMuted, fontSize = 11.sp)
                if (agentStatus.startsWith("Host reachable")) {
                    Button(
                        enabled = !agentTesting && rootFolder != null,
                        onClick = { startAgentSession() },
                        modifier = Modifier.fillMaxWidth()
                    ) { Text(if (rootFolder == null) "Choose project folder first" else "Start Claude session") }
                }
            }
        },
        confirmButton = {
            Button(
                enabled = !agentTesting,
                onClick = {
                    agentTesting = true
                    agentStatus = "Saving credentials and testing the host…"
                    scope.launch {
                        val saved = withContext(Dispatchers.IO) {
                            LuoAgentSecrets.save(context, agentHostUrl, agentHostToken, agentApiKey)
                        }
                        if (!saved) {
                            agentTesting = false
                            agentStatus = "Could not save credentials. Check the HTTPS URL, host token and API key."
                            return@launch
                        }
                        val config = withContext(Dispatchers.IO) { LuoAgentSecrets.load(context) }
                        val result = config?.let { LuoAgentClient.testConnection(it) }
                        agentTesting = false
                        agentStatus = if (result?.isSuccess == true) {
                            "Host reachable. Select a project folder, then start a Claude session."
                        } else {
                            "Connection failed: " + (result?.exceptionOrNull()?.message ?: "Could not load saved settings.")
                        }
                    }
                }
            ) { Text(if (agentTesting) "Testing…" else "Save & Test") }
        },
        dismissButton = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                TextButton(
                    enabled = !agentTesting,
                    onClick = {
                        scope.launch {
                            withContext(Dispatchers.IO) { LuoAgentSecrets.clear(context) }
                            agentHostUrl = ""
                            agentHostToken = ""
                            agentApiKey = ""
                            agentStatus = "Saved credentials cleared."
                        }
                    }
                ) { Text("Clear") }
                TextButton(enabled = !agentTesting, onClick = { agentSetupDialog = false }) { Text("Close") }
            }
        }
    )

    if (agentSessionDialog) AlertDialog(
        onDismissRequest = { closeAgentSession() },
        title = { Text("Claude Code session") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Session " + (agentSessionId?.take(8) ?: ""), color = CodeMuted, fontSize = 11.sp)
                LazyColumn(
                    modifier = Modifier.fillMaxWidth().heightIn(max = 230.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    items(agentSessionMessages) { message ->
                        Text(message, color = CodeText, fontSize = 12.sp)
                    }
                }
                if (agentPermissionId != null) {
                    Surface(color = CodePanel2, shape = RoundedCornerShape(12.dp), border = BorderStroke(1.dp, CodeBlue.copy(alpha = 0.35f))) {
                        Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text("Claude requests approval", color = CodeOrange, fontWeight = FontWeight.SemiBold, fontSize = 12.sp)
                            Text(agentPermissionSummary.take(1800), color = CodeMuted, fontSize = 11.sp)
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Button(onClick = { resolveAgentPermission(true) }) { Text("Allow once") }
                                TextButton(onClick = { resolveAgentPermission(false) }) { Text("Deny") }
                            }
                        }
                    }
                }
                if (agentChangesSummary.isNotBlank()) {
                    Text(agentChangesSummary.take(2500), color = CodeGreen, fontSize = 11.sp)
                }
                if (agentChanges.isNotEmpty()) {
                    LazyColumn(
                        modifier = Modifier.fillMaxWidth().heightIn(max = 150.dp),
                        verticalArrangement = Arrangement.spacedBy(5.dp)
                    ) {
                        items(agentChanges, key = { it.path }) { change ->
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(Modifier.weight(1f)) {
                                    Text(change.path, color = CodeText, fontSize = 10.sp, maxLines = 2)
                                    Text(change.status.uppercase(Locale.ROOT), color = CodeMuted, fontSize = 9.sp)
                                }
                                TextButton(
                                    enabled = !agentDiffLoading,
                                    onClick = { previewAgentChange(change) }
                                ) { Text("Review") }
                            }
                        }
                    }
                    val reviewedCount = agentReviewedPaths.distinct().size.coerceAtMost(agentChanges.size)
                    val allReviewed = agentChanges.isNotEmpty() && agentChanges.all { it.path in agentReviewedPaths }
                    Text(
                        "Reviewed $reviewedCount of ${agentChanges.size} changed files.",
                        color = if (allReviewed) CodeGreen else CodeOrange,
                        fontSize = 10.sp
                    )
                    Button(
                        enabled = !agentTesting && !agentSessionBusy && tabs.isEmpty() && allReviewed,
                        onClick = { agentApplyConfirm = true },
                        modifier = Modifier.fillMaxWidth()
                    ) { Text(if (allReviewed) "Apply reviewed changes" else "Review every file before applying") }
                    if (tabs.isNotEmpty()) Text("Close all editor tabs before applying.", color = CodeOrange, fontSize = 11.sp)
                }
                if (rootFolder != null) {
                    OutlinedButton(
                        enabled = !modulePublishing && !modulePreviewLoading && !agentSessionBusy && agentChanges.isEmpty(),
                        onClick = {
                            val folder = rootFolder
                            if (folder != null) scope.launch {
                                modulePreviewLoading = true
                                try {
                                    modulePreview = withContext(Dispatchers.IO) { LuoAppModuleStore.preview(context, folder) }
                                    modulePublishConfirm = true
                                } catch (error: Exception) {
                                    modulePublishStatus = "Cannot prepare app: " + (error.message ?: "unknown error")
                                } finally {
                                    modulePreviewLoading = false
                                }
                            }
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(when {
                            modulePublishing -> "Publishing…"
                            modulePreviewLoading -> "Checking package…"
                            else -> "Publish project as Luo App"
                        })
                    }
                    val preview = modulePreview
                    if (preview?.installed != null && LuoAppModuleStore.hasRollback(context, preview.candidate.id)) {
                        OutlinedButton(
                            enabled = !modulePublishing && !modulePreviewLoading,
                            onClick = { moduleRollbackConfirm = true },
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            val savedVersion = LuoAppModuleStore.previousVersion(context, preview.candidate.id)?.version
                            Text("Restore ${savedVersion?.let { "v$it" } ?: "previous"} version")
                        }
                    }
                    if (agentChanges.isNotEmpty()) Text("Apply the reviewed Claude files before publishing.", color = CodeOrange, fontSize = 11.sp)
                    if (modulePublishStatus.isNotBlank()) Text(modulePublishStatus, color = CodeGreen, fontSize = 11.sp)
                }
                OutlinedTextField(
                    value = agentSessionInput,
                    onValueChange = { agentSessionInput = it.take(20000) },
                    placeholder = { Text("Ask Claude to continue…") },
                    minLines = 2,
                    maxLines = 4,
                    colors = codeColors()
                )
            }
        },
        confirmButton = {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                TextButton(enabled = !agentSessionBusy, onClick = { sendAgentPrompt("plan") }) { Text("Plan") }
                Button(enabled = !agentSessionBusy, onClick = { sendAgentPrompt("execute") }) { Text("Run with edits") }
            }
        },
        dismissButton = {
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                TextButton(onClick = { cancelAgentTurn() }) { Text("Stop") }
                TextButton(onClick = { refreshAgentChanges() }) { Text("Files") }
                TextButton(onClick = { closeAgentSession() }) { Text("Close") }
            }
        }
    )

    if (agentDiffDialog) AlertDialog(
        onDismissRequest = { if (!agentDiffLoading) agentDiffDialog = false },
        title = { Text("Review changes · " + agentDiffPath.substringAfterLast('/')) },
        text = {
            Column(
                Modifier.fillMaxWidth().heightIn(max = 440.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(agentDiffPath, color = CodeMuted, fontSize = 10.sp)
                if (agentDiffLoading) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                        Text("Loading local and Claude versions…", color = CodeMuted, fontSize = 12.sp)
                    }
                } else {
                    Text(
                        agentDiffPreview,
                        color = CodeText,
                        fontSize = 10.sp,
                        fontFamily = FontFamily.Monospace
                    )
                }
            }
        },
        confirmButton = {
            TextButton(enabled = !agentDiffLoading, onClick = { agentDiffDialog = false }) { Text("Done") }
        }
    )

    if (modulePublishConfirm) AlertDialog(
        onDismissRequest = { modulePublishConfirm = false },
        title = {
            Text(if (modulePreview?.installed == null) "Install a new Luo App?" else "Update ${modulePreview?.candidate?.name}?")
        },
        text = {
            val preview = modulePreview
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (preview != null) {
                    Text("${preview.candidate.name}  •  ${preview.candidate.id}", color = CodeText)
                    Text(
                        if (preview.installed == null) "New installation: v${preview.candidate.version}"
                        else "Installed v${preview.installed.version}  →  New v${preview.candidate.version}",
                        color = if (preview.allowed) CodeGreen else CodeOrange
                    )
                    if (!preview.allowed) {
                        Text("This version is not newer. Downgrades and same-version replacements are blocked.", color = CodeOrange)
                    } else if (preview.installed != null) {
                        Text("The currently installed version will be preserved for rollback after the update.", color = CodeMuted)
                    }
                }
                Text(
                    "Luo Apps validates luo.app.json and installs into private storage. The first runtime supports offline HTML, CSS and JavaScript only, grants no Android permissions, and blocks network requests, external navigation and native bridges.",
                    color = CodeMuted
                )
            }
        },
        confirmButton = {
            Button(enabled = modulePreview?.allowed == true, onClick = {
                modulePublishConfirm = false
                publishLuoModule()
            }) { Text(if (modulePreview?.installed == null) "Install app" else "Update app") }
        },
        dismissButton = { TextButton(onClick = { modulePublishConfirm = false }) { Text("Cancel") } }
    )

    if (moduleRollbackConfirm) AlertDialog(
        onDismissRequest = { moduleRollbackConfirm = false },
        title = { Text("Restore previous app version?") },
        text = {
            val moduleId = modulePreview?.candidate?.id
            val saved = moduleId?.let { LuoAppModuleStore.previousVersion(context, it) }
            Text(
                if (saved != null) {
                    "Restore ${saved.name} v${saved.version}? The current version will be retained as the next rollback point."
                } else {
                    "Luo Apps will switch back to the last preserved package. The currently active package will be retained as the next rollback point."
                },
                color = CodeMuted
            )
        },
        confirmButton = {
            Button(onClick = {
                moduleRollbackConfirm = false
                val id = modulePreview?.candidate?.id
                if (id != null) scope.launch {
                    modulePublishing = true
                    try {
                        val restored = withContext(Dispatchers.IO) { LuoAppModuleStore.rollback(context, id) }
                        modulePublishStatus = "Restored ${restored.name} v${restored.version}."
                        modulePreview = null
                    } catch (error: Exception) {
                        modulePublishStatus = "Rollback failed: " + (error.message ?: "unknown error")
                    } finally {
                        modulePublishing = false
                    }
                }
            }) { Text("Restore version") }
        },
        dismissButton = { TextButton(onClick = { moduleRollbackConfirm = false }) { Text("Cancel") } }
    )

    if (agentApplyConfirm) AlertDialog(
        onDismissRequest = { agentApplyConfirm = false },
        title = { Text("Apply Claude changes?") },
        text = {
            Text(
                "Luo Code will apply only files that still match the original project version uploaded to Claude. Files changed locally since sync are skipped as conflicts. This action writes into your selected project folder.",
                color = CodeMuted
            )
        },
        confirmButton = {
            Button(onClick = {
                agentApplyConfirm = false
                applyAgentChanges()
            }) { Text("Apply safe changes") }
        },
        dismissButton = { TextButton(onClick = { agentApplyConfirm = false }) { Text("Cancel") } }
    )

    if (runDialog) AlertDialog(
        onDismissRequest = { runDialog = false },
        title = { Text("Run JavaScript?") },
        text = { Text("The restricted JavaScript runtime hides Java and Android APIs, file access and network access, and stops scripts which exceed its instruction budget. It shares the app process and cannot enforce a hard memory quota. Run only code you trust.") },
        confirmButton = {
            TextButton(onClick = {
                runDialog = false
                val tab = tabs.firstOrNull { it.uri == activeUri }
                if (tab == null || tab.name.substringAfterLast('.', "").lowercase(Locale.ROOT) != "js") {
                    consoleOutput = "Open a .js file first. Other languages can be edited and saved."
                } else {
                    consoleOutput = "Running…"
                    scope.launch {
                        consoleOutput = withContext(Dispatchers.Default) { LuoCodeRuntime.runJavaScript(tab.text) }
                    }
                }
                consoleVisible = true
            }) { Text("Run") }
        },
        dismissButton = { TextButton(onClick = { runDialog = false }) { Text("Cancel") } }
    )
    if (notice != null) AlertDialog(
        onDismissRequest = { notice = null },
        title = { Text("Luo Code") },
        text = { Text(notice ?: "") },
        confirmButton = { TextButton(onClick = { notice = null }) { Text("OK") } }
    )
}

@Composable
private fun CodeIconButton(icon: androidx.compose.ui.graphics.vector.ImageVector, description: String, onClick: () -> Unit) {
    Surface(Modifier.size(39.dp).clickable(onClick = onClick), shape = CircleShape, color = LuoThemeColor(Color(0xFF202834)), border = BorderStroke(1.dp, LuoThemeColor(Color(0x3382B8FF)))) {
        Box(contentAlignment = Alignment.Center) { Icon(icon, description, tint = CodeText, modifier = Modifier.size(18.dp)) }
    }
}

@Composable
private fun CodeChip(label: String, icon: androidx.compose.ui.graphics.vector.ImageVector, onClick: () -> Unit) {
    Surface(Modifier.clickable(onClick = onClick), color = CodePanel, shape = RoundedCornerShape(12.dp), border = BorderStroke(1.dp, LuoThemeColor(Color(0x223E526C)))) {
        Row(Modifier.padding(horizontal = 10.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(icon, null, tint = CodeBlue, modifier = Modifier.size(15.dp))
            Spacer(Modifier.width(6.dp))
            Text(label, color = CodeText, fontSize = 11.sp, fontWeight = FontWeight.Medium)
        }
    }
}

@Composable
private fun codeColors() = OutlinedTextFieldDefaults.colors(
    focusedBorderColor = CodeBlue, unfocusedBorderColor = LuoThemeColor(Color(0x44576880)),
    focusedTextColor = CodeText, unfocusedTextColor = CodeText, cursorColor = CodeBlue
)

internal fun boundedCodeHistory(history: List<String>, currentText: String): List<String> {
    // Keep undo/redo memory below roughly 512 KiB per open tab.
    val snapshotBytes = currentText.toByteArray(StandardCharsets.UTF_8).size.coerceAtLeast(1)
    val limit = (512 * 1024 / snapshotBytes).coerceIn(0, 40)
    return if (limit == 0) emptyList() else history.takeLast(limit)
}

private fun validCodeName(name: String): Boolean =
    name.matches(Regex("[A-Za-z0-9._ -]{1,80}")) && name != "." && name != ".."

private fun codeMime(name: String): String = when (name.substringAfterLast('.', "").lowercase(Locale.ROOT)) {
    "kt", "kts" -> "text/x-kotlin"
    "java" -> "text/x-java"
    "py" -> "text/x-python"
    "js", "mjs" -> "text/javascript"
    "json" -> "application/json"
    "xml" -> "application/xml"
    "html", "htm" -> "text/html"
    "css" -> "text/css"
    "md" -> "text/markdown"
    else -> "text/plain"
}

private fun codeFileSize(size: Long): String = when {
    size < 1024 -> size.toString() + " B"
    size < 1024 * 1024 -> String.format(Locale.ROOT, "%.1f KB", size / 1024.0)
    else -> String.format(Locale.ROOT, "%.1f MB", size / (1024.0 * 1024.0))
}

private fun readCodeText(input: InputStream): String {
    val output = ByteArrayOutputStream()
    val buffer = ByteArray(8192)
    var total = 0
    while (true) {
        val count = input.read(buffer)
        if (count < 0) break
        total += count
        require(total <= CODE_MAX_FILE_BYTES) { "Editor file limit is 1.5 MB." }
        output.write(buffer, 0, count)
    }
    val bytes = output.toByteArray()
    require(bytes.none { it == 0.toByte() }) { "This appears to be a binary file, not source text." }
    return String(bytes, StandardCharsets.UTF_8)
}

internal fun findCodeMatches(text: String, query: String): List<Int> {
    if (query.isEmpty()) return emptyList()
    val result = mutableListOf<Int>()
    var offset = 0
    while (offset <= text.length - query.length) {
        val found = text.indexOf(query, offset)
        if (found < 0) break
        result += found
        offset = found + query.length
    }
    return result
}

internal fun codeHighlight(value: AnnotatedString, fileName: String): AnnotatedString {
    val ext = fileName.substringAfterLast('.', "").lowercase(Locale.ROOT)
    val keywords = when (ext) {
        "kt", "kts", "java" -> setOf("fun", "val", "var", "class", "object", "interface", "enum", "if", "else", "when", "for", "while", "return", "import", "package", "public", "private", "protected", "static", "void", "new", "this", "super", "override", "suspend", "data", "sealed", "try", "catch", "throw", "null", "true", "false")
        "py" -> setOf("def", "class", "if", "elif", "else", "for", "while", "return", "import", "from", "as", "with", "try", "except", "finally", "raise", "lambda", "pass", "None", "True", "False", "and", "or", "not", "in", "is")
        "js", "mjs", "ts", "tsx", "jsx" -> setOf("const", "let", "var", "function", "class", "extends", "if", "else", "for", "while", "return", "import", "export", "from", "async", "await", "new", "this", "throw", "try", "catch", "null", "undefined", "true", "false")
        "sql" -> setOf("select", "from", "where", "join", "left", "right", "inner", "outer", "insert", "into", "values", "update", "set", "delete", "create", "table", "group", "by", "order", "limit", "and", "or", "not", "null")
        else -> emptySet()
    }
    val source = value.text
    val builder = AnnotatedString.Builder(source)
    var index = 0
    while (index < source.length) {
        val start = index
        val char = source[index]
        when {
            char == '"' || char == '\'' || char == '`' -> {
                val quote = char
                index++
                while (index < source.length) {
                    if (source[index] == '\\') index = (index + 2).coerceAtMost(source.length)
                    else if (source[index++] == quote) break
                }
                builder.addStyle(SpanStyle(color = CodeGreen), start, index)
            }
            (char == '/' && source.getOrNull(index + 1) == '/') ||
                (char == '#' && ext in setOf("py", "sh", "bash", "yaml", "yml", "toml", "ini")) -> {
                index = source.indexOf('\n', index).let { if (it < 0) source.length else it }
                builder.addStyle(SpanStyle(color = CodeMuted), start, index)
            }
            char.isDigit() -> {
                index++
                while (index < source.length && (source[index].isDigit() || source[index] == '.')) index++
                builder.addStyle(SpanStyle(color = CodeOrange), start, index)
            }
            char.isLetter() || char == '_' || char == '$' -> {
                index++
                while (index < source.length && (source[index].isLetterOrDigit() || source[index] == '_' || source[index] == '$')) index++
                if (source.substring(start, index) in keywords) builder.addStyle(SpanStyle(color = CodePurple, fontWeight = FontWeight.SemiBold), start, index)
            }
            else -> index++
        }
    }
    return builder.toAnnotatedString()
}
