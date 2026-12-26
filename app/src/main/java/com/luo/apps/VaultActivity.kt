package com.luo.apps

import android.content.Context
import android.content.Intent
import android.content.ClipData
import android.os.Handler
import android.os.Looper
import android.net.Uri
import android.os.Bundle
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.provider.OpenableColumns
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import java.io.*
import java.security.KeyStore
import java.util.UUID
import javax.crypto.*
import javax.crypto.spec.GCMParameterSpec
import android.webkit.MimeTypeMap
import org.json.JSONArray
import org.json.JSONObject

private val VaultBg get() = LuoPalette.background
private val VaultText get() = LuoPalette.text
private val VaultMuted get() = LuoPalette.muted
internal data class VaultEntry(val id: String, val name: String, val size: Long)

class VaultActivity : ComponentActivity() {
    private var systemPickerPending = false
    private var needsReauthentication = false

    fun setSystemPickerPending(pending: Boolean) {
        systemPickerPending = pending
    }

    override fun onStop() {
        super.onStop()
        if (!systemPickerPending && !isChangingConfigurations) needsReauthentication = true
    }

    override fun onResume() {
        super.onResume()
        if (needsReauthentication) {
            needsReauthentication = false
            if (AppLockPrefs.hasPin(this) || AppLockPrefs.isEnabled(this)) {
                startActivity(Intent(this, AppLockActivity::class.java).putExtra(AppLockActivity.EXTRA_TARGET, VaultActivity::class.java.simpleName))
                finish()
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE)
        val now = System.currentTimeMillis()
        cacheDir.listFiles()?.filter {
            it.isFile && (it.name.startsWith("luo-private-capture-") || it.name.startsWith("vault-verified-")) &&
                now - it.lastModified() > 24 * 60 * 60 * 1000L
        }?.forEach { runCatching { it.delete() } }
        cacheDir.listFiles()?.filter {
            it.isFile && it.name.startsWith("vault-share-verified-") &&
                now - it.lastModified() > 60 * 60 * 1000L
        }?.forEach { runCatching { it.delete() } }
        File(cacheDir, "vault-share").listFiles()?.filter { now - it.lastModified() > 60 * 60 * 1000L }?.forEach { runCatching { it.delete() } }
        val vaultPrefs = getSharedPreferences("luo_vault_index", MODE_PRIVATE)
        val indexedEntries = runCatching { loadVaultIndex(vaultPrefs) }.getOrNull()
        // Never discard a deletion tombstone when the index itself is unreadable.
        if (indexedEntries != null) {
            val indexedIds = indexedEntries.map { it.id }.toSet()
            vaultDir(this).listFiles()?.filter { it.name.endsWith(".deleting") }?.forEach { tombstone ->
                val id = tombstone.name.removeSuffix(".deleting")
                val original = File(vaultDir(this), "$id.lvault")
                if (id in indexedIds && !original.exists()) tombstone.renameTo(original)
                else tombstone.delete()
            }
        }
        val incomingUris = intent.getStringArrayListExtra(VaultIntents.EXTRA_URIS).orEmpty().mapNotNull { runCatching { Uri.parse(it) }.getOrNull() }
        val incomingTitle = intent.getStringExtra(VaultIntents.EXTRA_TEXT_TITLE)
        val incomingBody = intent.getStringExtra(VaultIntents.EXTRA_TEXT_BODY)
        val incomingPrivateFile = intent.getStringExtra(VaultIntents.EXTRA_PRIVATE_FILE_PATH)
        setContent {
            MaterialTheme(colorScheme = darkColorScheme(background = VaultBg, surface = LuoPalette.surface, primary = VaultText)) {
                LuoVaultScreen(onClose = { finish() }, initialUris = incomingUris, initialTextTitle = incomingTitle, initialTextBody = incomingBody, initialPrivateFilePath = incomingPrivateFile)
            }
        }
    }
}

@Composable
private fun LuoVaultScreen(
    onClose: () -> Unit,
    initialUris: List<Uri> = emptyList(),
    initialTextTitle: String? = null,
    initialTextBody: String? = null,
    initialPrivateFilePath: String? = null
) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val prefs = remember { context.getSharedPreferences("luo_vault_index", Context.MODE_PRIVATE) }
    val vaultActivity = remember(context) { VaultIntents.findActivity(context) as? VaultActivity }
    val initialIndex = remember { runCatching { loadVaultIndex(prefs) } }
    var entries by remember { mutableStateOf(initialIndex.getOrDefault(emptyList())) }
    var search by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var message by remember {
        mutableStateOf(initialIndex.exceptionOrNull()?.let {
            "Vault index couldn't be read. No encrypted files were deleted; use Recovery if needed."
        } ?: "Files are encrypted on this device.")
    }
    var pendingExport by remember { mutableStateOf<VaultEntry?>(null) }
    var retryPrivateFilePath by remember { mutableStateOf(initialPrivateFilePath) }
    var cleanupPrivateFilePath by remember { mutableStateOf<String?>(null) }
    var secureToolsExpanded by remember { mutableStateOf(false) }
    var pendingSecureShare by remember { mutableStateOf<VaultEntry?>(null) }
    var secureSharePassphrase by remember { mutableStateOf("") }
    var secureSharePassphraseConfirm by remember { mutableStateOf("") }
    var showSecureShareDialog by remember { mutableStateOf(false) }
    var pendingEncryptedShareUri by remember { mutableStateOf<Uri?>(null) }
    var importSharePassphrase by remember { mutableStateOf("") }
    var showImportShareDialog by remember { mutableStateOf(false) }

    fun startImport(uris: List<Uri>, textTitle: String? = null, textBody: String? = null, privateFilePath: String? = null) {
        if (busy || (uris.isEmpty() && textTitle == null && privateFilePath == null)) return
        busy = true
        importVaultItems(context.applicationContext, prefs, uris, textTitle, textBody, privateFilePath) { merged, importedCount, failed ->
            entries = merged
            busy = false
            val plaintextCleanupPending = privateFilePath?.let { runCatching { File(it).exists() }.getOrDefault(false) } == true
            message = if (initialIndex.isFailure) "Vault index couldn't be read. Import was stopped to protect existing encrypted files."
                else if (plaintextCleanupPending && failed == 0) "Secured ${importedCount} item(s), but the original private capture couldn't be deleted. It remains available in Camera for cleanup retry."
                else "Secured ${importedCount} item(s); ${failed} failed."
            // Retry encryption only when import failed. If encryption succeeded but plaintext
            // deletion failed, offer cleanup-only retry to avoid creating a duplicate Vault entry.
            retryPrivateFilePath = privateFilePath?.takeIf { failed > 0 }
            cleanupPrivateFilePath = privateFilePath?.takeIf { plaintextCleanupPending && failed == 0 }
        }
    }

    LaunchedEffect(initialUris, initialTextTitle, initialTextBody, initialPrivateFilePath) {
        if (initialUris.isNotEmpty() || initialTextTitle != null || initialPrivateFilePath != null) {
            startImport(initialUris, initialTextTitle, initialTextBody, initialPrivateFilePath)
        }
    }

    val importPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        vaultActivity?.setSystemPickerPending(false)
        if (uris.isNotEmpty()) startImport(uris)
    }
    val encryptedSharePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        vaultActivity?.setSystemPickerPending(false)
        if (uri != null) {
            pendingEncryptedShareUri = uri
            importSharePassphrase = ""
            showImportShareDialog = true
        }
    }
    val exportPicker = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { uri ->
        vaultActivity?.setSystemPickerPending(false)
        val entry = pendingExport
        pendingExport = null
        if (uri != null && entry != null) {
            busy = true
            Thread {
                val result = runCatching { decryptToUri(context, entry, uri) }
                ContextCompat.getMainExecutor(context).execute {
                    busy = false
                    message = result.fold({ "Decrypted and exported ${entry.name}." }, { "Export failed: ${it.localizedMessage ?: "file error"}" })
                }
            }.start()
        }
    }

    val visible = entries.filter { it.name.contains(search, true) }
    LuoGlassBackdrop {
        Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().imePadding().padding(horizontal = 20.dp)) {
            Row(Modifier.fillMaxWidth().padding(top = 12.dp, bottom = 18.dp), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onClose) { Icon(Icons.Rounded.ArrowBack, "Back", tint = VaultText) }
                Column(Modifier.weight(1f).padding(start = 8.dp)) {
                    Text("LUO VAULT", color = VaultText, fontSize = 13.sp, fontWeight = FontWeight.Bold, letterSpacing = 2.4.sp)
                    Text("Private by design", color = VaultMuted, fontSize = 11.sp)
                }
                Box {
                    IconButton(onClick = { secureToolsExpanded = true }, enabled = !busy) { Icon(Icons.Rounded.MoreVert, "Vault tools", tint = VaultText) }
                    DropdownMenu(expanded = secureToolsExpanded, onDismissRequest = { secureToolsExpanded = false }) {
                        DropdownMenuItem(
                            text = { Text("Private browser") },
                            leadingIcon = { Icon(Icons.Rounded.Language, null) },
                            onClick = { secureToolsExpanded = false; context.startActivity(Intent(context, VaultBrowserActivity::class.java)) }
                        )
                        DropdownMenuItem(
                            text = { Text("Password vault") },
                            leadingIcon = { Icon(Icons.Rounded.Key, null) },
                            onClick = { secureToolsExpanded = false; context.startActivity(Intent(context, PasswordVaultActivity::class.java)) }
                        )
                        DropdownMenuItem(
                            text = { Text("Recovery and restore") },
                            leadingIcon = { Icon(Icons.Rounded.Backup, null) },
                            onClick = { secureToolsExpanded = false; context.startActivity(Intent(context, VaultRecoveryActivity::class.java)) }
                        )
                        DropdownMenuItem(
                            text = { Text("Import encrypted share") },
                            leadingIcon = { Icon(Icons.Rounded.LockOpen, null) },
                            onClick = {
                                secureToolsExpanded = false
                                vaultActivity?.setSystemPickerPending(true)
                                encryptedSharePicker.launch(arrayOf("application/octet-stream", "*/*"))
                            }
                        )
                    }
                }
                IconButton(onClick = { vaultActivity?.setSystemPickerPending(true); importPicker.launch(arrayOf("*/*")) }, enabled = !busy) { Icon(Icons.Rounded.Add, "Encrypt files", tint = VaultText) }
            }
            LuoGlassPanel(Modifier.fillMaxWidth()) {
                Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Rounded.Lock, null, tint = VaultText, modifier = Modifier.size(30.dp))
                    Column(Modifier.weight(1f).padding(start = 12.dp)) {
                        Text("AES-256-GCM encrypted", color = VaultText, fontWeight = FontWeight.SemiBold)
                        Text("Stored locally · No cloud upload", color = VaultMuted, fontSize = 11.sp)
                    }
                    Text(entries.size.toString(), color = VaultText, fontSize = 22.sp)
                }
            }
            if (!AppLockPrefs.hasPin(context)) {
                LuoGlassPanel(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(13.dp)) {
                        Text("Add an access password", color = VaultText, fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                        Text("Your files are encrypted, but setting a Luo password adds an authentication gate before anyone can open Vault.", color = VaultMuted, fontSize = 11.sp, modifier = Modifier.padding(top = 4.dp))
                        TextButton(onClick = { context.startActivity(Intent(context, SettingsActivity::class.java)) }, modifier = Modifier.align(Alignment.End)) {
                            Text("Open security settings")
                        }
                    }
                }
            }
            OutlinedTextField(value = search, onValueChange = { search = it }, singleLine = true,
                modifier = Modifier.fillMaxWidth().padding(top = 14.dp, bottom = 10.dp),
                placeholder = { Text("Search private files", color = VaultMuted) },
                leadingIcon = { Icon(Icons.Rounded.Search, null, tint = VaultMuted) })
            Text("YOUR PRIVATE FILES", color = VaultMuted, fontSize = 10.sp, letterSpacing = 2.sp, modifier = Modifier.padding(vertical = 8.dp))
            if (visible.isEmpty()) {
                Column(Modifier.weight(1f).fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                    Icon(Icons.Rounded.Lock, null, tint = VaultMuted, modifier = Modifier.size(48.dp))
                    Text(if (entries.isEmpty()) "Your vault is ready" else "No matching files", color = VaultText, fontSize = 18.sp)
                    Text(if (entries.isEmpty()) "Tap + to encrypt photos, videos and documents." else "Try another search.", color = VaultMuted, fontSize = 12.sp)
                    if (entries.isEmpty()) Button(onClick = { vaultActivity?.setSystemPickerPending(true); importPicker.launch(arrayOf("*/*")) }, modifier = Modifier.padding(top = 14.dp)) { Text("Encrypt files") }
                }
            } else {
                LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(visible, key = { it.id }) { entry ->
                        LuoGlassPanel(Modifier.fillMaxWidth()) {
                            Row(Modifier.padding(10.dp), verticalAlignment = Alignment.CenterVertically) {
                                Icon(Icons.Rounded.InsertDriveFile, null, tint = VaultText)
                                Column(Modifier.weight(1f).padding(horizontal = 10.dp)) {
                                    Text(entry.name, color = VaultText, fontSize = 13.sp, maxLines = 1)
                                    Text(formatVaultSize(entry.size), color = VaultMuted, fontSize = 10.sp)
                                }
                                IconButton(onClick = {
                                    if (!busy) {
                                        pendingSecureShare = entry
                                        secureSharePassphrase = ""
                                        secureSharePassphraseConfirm = ""
                                        showSecureShareDialog = true
                                    }
                                }, enabled = !busy) {
                                    Icon(Icons.Rounded.Share, "Share encrypted file", tint = VaultText)
                                }
                                IconButton(onClick = { pendingExport = entry; vaultActivity?.setSystemPickerPending(true); exportPicker.launch(entry.name) }, enabled = !busy) {
                                    Icon(Icons.Rounded.SaveAlt, "Decrypt and export", tint = VaultText)
                                }
                                IconButton(onClick = {
                                    val file = File(vaultDir(context), "${entry.id}.lvault")
                                    val tombstone = File(vaultDir(context), "${entry.id}.deleting")
                                    val stagedForDelete = !file.exists() || file.renameTo(tombstone)
                                    if (!stagedForDelete) {
                                        message = "Couldn't securely remove this encrypted file."
                                    } else {
                                        val updated = entries.filterNot { it.id == entry.id }
                                        if (saveVaultIndex(prefs, updated)) {
                                            entries = updated
                                            if (tombstone.exists() && !tombstone.delete()) message = "Removed from Vault, but encrypted storage cleanup is pending."
                                            else message = "Encrypted file permanently deleted."
                                        } else {
                                            if (tombstone.exists()) tombstone.renameTo(file)
                                            message = "Couldn't update the Vault index; please retry."
                                        }
                                    }
                                }, enabled = !busy) { Icon(Icons.Rounded.Delete, "Delete permanently", tint = LuoThemeColor(Color(0xFFFFA7A7))) }
                            }
                        }
                    }
                }
            }
            Text(message, color = VaultMuted, fontSize = 10.sp, modifier = Modifier.padding(vertical = 10.dp))
            retryPrivateFilePath?.let { retryPath ->
                OutlinedButton(onClick = { startImport(emptyList(), privateFilePath = retryPath) }, enabled = !busy, modifier = Modifier.fillMaxWidth()) {
                    Icon(Icons.Rounded.Refresh, null)
                    Spacer(Modifier.width(6.dp))
                    Text("Retry securing private capture")
                }
            }
            cleanupPrivateFilePath?.let { cleanupPath ->
                OutlinedButton(onClick = {
                    if (!busy) {
                        busy = true
                        Thread {
                            val cleaned = runCatching {
                                val file = File(cleanupPath)
                                !file.exists() || file.delete()
                            }.getOrDefault(false)
                            if (cleaned) {
                                val cameraPrefs = context.getSharedPreferences(CAMERA_PRIVATE_PREFS, Context.MODE_PRIVATE)
                                val edit = cameraPrefs.edit()
                                if (cameraPrefs.getString(PENDING_PRIVATE_PHOTO, null) == cleanupPath) edit.remove(PENDING_PRIVATE_PHOTO)
                                if (cameraPrefs.getString(PENDING_PRIVATE_VIDEO, null) == cleanupPath) edit.remove(PENDING_PRIVATE_VIDEO)
                                edit.commit()
                            }
                            ContextCompat.getMainExecutor(context).execute {
                                busy = false
                                if (cleaned) {
                                    cleanupPrivateFilePath = null
                                    message = "Original private capture securely removed. Encrypted Vault copy is kept."
                                } else {
                                    message = "Couldn't remove the original capture. It remains available for another cleanup attempt."
                                }
                            }
                        }.start()
                    }
                }, enabled = !busy, modifier = Modifier.fillMaxWidth()) {
                    Icon(Icons.Rounded.Delete, null)
                    Spacer(Modifier.width(6.dp))
                    Text("Retry plaintext cleanup")
                }
            }
            if (busy) LinearProgressIndicator(Modifier.fillMaxWidth(), color = VaultText)
            if (showSecureShareDialog) {
                AlertDialog(
                    onDismissRequest = { showSecureShareDialog = false; pendingSecureShare = null; secureSharePassphrase = ""; secureSharePassphraseConfirm = "" },
                    title = { Text("Create encrypted share") },
                    text = {
                        Column {
                            Text("The file is encrypted with a passphrase before it leaves Luo Vault. Send the passphrase to the recipient through a different channel.", color = VaultMuted, fontSize = 12.sp)
                            OutlinedTextField(value = secureSharePassphrase, onValueChange = { secureSharePassphrase = it.take(128) },
                                modifier = Modifier.fillMaxWidth().padding(top = 10.dp), singleLine = true,
                                visualTransformation = PasswordVisualTransformation(), placeholder = { Text("At least 12 characters") })
                            OutlinedTextField(value = secureSharePassphraseConfirm, onValueChange = { secureSharePassphraseConfirm = it.take(128) },
                                modifier = Modifier.fillMaxWidth().padding(top = 8.dp), singleLine = true,
                                visualTransformation = PasswordVisualTransformation(), placeholder = { Text("Confirm passphrase") })
                        }
                    },
                    confirmButton = {
                        TextButton(enabled = secureSharePassphrase.length >= 12 && secureSharePassphrase == secureSharePassphraseConfirm && pendingSecureShare != null, onClick = {
                            val entry = pendingSecureShare ?: return@TextButton
                            val secret = secureSharePassphrase
                            showSecureShareDialog = false
                            secureSharePassphrase = ""
                            secureSharePassphraseConfirm = ""
                            pendingSecureShare = null
                            busy = true
                            Thread {
                                val result = runCatching { createVaultEncryptedShare(context.applicationContext, entry, secret) }
                                ContextCompat.getMainExecutor(context).execute {
                                    busy = false
                                    result.onSuccess { file ->
                                        runCatching {
                                            val uri = FileProvider.getUriForFile(context, "${context.packageName}.provider", file)
                                            val shareIntent = Intent(Intent.ACTION_SEND).apply {
                                                type = "application/octet-stream"
                                                putExtra(Intent.EXTRA_STREAM, uri)
                                                clipData = ClipData.newUri(context.contentResolver, file.name, uri)
                                                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                            }
                                            context.startActivity(Intent.createChooser(shareIntent, "Share encrypted Luo Vault file"))
                                            message = "Encrypted share created. The recipient needs the separate passphrase to import it."
                                            Handler(Looper.getMainLooper()).postDelayed({ file.delete() }, 60 * 60 * 1000L)
                                        }.onFailure {
                                            file.delete()
                                            message = "Could not share the encrypted file: ${it.localizedMessage ?: "share error"}"
                                        }
                                    }.onFailure { message = "Encrypted share failed: ${it.localizedMessage ?: "security error"}" }
                                }
                            }.start()
                        }) { Text("Encrypt and share") }
                    },
                    dismissButton = { TextButton(onClick = { showSecureShareDialog = false; pendingSecureShare = null; secureSharePassphrase = ""; secureSharePassphraseConfirm = "" }) { Text("Cancel") } }
                )
            }
            if (showImportShareDialog) {
                AlertDialog(
                    onDismissRequest = { showImportShareDialog = false; pendingEncryptedShareUri = null; importSharePassphrase = "" },
                    title = { Text("Import encrypted share") },
                    text = {
                        Column {
                            Text("Enter the passphrase shared separately by the sender. The file is authenticated before it is added to your Vault.", color = VaultMuted, fontSize = 12.sp)
                            OutlinedTextField(value = importSharePassphrase, onValueChange = { importSharePassphrase = it.take(128) },
                                modifier = Modifier.fillMaxWidth().padding(top = 10.dp), singleLine = true,
                                visualTransformation = PasswordVisualTransformation(), placeholder = { Text("Share passphrase") })
                        }
                    },
                    confirmButton = {
                        TextButton(enabled = importSharePassphrase.length >= 12 && pendingEncryptedShareUri != null, onClick = {
                            val uri = pendingEncryptedShareUri ?: return@TextButton
                            val secret = importSharePassphrase
                            showImportShareDialog = false
                            importSharePassphrase = ""
                            pendingEncryptedShareUri = null
                            busy = true
                            Thread {
                                val result = runCatching { importVaultEncryptedShare(context.applicationContext, prefs, uri, secret) }
                                ContextCompat.getMainExecutor(context).execute {
                                    busy = false
                                    result.onSuccess { entry ->
                                        entries = runCatching { loadVaultIndex(prefs) }.getOrDefault(entries + entry)
                                        message = "Authenticated encrypted share imported: ${entry.name}"
                                    }.onFailure { message = "Import failed. No item was added: ${it.localizedMessage ?: "wrong passphrase or damaged file"}" }
                                }
                            }.start()
                        }) { Text("Decrypt and secure in Vault") }
                    },
                    dismissButton = { TextButton(onClick = { showImportShareDialog = false; pendingEncryptedShareUri = null; importSharePassphrase = "" }) { Text("Cancel") } }
                )
            }
        }
    }
}

private fun importVaultItems(
    context: Context,
    prefs: android.content.SharedPreferences,
    uris: List<Uri>,
    textTitle: String?,
    textBody: String?,
    privateFilePath: String?,
    onComplete: (List<VaultEntry>, Int, Int) -> Unit
) {
    Thread {
        val imported = mutableListOf<VaultEntry>()
        var privateFileToDelete: File? = null
        var failed = 0
        uris.forEach { uri ->
            runCatching {
                runCatching { context.contentResolver.takePersistableUriPermission(uri, android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION) }
                val name = queryName(context, uri).take(512)
                val id = UUID.randomUUID().toString()
                val destination = File(vaultDir(context), "$id.lvault")
                val input = context.contentResolver.openInputStream(uri) ?: error("Selected item is unavailable.")
                input.use { encryptInputStream(it, destination) }
                VaultEntry(id, name, destination.length())
            }.onSuccess { imported += it }.onFailure { failed++ }
        }
        if (textTitle != null) {
            runCatching {
                val id = UUID.randomUUID().toString()
                val destination = File(vaultDir(context), "$id.lvault")
                val bytes = (textBody.orEmpty()).toByteArray(Charsets.UTF_8)
                ByteArrayInputStream(bytes).use { encryptInputStream(it, destination) }
                VaultEntry(id, if (textTitle.endsWith(".txt", true)) textTitle else "$textTitle.txt", destination.length())
            }.onSuccess { imported += it }.onFailure { failed++ }
        }
        if (privateFilePath != null) {
            val privateFile = runCatching {
                val candidate = File(privateFilePath).canonicalFile
                val allowedParents = listOf(
                    context.cacheDir.canonicalFile,
                    File(context.filesDir, "private-captures").canonicalFile
                )
                val candidateParent = candidate.parentFile
                require(candidateParent != null && candidateParent in allowedParents && candidate.name.startsWith("luo-private-capture-")) {
                    "Private capture file is outside the allowed private folders."
                }
                candidate
            }.getOrNull()
            if (privateFile == null) {
                failed++
            } else {
                val safePrivateFile = requireNotNull(privateFile)
                runCatching {
                    val id = UUID.randomUUID().toString()
                    val destination = File(vaultDir(context), "$id.lvault")
                    FileInputStream(safePrivateFile).use { encryptInputStream(it, destination) }
                    VaultEntry(id, safePrivateFile.name.removePrefix("luo-private-capture-"), destination.length())
                }.onSuccess {
                    imported += it
                    privateFileToDelete = safePrivateFile
                }.onFailure { failed++ }
            }
        }
        val existing = runCatching { loadVaultIndex(prefs) }
        if (existing.isFailure) {
            imported.forEach { File(vaultDir(context), "${it.id}.lvault").delete() }
            ContextCompat.getMainExecutor(context).execute { onComplete(emptyList(), 0, failed + imported.size) }
            return@Thread
        }
        val merged = existing.getOrDefault(emptyList()) + imported
        val saved = saveVaultIndex(prefs, merged)
        ContextCompat.getMainExecutor(context).execute {
            if (saved) {
                privateFileToDelete?.let { privateFile ->
                    // Keep the durable Camera recovery marker until plaintext cleanup really succeeds.
                    // A failed delete must remain visible in Camera so the user can retry cleanup.
                    runCatching { if (privateFile.exists()) privateFile.delete() }
                    if (!privateFile.exists()) {
                        val cameraPrefs = context.getSharedPreferences(CAMERA_PRIVATE_PREFS, Context.MODE_PRIVATE)
                        val edit = cameraPrefs.edit()
                        if (cameraPrefs.getString(PENDING_PRIVATE_PHOTO, null) == privateFile.absolutePath) {
                            edit.remove(PENDING_PRIVATE_PHOTO)
                        }
                        if (cameraPrefs.getString(PENDING_PRIVATE_VIDEO, null) == privateFile.absolutePath) {
                            edit.remove(PENDING_PRIVATE_VIDEO)
                        }
                        edit.commit()
                    }
                }
                onComplete(merged, imported.size, failed)
            } else {
                imported.forEach { File(vaultDir(context), "${it.id}.lvault").delete() }
                // The index write failed, so keep the last successfully-read index in memory.
                // Re-reading here could throw on the main thread and crash the Vault screen.
                onComplete(existing.getOrDefault(emptyList()), 0, failed + imported.size)
            }
        }
    }.start()
}

private fun vaultDir(context: Context) = File(context.noBackupFilesDir, "luo-vault").apply { mkdirs() }

private fun vaultKey(): SecretKey = VaultKeyStore.getOrCreate()

private fun encryptUri(context: Context, uri: Uri, destination: File) {
    val input = context.contentResolver.openInputStream(uri) ?: error("Selected file is unavailable.")
    input.use { encryptInputStream(it, destination) }
}

private fun encryptInputStream(source: InputStream, destination: File) {
    val cipher = Cipher.getInstance("AES/GCM/NoPadding")
    cipher.init(Cipher.ENCRYPT_MODE, vaultKey())
    val iv = cipher.iv
    try {
        FileOutputStream(destination).use { raw ->
            raw.write(iv.size)
            raw.write(iv)
            CipherOutputStream(BufferedOutputStream(raw), cipher).use { encrypted -> source.copyTo(encrypted, 64 * 1024) }
        }
    } catch (error: Throwable) {
        destination.delete()
        throw error
    }
}

private fun decryptToCacheFile(context: Context, entry: VaultEntry): File {
    val directory = File(context.cacheDir, "vault-share").apply { mkdirs() }
    val extension = entry.name.substringAfterLast('.', "bin").lowercase().filter { it.isLetterOrDigit() }.take(8).ifBlank { "bin" }
    val outputFile = File.createTempFile("luo-vault-share-", ".$extension", directory)
    try {
        val source = File(vaultDir(context), "${entry.id}.lvault")
        FileInputStream(source).use { raw ->
            val ivSize = raw.read()
            require(ivSize in 12..16) { "Encrypted file header is invalid." }
            val iv = ByteArray(ivSize)
            var offset = 0
            while (offset < ivSize) {
                val count = raw.read(iv, offset, ivSize - offset)
                require(count > 0) { "Encrypted file is incomplete." }
                offset += count
            }
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, vaultKey(), GCMParameterSpec(128, iv))
            FileOutputStream(outputFile).use { out ->
                AuthenticatedCipherInputStream(BufferedInputStream(raw), cipher).use { decrypted -> decrypted.copyTo(out, 64 * 1024) }
            }
        }
        return outputFile
    } catch (error: Throwable) {
        outputFile.delete()
        throw error
    }
}

private fun decryptToUri(context: Context, entry: VaultEntry, destination: Uri) {
    val source = File(vaultDir(context), "${entry.id}.lvault")
    val verifiedPlaintext = File.createTempFile("vault-verified-", ".tmp", context.cacheDir)
    try {
        FileInputStream(source).use { raw ->
            val ivSize = raw.read()
            require(ivSize in 12..16) { "Encrypted file header is invalid." }
            val iv = ByteArray(ivSize)
            var offset = 0
            while (offset < ivSize) {
                val count = raw.read(iv, offset, ivSize - offset)
                require(count > 0) { "Encrypted file is incomplete." }
                offset += count
            }
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, vaultKey(), GCMParameterSpec(128, iv))
            FileOutputStream(verifiedPlaintext).use { plainOut ->
                AuthenticatedCipherInputStream(BufferedInputStream(raw), cipher).use { decrypted ->
                    decrypted.copyTo(plainOut, 64 * 1024)
                }
            }
        }
        // GCM authentication is verified only at end-of-stream. Never expose plaintext before it succeeds.
        val output = context.contentResolver.openOutputStream(destination, "wt") ?: error("Destination is not writable.")
        output.use { out -> FileInputStream(verifiedPlaintext).use { it.copyTo(out, 64 * 1024) } }
    } finally {
        verifiedPlaintext.delete()
    }
}

private fun queryName(context: Context, uri: Uri): String = runCatching {
    context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
        if (it.moveToFirst()) it.getString(0) else null
    }
}.getOrNull()?.takeIf { it.isNotBlank() } ?: "Private file"

private fun loadVaultIndex(prefs: android.content.SharedPreferences): List<VaultEntry> {
    val array = JSONArray(prefs.getString("entries", "[]"))
    val seen = mutableSetOf<String>()
    return (0 until array.length()).map { index ->
        val item = array.getJSONObject(index)
        val id = item.getString("id")
        val name = item.getString("name")
        require(id.matches(Regex("[A-Za-z0-9-]{1,80}")) && seen.add(id)) { "Vault index contains an invalid or duplicate ID." }
        require(name.isNotBlank() && name.length <= 512) { "Vault index contains an invalid name." }
        VaultEntry(id, name, item.optLong("size").coerceAtLeast(0))
    }
}

private fun saveVaultIndex(prefs: android.content.SharedPreferences, entries: List<VaultEntry>): Boolean {
    val array = JSONArray()
    entries.forEach { array.put(JSONObject().put("id", it.id).put("name", it.name).put("size", it.size)) }
    return prefs.edit().putString("entries", array.toString()).commit()
}

private fun createVaultEncryptedShare(context: Context, entry: VaultEntry, passphrase: String): File {
    require(passphrase.length >= 12) { "Use a passphrase of at least 12 characters." }
    val source = File(vaultDir(context), entry.id + ".lvault")
    require(source.isFile) { "Vault source file is missing." }
    val directory = File(context.cacheDir, "vault-share").apply { mkdirs() }
    val destination = File.createTempFile("luo-vault-encrypted-", ".luoshare", directory)
    try {
        FileInputStream(source).use { raw ->
            val ivSize = raw.read()
            require(ivSize in 12..16) { "Vault encryption header is invalid." }
            val iv = ByteArray(ivSize)
            var offset = 0
            while (offset < ivSize) {
                val count = raw.read(iv, offset, ivSize - offset)
                require(count > 0) { "Vault item is incomplete." }
                offset += count
            }
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, vaultKey(), GCMParameterSpec(128, iv))
            AuthenticatedCipherInputStream(BufferedInputStream(raw), cipher).use { decrypted ->
                FileOutputStream(destination).use { output ->
                    VaultShareCrypto.encrypt(decrypted, output, passphrase, entry.name)
                }
            }
        }
        return destination
    } catch (error: Throwable) {
        destination.delete()
        throw error
    }
}

private fun importVaultEncryptedShare(
    context: Context,
    prefs: android.content.SharedPreferences,
    uri: Uri,
    passphrase: String
): VaultEntry {
    require(passphrase.length >= 12) { "The share passphrase is too short." }
    val verified = File.createTempFile("vault-share-verified-", ".tmp", context.cacheDir)
    var destination: File? = null
    try {
        val input = context.contentResolver.openInputStream(uri) ?: error("Encrypted share is unavailable.")
        val name = input.use { VaultShareCrypto.decryptToFile(it, verified, passphrase) }
        val safeName = name.replace('/', '_').replace('\\', '_')
            .filter { it >= ' ' && it != '\u007f' }.trim().take(512).ifBlank { "Shared private file" }
        val existing = loadVaultIndex(prefs)
        val id = UUID.randomUUID().toString()
        val stagedDestination = File(vaultDir(context), id + ".lvault")
        destination = stagedDestination
        FileInputStream(verified).use { payload -> encryptInputStream(payload, stagedDestination) }
        val entry = VaultEntry(id, safeName, stagedDestination.length())
        val updated = existing + entry
        check(saveVaultIndex(prefs, updated)) { "Could not update the Vault index." }
        return entry
    } catch (error: Throwable) {
        destination?.delete()
        throw error
    } finally {
        verified.delete()
    }
}

private fun formatVaultSize(bytes: Long) = when {
    bytes < 1024 -> "$bytes B"
    bytes < 1024 * 1024 -> "${bytes / 1024} KB"
    else -> String.format("%.1f MB", bytes / (1024f * 1024f))
}
