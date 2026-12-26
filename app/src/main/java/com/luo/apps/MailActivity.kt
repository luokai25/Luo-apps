package com.luo.apps

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import java.io.IOException
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Archive
import androidx.compose.material.icons.rounded.ArrowBack
import androidx.compose.material.icons.rounded.AttachFile
import androidx.compose.material.icons.rounded.Create
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Drafts
import androidx.compose.material.icons.rounded.Inbox
import androidx.compose.material.icons.rounded.Mail
import androidx.compose.material.icons.rounded.Send
import androidx.compose.material.icons.rounded.StarBorder
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import org.json.JSONArray
import org.json.JSONObject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private val MailInk get() = LuoPalette.background
private val MailPanel get() = LuoPalette.surface
private val MailSilver get() = LuoPalette.text
private val MailMuted get() = LuoPalette.muted

private enum class MailSection(val label: String) {
    Inbox("Inbox"), Sent("Sent"), Drafts("Drafts"), Archive("Archive"), Spam("Spam"), Trash("Trash")
}

class MailActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent { LuoGlassBackdrop { LuoMailScreen(onBack = ::finish) } }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun LuoMailScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    var section by remember { mutableStateOf(MailSection.Inbox) }
    var composing by remember { mutableStateOf(false) }
    var selectedDraftId by remember { mutableStateOf<String?>(null) }
    var recipient by remember { mutableStateOf("") }
    var subject by remember { mutableStateOf("") }
    var body by remember { mutableStateOf("") }
    var attachments by remember { mutableStateOf(emptyList<LuoMailAttachment>()) }
    var originalAttachments by remember { mutableStateOf(emptyList<LuoMailAttachment>()) }
    var attachmentError by remember { mutableStateOf<String?>(null) }
    var originalRecipient by remember { mutableStateOf("") }
    var originalSubject by remember { mutableStateOf("") }
    var originalBody by remember { mutableStateOf("") }
    var showLeaveComposerDialog by remember { mutableStateOf(false) }
    var drafts by remember { mutableStateOf(emptyList<LuoMailDraft>()) }
    var draftsReady by remember { mutableStateOf(false) }
    var draftStorageError by remember { mutableStateOf(false) }
    var draftOperationBusy by remember { mutableStateOf(false) }
    var showServiceInfo by remember { mutableStateOf(false) }
    var deviceIdentity by remember { mutableStateOf<LuoDeviceIdentityStore.DeviceIdentity?>(null) }
    var identityLoading by remember { mutableStateOf(false) }
    var identityError by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val attachmentPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenMultipleDocuments()
    ) { selectedUris ->
        if (selectedUris.isNotEmpty() && !draftOperationBusy) {
            val existing = attachments
            if (existing.size + selectedUris.size > LuoMailAttachmentStore.MAX_ATTACHMENTS_PER_DRAFT) {
                attachmentError = "A draft can contain up to 10 attachments."
            } else {
                draftOperationBusy = true
                attachmentError = null
                scope.launch {
                    try {
                        val added = withContext(Dispatchers.IO) {
                            val imported = mutableListOf<LuoMailAttachment>()
                            try {
                                selectedUris.forEach { uri ->
                                    val name = resolveAttachmentDisplayName(context, uri)
                                    val mime = context.contentResolver.getType(uri) ?: "application/octet-stream"
                                    imported += LuoMailAttachmentStore.import(context, uri, name, mime)
                                    val totalBytes = existing.sumOf { it.sizeBytes } + imported.sumOf { it.sizeBytes }
                                    if (totalBytes > LuoMailAttachmentStore.MAX_TOTAL_BYTES_PER_DRAFT) {
                                        throw IOException("A draft can contain up to 25 MB of attachments.")
                                    }
                                }
                                imported.toList()
                            } catch (error: Exception) {
                                imported.forEach { runCatching { LuoMailAttachmentStore.delete(context, it.id) } }
                                throw error
                            }
                        }
                        attachments = existing + added
                    } catch (error: Exception) {
                        attachmentError = error.message ?: "Could not import the selected attachment."
                    } finally {
                        draftOperationBusy = false
                    }
                }
            }
        }
    }

    LaunchedEffect(showServiceInfo) {
        if (showServiceInfo && deviceIdentity == null && !identityLoading) {
            identityLoading = true
            try {
                deviceIdentity = withContext(Dispatchers.IO) { LuoDeviceIdentityStore.getOrCreate() }
            } catch (_: Exception) {
                identityError = true
            } finally {
                identityLoading = false
            }
        }
    }

    LaunchedEffect(context) {
        try {
            val loadedDrafts = withContext(Dispatchers.IO) { LuoMailDraftStore.load(context) }
            drafts = loadedDrafts
            withContext(Dispatchers.IO) {
                LuoMailAttachmentStore.deleteOrphans(
                    context,
                    loadedDrafts.flatMap { it.attachments }.map { it.id }.toSet()
                )
            }
            draftsReady = true
        } catch (_: Exception) {
            // Never replace unreadable encrypted data with an empty mailbox.
            draftStorageError = true
        }
    }

    val composerDirty = composing && (
        recipient != originalRecipient || subject != originalSubject || body != originalBody || attachments != originalAttachments
    )

    fun clearComposer(cleanupUncommittedAttachments: Boolean = true) {
        if (cleanupUncommittedAttachments) {
            val uncommittedIds = attachments.filter { current -> originalAttachments.none { it.id == current.id } }.map { it.id }
            if (uncommittedIds.isNotEmpty()) {
                scope.launch(Dispatchers.IO) {
                    uncommittedIds.forEach { id -> runCatching { LuoMailAttachmentStore.delete(context, id) } }
                }
            }
        }
        attachments = emptyList()
        originalAttachments = emptyList()
        attachmentError = null
        selectedDraftId = null
        recipient = ""
        subject = ""
        body = ""
        originalRecipient = ""
        originalSubject = ""
        originalBody = ""
        showLeaveComposerDialog = false
        composing = false
    }

    fun requestLeaveComposer() {
        if (composerDirty) showLeaveComposerDialog = true else clearComposer()
    }

    BackHandler(enabled = composing) { requestLeaveComposer() }

    fun saveDraft() {
        if (!draftsReady || draftStorageError || draftOperationBusy) return
        draftOperationBusy = true
        val current = drafts.toMutableList()
        val id = selectedDraftId ?: java.util.UUID.randomUUID().toString()
        val updated = LuoMailDraft(id, recipient.trim(), subject.trim(), body, System.currentTimeMillis(), attachments.toList())
        val index = current.indexOfFirst { it.id == id }
        if (index >= 0) current[index] = updated else current.add(0, updated)
        val nextDrafts = current.sortedByDescending { it.updatedAt }
        scope.launch {
            try {
                withContext(Dispatchers.IO) { LuoMailDraftStore.save(context, nextDrafts) }
                drafts = nextDrafts
                section = MailSection.Drafts
                clearComposer(cleanupUncommittedAttachments = false)
                scope.launch(Dispatchers.IO) {
                    runCatching {
                        LuoMailAttachmentStore.deleteOrphans(
                            context,
                            nextDrafts.flatMap { it.attachments }.map { it.id }.toSet()
                        )
                    }
                }
            } catch (_: Exception) {
                draftStorageError = true
            } finally {
                draftOperationBusy = false
            }
        }
    }

    MaterialTheme(
        colorScheme = darkColorScheme(
            background = MailInk,
            surface = MailPanel,
            primary = MailSilver,
            onPrimary = MailInk,
            onBackground = MailSilver,
            onSurface = MailSilver,
            secondary = LuoThemeColor(Color(0xFFBFC2C8))
        )
    ) {
        Scaffold(
            containerColor = Color.Transparent,
            topBar = {
                TopAppBar(
                    title = {
                        Column(verticalArrangement = Arrangement.spacedBy(1.dp)) {
                            Text("Luo Mail", fontWeight = FontWeight.SemiBold)
                            Text("Your private Luo mailbox", color = MailMuted, style = MaterialTheme.typography.labelSmall)
                        }
                    },
                    navigationIcon = {
                        IconButton(onClick = if (composing) ::requestLeaveComposer else onBack) {
                            Icon(if (composing) Icons.Rounded.ArrowBack else Icons.Rounded.Mail, contentDescription = "Back")
                        }
                    },
                    actions = {
                        IconButton(onClick = { showServiceInfo = true }) {
                            Icon(Icons.Rounded.Archive, contentDescription = "Service status")
                        }
                    },
                    colors = TopAppBarDefaults.topAppBarColors(containerColor = MailInk)
                )
            },
            floatingActionButton = {
                if (!composing) {
                    FloatingActionButton(
                        onClick = {
                            selectedDraftId = null
                            recipient = ""
                            subject = ""
                            body = ""
                            attachments = emptyList()
                            originalAttachments = emptyList()
                            attachmentError = null
                            originalRecipient = ""
                            originalSubject = ""
                            originalBody = ""
                            composing = true
                        },
                        containerColor = MailSilver,
                        contentColor = MailInk
                    ) { Icon(Icons.Rounded.Create, contentDescription = "Compose email") }
                }
            }
        ) { padding ->
            Column(
                Modifier.fillMaxSize().padding(padding).padding(horizontal = 18.dp)
            ) {
                ServiceStatusCard(onClick = { showServiceInfo = true })
                if (draftStorageError) {
                    Text(
                        "Local draft storage needs attention. Existing data was preserved; saving is paused to prevent data loss.",
                        color = LuoThemeColor(Color(0xFFFFC56D)),
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.padding(top = 8.dp)
                    )
                } else if (!draftsReady) {
                    Text("Securing local drafts…", color = MailMuted, style = MaterialTheme.typography.labelSmall)
                }
                Spacer(Modifier.height(14.dp))

                if (composing) {
                    ComposeMailSurface(
                        recipient = recipient,
                        onRecipientChange = { recipient = it },
                        subject = subject,
                        onSubjectChange = { subject = it },
                        body = body,
                        onBodyChange = { body = it },
                        attachments = attachments,
                        onPickAttachments = { if (!draftOperationBusy) attachmentPicker.launch(arrayOf("*/*")) },
                        onRemoveAttachment = { id ->
                            val removed = attachments.firstOrNull { it.id == id }
                            attachments = attachments.filterNot { it.id == id }
                            attachmentError = null
                            if (removed != null && originalAttachments.none { it.id == id }) {
                                scope.launch(Dispatchers.IO) { runCatching { LuoMailAttachmentStore.delete(context, id) } }
                            }
                        },
                        attachmentError = attachmentError,
                        onSaveDraft = ::saveDraft,
                        draftSavingEnabled = draftsReady && !draftStorageError && !draftOperationBusy
                    )
                } else {
                    LazyColumn(
                        modifier = Modifier.fillMaxSize(),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                        contentPadding = PaddingValues(bottom = 96.dp)
                    ) {
                        item {
                            Text("MAILBOX", color = MailMuted, style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold)
                            Spacer(Modifier.height(10.dp))
                            MailSection.entries.chunked(3).forEach { row ->
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                                    row.forEach { item ->
                                        val selected = section == item
                                        Surface(
                                            modifier = Modifier.weight(1f).clickable { section = item },
                                            shape = RoundedCornerShape(14.dp),
                                            color = if (selected) LuoThemeColor(Color(0xFF34363B)) else MailPanel,
                                            border = androidx.compose.foundation.BorderStroke(1.dp, if (selected) LuoThemeColor(Color(0xFFB9BDC5)) else LuoThemeColor(Color(0x22FFFFFF)))
                                        ) {
                                            Column(Modifier.padding(vertical = 12.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                                                Icon(sectionIcon(item), contentDescription = null, tint = if (selected) MailSilver else MailMuted)
                                                Spacer(Modifier.height(5.dp))
                                                Text(item.label, style = MaterialTheme.typography.labelSmall, color = if (selected) MailSilver else MailMuted)
                                                if (item == MailSection.Drafts && drafts.isNotEmpty()) {
                                                    Text(drafts.size.toString(), style = MaterialTheme.typography.labelSmall, color = MailSilver)
                                                }
                                            }
                                        }
                                    }
                                }
                                Spacer(Modifier.height(7.dp))
                            }
                        }
                        if (section == MailSection.Drafts) {
                            if (drafts.isEmpty()) {
                                item { EmptyMailboxState("No drafts yet", "Messages you save while composing will appear here.") }
                            } else {
                                items(drafts, key = { it.id }) { draft ->
                                    DraftRow(
                                        draft = draft,
                                        onClick = {
                                            selectedDraftId = draft.id
                                            recipient = draft.recipient
                                            subject = draft.subject
                                            body = draft.body
                                            attachments = draft.attachments
                                            originalAttachments = draft.attachments
                                            attachmentError = null
                                            originalRecipient = draft.recipient
                                            originalSubject = draft.subject
                                            originalBody = draft.body
                                            composing = true
                                        },
                                        onDelete = {
                                            if (draftsReady && !draftStorageError && !draftOperationBusy) {
                                                draftOperationBusy = true
                                                val nextDrafts = drafts.filterNot { it.id == draft.id }
                                                scope.launch {
                                                    try {
                                                        withContext(Dispatchers.IO) { LuoMailDraftStore.save(context, nextDrafts) }
                                                        drafts = nextDrafts
                                                        withContext(Dispatchers.IO) {
                                                            LuoMailAttachmentStore.deleteOrphans(
                                                                context,
                                                                nextDrafts.flatMap { it.attachments }.map { it.id }.toSet()
                                                            )
                                                        }
                                                    } catch (_: Exception) {
                                                        draftStorageError = true
                                                    } finally {
                                                        draftOperationBusy = false
                                                    }
                                                }
                                            }
                                        }
                                    )
                                }
                            }
                        } else {
                            item {
                                EmptyMailboxState(
                                    title = when (section) {
                                        MailSection.Inbox -> "Your inbox is ready"
                                        MailSection.Sent -> "Nothing sent yet"
                                        MailSection.Archive -> "No archived messages"
                                        MailSection.Spam -> "No spam"
                                        MailSection.Trash -> "Trash is empty"
                                        MailSection.Drafts -> "No drafts yet"
                                    },
                                    description = when (section) {
                                        MailSection.Inbox -> "Your Luo-to-Luo messages will appear here after the mail service is connected."
                                        MailSection.Sent -> "Messages accepted by the Luo Mail service will appear here."
                                        MailSection.Archive -> "Archived conversations will be kept here."
                                        MailSection.Spam -> "Reported or filtered messages will appear here."
                                        MailSection.Trash -> "Deleted conversations will appear here before permanent removal."
                                        MailSection.Drafts -> "Your saved drafts will appear here."
                                    }
                                )
                            }
                        }
                    }
                }
            }
        }

        if (showLeaveComposerDialog) {
            AlertDialog(
                onDismissRequest = { showLeaveComposerDialog = false },
                title = { Text("Save changes to this draft?") },
                text = { Text("You have unsaved changes. Save them before leaving, discard them, or keep editing.") },
                confirmButton = {
                    TextButton(onClick = ::saveDraft, enabled = draftsReady && !draftStorageError && !draftOperationBusy) {
                        Text("Save draft")
                    }
                },
                dismissButton = {
                    Row {
                        TextButton(onClick = ::clearComposer) { Text("Discard") }
                        TextButton(onClick = { showLeaveComposerDialog = false }) { Text("Keep editing") }
                    }
                },
                containerColor = MailPanel,
                titleContentColor = MailSilver,
                textContentColor = MailMuted
            )
        }

        if (showServiceInfo) {
            AlertDialog(
                onDismissRequest = { showServiceInfo = false },
                title = { Text("Luo Mail service") },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text(
                            "Your first device identity is stored in Android Keystore. Its private signing key is non-exportable. This is an identity foundation only: message encryption, account enrollment and network delivery are not active yet.",
                            color = MailMuted
                        )
                        Text("DEVICE ID", color = MailSilver, fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.labelSmall)
                        when {
                            identityLoading -> Text("Creating secure device identity…", color = MailMuted)
                            identityError -> Text("Could not access Android Keystore. No replacement identity was created.", color = LuoThemeColor(Color(0xFFFFC56D)))
                            deviceIdentity != null -> {
                                Text(deviceIdentity!!.identityId, color = MailSilver, style = MaterialTheme.typography.bodySmall)
                                Text("PUBLIC-KEY FINGERPRINT", color = MailSilver, fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.labelSmall)
                                Text(deviceIdentity!!.fingerprint, color = MailMuted, style = MaterialTheme.typography.bodySmall)
                                Text("PRIVATE-KEY STORAGE", color = MailSilver, fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.labelSmall)
                                Text(
                                    when (deviceIdentity!!.hardwareBacked) {
                                        true -> "Hardware-backed Android Keystore"
                                        false -> "Software-backed Android Keystore"
                                        null -> "Security level unavailable on this device"
                                    },
                                    color = MailMuted,
                                    style = MaterialTheme.typography.bodySmall
                                )
                            }
                        }
                    }
                },
                confirmButton = {
                    TextButton(onClick = { showServiceInfo = false }) { Text("Understood") }
                },
                containerColor = MailPanel,
                titleContentColor = MailSilver,
                textContentColor = MailMuted
            )
        }
    }
}

@Composable
private fun ServiceStatusCard(onClick: () -> Unit) {
    Surface(
        modifier = Modifier.fillMaxWidth().clickable(onClick = onClick),
        color = LuoThemeColor(Color(0xFF292B30)),
        shape = RoundedCornerShape(18.dp),
        border = androidx.compose.foundation.BorderStroke(1.dp, LuoThemeColor(Color(0x44C6C9CF)))
    ) {
        Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Box(Modifier.size(9.dp).background(LuoThemeColor(Color(0xFFFFC56D)), RoundedCornerShape(50)))
            Column(Modifier.weight(1f)) {
                Text("Luo Mail security setup", fontWeight = FontWeight.SemiBold, color = MailSilver)
                Text("Encrypted drafts and device identity · Messaging is not live yet", color = MailMuted, style = MaterialTheme.typography.bodySmall)
            }
            Text("Details", color = LuoThemeColor(Color(0xFFC6C9CF)), style = MaterialTheme.typography.labelMedium)
        }
    }
}

@Composable
private fun ComposeMailSurface(
    recipient: String,
    onRecipientChange: (String) -> Unit,
    subject: String,
    onSubjectChange: (String) -> Unit,
    body: String,
    onBodyChange: (String) -> Unit,
    attachments: List<LuoMailAttachment>,
    onPickAttachments: () -> Unit,
    onRemoveAttachment: (String) -> Unit,
    attachmentError: String?,
    onSaveDraft: () -> Unit,
    draftSavingEnabled: Boolean
) {
    Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text("New message", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.SemiBold)
        OutlinedTextField(
            value = recipient,
            onValueChange = onRecipientChange,
            modifier = Modifier.fillMaxWidth(),
            singleLine = true,
            label = { Text("To") },
            placeholder = { Text("Luo ID or handle") },
            colors = mailFieldColors()
        )
        OutlinedTextField(
            value = subject,
            onValueChange = onSubjectChange,
            modifier = Modifier.fillMaxWidth(),
            singleLine = true,
            label = { Text("Subject") },
            colors = mailFieldColors()
        )
        OutlinedTextField(
            value = body,
            onValueChange = onBodyChange,
            modifier = Modifier.weight(1f).fillMaxWidth(),
            label = { Text("Message") },
            placeholder = { Text("Write something...") },
            colors = mailFieldColors()
        )
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
            OutlinedButton(onClick = onPickAttachments, enabled = draftSavingEnabled, modifier = Modifier.weight(1f)) {
                Icon(Icons.Rounded.AttachFile, contentDescription = null)
                Spacer(Modifier.width(7.dp))
                Text("Attach files")
            }
            Text("${attachments.size}/${LuoMailAttachmentStore.MAX_ATTACHMENTS_PER_DRAFT}", color = MailMuted, style = MaterialTheme.typography.labelSmall)
        }
        if (attachments.isNotEmpty()) {
            Column(
                Modifier.fillMaxWidth().heightIn(max = 116.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(5.dp)
            ) {
                attachments.forEach { attachment ->
                    Row(
                        Modifier.fillMaxWidth().background(MailPanel, RoundedCornerShape(10.dp)).padding(start = 10.dp, end = 2.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(Icons.Rounded.AttachFile, contentDescription = null, tint = MailMuted, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Column(Modifier.weight(1f).padding(vertical = 7.dp)) {
                            Text(attachment.fileName, color = MailSilver, maxLines = 1, style = MaterialTheme.typography.bodySmall)
                            Text(formatAttachmentSize(attachment.sizeBytes), color = MailMuted, style = MaterialTheme.typography.labelSmall)
                        }
                        IconButton(onClick = { onRemoveAttachment(attachment.id) }, enabled = draftSavingEnabled) {
                            Icon(Icons.Rounded.DeleteOutline, contentDescription = "Remove attachment", tint = MailMuted)
                        }
                    }
                }
            }
        }
        if (attachmentError != null) {
            Text(attachmentError, color = LuoThemeColor(Color(0xFFFFC56D)), style = MaterialTheme.typography.labelSmall)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
            OutlinedButton(onClick = onSaveDraft, enabled = draftSavingEnabled, modifier = Modifier.weight(1f)) {
                Icon(Icons.Rounded.Drafts, contentDescription = null)
                Spacer(Modifier.width(7.dp))
                Text("Save draft")
            }
            Button(
                onClick = {},
                enabled = false,
                modifier = Modifier.weight(1f),
                colors = ButtonDefaults.buttonColors(disabledContainerColor = LuoThemeColor(Color(0xFF343B46)), disabledContentColor = MailMuted)
            ) {
                Icon(Icons.Rounded.Send, contentDescription = null)
                Spacer(Modifier.width(7.dp))
                Text("Send unavailable")
            }
        }
        Text("Sending will be enabled only after secure account and delivery services are connected.", color = MailMuted, style = MaterialTheme.typography.labelSmall)
    }
}


private fun resolveAttachmentDisplayName(context: Context, uri: Uri): String {
    val column = OpenableColumns.DISPLAY_NAME
    val name = context.contentResolver.query(uri, arrayOf(column), null, null, null)?.use { cursor ->
        if (cursor.moveToFirst()) cursor.getString(0) else null
    }
    return name?.filterNot { it.isISOControl() }?.take(255)?.trim()?.ifBlank { null }
        ?: uri.lastPathSegment?.substringAfterLast('/')?.take(255)?.ifBlank { null }
        ?: "attachment"
}

private fun formatAttachmentSize(bytes: Long): String = when {
    bytes >= 1024L * 1024L -> String.format(java.util.Locale.ROOT, "%.1f MB", bytes / (1024.0 * 1024.0))
    bytes >= 1024L -> String.format(java.util.Locale.ROOT, "%.0f KB", bytes / 1024.0)
    else -> "$bytes B"
}

@Composable
private fun mailFieldColors() = OutlinedTextFieldDefaults.colors(
    focusedBorderColor = LuoThemeColor(Color(0xFFCFD2D8)),
    unfocusedBorderColor = LuoThemeColor(Color(0xFF656970)),
    focusedLabelColor = MailSilver,
    unfocusedLabelColor = MailMuted,
    focusedTextColor = MailSilver,
    unfocusedTextColor = MailSilver,
    cursorColor = MailSilver
)

@Composable
private fun DraftRow(draft: LuoMailDraft, onClick: () -> Unit, onDelete: () -> Unit) {
    Surface(color = MailPanel, shape = RoundedCornerShape(16.dp), modifier = Modifier.fillMaxWidth()) {
        Row(Modifier.clickable(onClick = onClick).padding(start = 14.dp, top = 12.dp, bottom = 12.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Rounded.Drafts, contentDescription = null, tint = MailMuted)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(draft.subject.ifBlank { "No subject" }, color = MailSilver, fontWeight = FontWeight.Medium, maxLines = 1)
                Text(draft.recipient.ifBlank { "No recipient" }, color = MailMuted, style = MaterialTheme.typography.labelSmall, maxLines = 1)
                Text(draft.body.ifBlank { "Empty draft" }, color = MailMuted, style = MaterialTheme.typography.bodySmall, maxLines = 1)
            }
            IconButton(onClick = onDelete) { Icon(Icons.Rounded.DeleteOutline, contentDescription = "Delete draft", tint = MailMuted) }
        }
    }
}

@Composable
private fun EmptyMailboxState(title: String, description: String) {
    Column(
        Modifier.fillMaxWidth().padding(top = 42.dp, bottom = 34.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Surface(shape = RoundedCornerShape(24.dp), color = MailPanel) {
            Box(Modifier.size(76.dp), contentAlignment = Alignment.Center) {
                Icon(Icons.Rounded.Inbox, contentDescription = null, tint = LuoThemeColor(Color(0xFFC6C9CF)), modifier = Modifier.size(34.dp))
            }
        }
        Spacer(Modifier.height(18.dp))
        Text(title, color = MailSilver, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
        Spacer(Modifier.height(7.dp))
        Text(description, color = MailMuted, style = MaterialTheme.typography.bodyMedium)
    }
}

private fun sectionIcon(section: MailSection) = when (section) {
    MailSection.Inbox -> Icons.Rounded.Inbox
    MailSection.Sent -> Icons.Rounded.Send
    MailSection.Drafts -> Icons.Rounded.Drafts
    MailSection.Archive -> Icons.Rounded.Archive
    MailSection.Spam -> Icons.Rounded.StarBorder
    MailSection.Trash -> Icons.Rounded.DeleteOutline
}

