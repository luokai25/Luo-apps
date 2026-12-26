package com.luo.apps

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import org.json.JSONArray
import org.json.JSONObject
import java.io.*
import java.security.SecureRandom
import java.security.KeyStore
import java.util.UUID
import javax.crypto.Cipher
import javax.crypto.CipherInputStream
import javax.crypto.CipherOutputStream
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

private val PasswordBg get() = LuoPalette.background
private val PasswordText get() = LuoPalette.text
private val PasswordMuted get() = LuoPalette.muted
private val PasswordVaultFileLock = Any()
private data class PasswordMeta(val id: String, val title: String)
private data class PasswordRecord(
    val id: String,
    val title: String,
    val username: String,
    val password: String,
    val website: String,
    val notes: String
)

class PasswordVaultActivity : ComponentActivity() {
    private var needsReauthentication = false

    override fun onStop() {
        super.onStop()
        if (!isChangingConfigurations) needsReauthentication = true
    }

    override fun onResume() {
        super.onResume()
        if (needsReauthentication) {
            needsReauthentication = false
            if (AppLockPrefs.hasPin(this) || AppLockPrefs.isEnabled(this)) {
                startActivity(Intent(this, AppLockActivity::class.java).putExtra(AppLockActivity.EXTRA_TARGET, PasswordVaultActivity::class.java.simpleName))
                finish()
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE)
        recoverPasswordFileTransactions(this)
        setContent {
            MaterialTheme(colorScheme = darkColorScheme(background = PasswordBg, surface = LuoPalette.surface, primary = PasswordText)) {
                PasswordVaultScreen(onBack = { finish() })
            }
        }
    }
}

@Composable
private fun PasswordVaultScreen(onBack: () -> Unit) {
    val context = androidx.compose.ui.platform.LocalContext.current.applicationContext
    val prefs = remember { context.getSharedPreferences("luo_vault_password_index", Context.MODE_PRIVATE) }
    val initialIndex = remember { runCatching { loadPasswordMeta(prefs) } }
    var records by remember { mutableStateOf(initialIndex.getOrDefault(emptyList())) }
    var search by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var message by remember {
        mutableStateOf(initialIndex.exceptionOrNull()?.let {
            "Password index couldn't be read. No records were deleted; restore from a recovery backup if needed."
        } ?: "Credentials are encrypted at rest on this device.")
    }
    var editing by remember { mutableStateOf<PasswordRecord?>(null) }
    var showEditor by remember { mutableStateOf(false) }
    var detail by remember { mutableStateOf<PasswordRecord?>(null) }
    var revealPassword by remember { mutableStateOf(false) }

    fun saveRecord(record: PasswordRecord) {
        if (busy) return
        busy = true
        Thread {
            val result = runCatching { synchronized(PasswordVaultFileLock) {
                val directory = passwordVaultDir(context)
                val file = File(directory, "${record.id}.lvpwd")
                val staged = File.createTempFile("password-", ".stage", directory)
                val previous = File(directory, "${record.id}.previous")
                var movedPrevious = false
                try {
                    encryptPasswordRecord(record, staged)
                    val current = loadPasswordMeta(prefs).filterNot { it.id == record.id } + PasswordMeta(record.id, record.title)
                    if (file.exists()) {
                        check(file.renameTo(previous)) { "Couldn't stage the previous credential safely." }
                        movedPrevious = true
                    }
                    check(staged.renameTo(file)) { "Couldn't install the encrypted credential." }
                    try {
                        check(savePasswordMeta(prefs, current)) { "Couldn't save the password index." }
                    } catch (error: Throwable) {
                        file.delete()
                        if (movedPrevious) previous.renameTo(file)
                        throw error
                    }
                    previous.delete()
                    current
                } finally {
                    staged.delete()
                    if (movedPrevious && previous.exists() && !file.exists()) previous.renameTo(file)
                }
            } }
            ContextCompat.getMainExecutor(context).execute {
                busy = false
                result.onSuccess {
                    records = it
                    message = "Encrypted credential saved."
                    showEditor = false
                    editing = null
                }.onFailure {
                    message = "Couldn't save credential: ${it.localizedMessage ?: "storage error"}"
                }
            }
        }.start()
    }

    fun openRecord(meta: PasswordMeta) {
        if (busy) return
        busy = true
        Thread {
            val result = runCatching { decryptPasswordRecord(context, meta.id) }
            ContextCompat.getMainExecutor(context).execute {
                busy = false
                result.onSuccess { detail = it; revealPassword = false }
                    .onFailure { message = "Couldn't decrypt this entry. Check Vault key availability." }
            }
        }.start()
    }

    fun deleteRecord(record: PasswordRecord) {
        synchronized(PasswordVaultFileLock) {
        val directory = passwordVaultDir(context)
        val file = File(directory, "${record.id}.lvpwd")
        val tombstone = File(directory, "${record.id}.deleting")
        val updated = records.filterNot { it.id == record.id }
        val staged = !file.exists() || file.renameTo(tombstone)
        if (!staged) {
            message = "Couldn't safely stage this credential for deletion."
            return
        }
        if (savePasswordMeta(prefs, updated)) {
            records = updated
            tombstone.delete()
            detail = null
            message = "Credential permanently deleted."
        } else {
            if (tombstone.exists()) tombstone.renameTo(file)
            message = "Couldn't update the password index; credential was restored."
        }
        }
    }

    val visible = records.filter { it.title.contains(search, true) }
    LuoGlassBackdrop {
        Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().imePadding().padding(horizontal = 18.dp)) {
            Row(Modifier.fillMaxWidth().padding(top = 12.dp, bottom = 18.dp), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onBack) { Icon(Icons.Rounded.ArrowBack, "Back", tint = PasswordText) }
                Column(Modifier.weight(1f).padding(start = 8.dp)) {
                    Text("PASSWORD VAULT", color = PasswordText, fontSize = 13.sp, fontWeight = FontWeight.Bold, letterSpacing = 2.sp)
                    Text("Private credentials · encrypted", color = PasswordMuted, fontSize = 11.sp)
                }
                IconButton(onClick = { editing = null; showEditor = true }, enabled = !busy) {
                    Icon(Icons.Rounded.Add, "Add password", tint = PasswordText)
                }
            }
            LuoGlassPanel(Modifier.fillMaxWidth()) {
                Row(Modifier.padding(15.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Rounded.Key, null, tint = PasswordText, modifier = Modifier.size(28.dp))
                    Column(Modifier.weight(1f).padding(start = 12.dp)) {
                        Text("Encrypted password store", color = PasswordText, fontWeight = FontWeight.SemiBold)
                        Text("No credentials are stored in readable preferences.", color = PasswordMuted, fontSize = 10.sp)
                    }
                    Text(records.size.toString(), color = PasswordText, fontSize = 22.sp)
                }
            }
            OutlinedTextField(
                value = search, onValueChange = { search = it }, singleLine = true,
                modifier = Modifier.fillMaxWidth().padding(top = 14.dp, bottom = 12.dp),
                placeholder = { Text("Search services", color = PasswordMuted) },
                leadingIcon = { Icon(Icons.Rounded.Search, null, tint = PasswordMuted) }
            )
            if (visible.isEmpty()) {
                Column(Modifier.weight(1f).fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                    Icon(Icons.Rounded.Key, null, tint = PasswordMuted, modifier = Modifier.size(48.dp))
                    Text(if (records.isEmpty()) "Your password vault is empty" else "No matching credentials", color = PasswordText, fontSize = 17.sp, modifier = Modifier.padding(top = 12.dp))
                    Text(if (records.isEmpty()) "Store logins securely in your encrypted Vault." else "Try another service name.", color = PasswordMuted, fontSize = 12.sp)
                    if (records.isEmpty()) Button(onClick = { editing = null; showEditor = true }, modifier = Modifier.padding(top = 16.dp)) { Text("Add first password") }
                }
            } else {
                LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp), contentPadding = PaddingValues(bottom = 16.dp)) {
                    items(visible, key = { it.id }) { item ->
                        LuoGlassPanel(Modifier.fillMaxWidth().clickable(enabled = !busy) { openRecord(item) }) {
                            Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                                Icon(Icons.Rounded.Language, null, tint = PasswordText, modifier = Modifier.size(25.dp))
                                Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                                    Text(item.title, color = PasswordText, fontWeight = FontWeight.Medium, fontSize = 14.sp)
                                    Text("Encrypted credential", color = PasswordMuted, fontSize = 10.sp)
                                }
                                Icon(Icons.Rounded.ChevronRight, null, tint = PasswordMuted)
                            }
                        }
                    }
                }
            }
            Text(message, color = PasswordMuted, fontSize = 10.sp, modifier = Modifier.padding(vertical = 10.dp))
            if (busy) LinearProgressIndicator(Modifier.fillMaxWidth(), color = PasswordText)
        }
    }

    if (showEditor) {
        PasswordEditorDialog(
            initial = editing,
            onDismiss = { showEditor = false; editing = null },
            onSave = ::saveRecord
        )
    }
    detail?.let { record ->
        AlertDialog(
            onDismissRequest = { detail = null; revealPassword = false },
            title = { Text(record.title) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(9.dp)) {
                    if (record.website.isNotBlank()) Text(record.website, color = PasswordMuted, fontSize = 11.sp)
                    CredentialValue("Username", record.username, onCopy = { copySensitiveText(context, it) })
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text("Password", color = PasswordMuted, fontSize = 10.sp)
                            Text(if (revealPassword) record.password else "••••••••••••", color = PasswordText, fontSize = 14.sp)
                        }
                        IconButton(onClick = { revealPassword = !revealPassword }) {
                            Icon(if (revealPassword) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility, "Toggle password visibility")
                        }
                        IconButton(onClick = { copySensitiveText(context, record.password); Toast.makeText(context, "Copied · clipboard clears in 30 seconds", Toast.LENGTH_SHORT).show() }) {
                            Icon(Icons.Rounded.ContentCopy, "Copy password")
                        }
                    }
                    if (record.notes.isNotBlank()) Text(record.notes, color = PasswordMuted, fontSize = 12.sp)
                }
            },
            confirmButton = {
                TextButton(onClick = { editing = record; detail = null; showEditor = true }) { Text("Edit") }
            },
            dismissButton = {
                Row {
                    TextButton(onClick = { deleteRecord(record) }) { Text("Delete", color = LuoThemeColor(Color(0xFFFF9B9B))) }
                    TextButton(onClick = { detail = null; revealPassword = false }) { Text("Close") }
                }
            }
        )
    }
}

@Composable
private fun CredentialValue(label: String, value: String, onCopy: (String) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(label, color = PasswordMuted, fontSize = 10.sp)
            Text(value.ifBlank { "Not set" }, color = PasswordText, fontSize = 13.sp)
        }
        IconButton(onClick = { onCopy(value) }, enabled = value.isNotBlank()) {
            Icon(Icons.Rounded.ContentCopy, "Copy $label")
        }
    }
}

@Composable
private fun PasswordEditorDialog(
    initial: PasswordRecord?,
    onDismiss: () -> Unit,
    onSave: (PasswordRecord) -> Unit
) {
    var title by remember(initial?.id) { mutableStateOf(initial?.title.orEmpty()) }
    var username by remember(initial?.id) { mutableStateOf(initial?.username.orEmpty()) }
    var password by remember(initial?.id) { mutableStateOf(initial?.password.orEmpty()) }
    var website by remember(initial?.id) { mutableStateOf(initial?.website.orEmpty()) }
    var notes by remember(initial?.id) { mutableStateOf(initial?.notes.orEmpty()) }
    var showPassword by remember { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (initial == null) "Add credential" else "Edit credential") },
        text = {
            Column(Modifier.fillMaxWidth().heightIn(max = 480.dp), verticalArrangement = Arrangement.spacedBy(7.dp)) {
                OutlinedTextField(title, { title = it.take(80) }, singleLine = true, label = { Text("Service / website name *") })
                OutlinedTextField(website, { website = it.take(240) }, singleLine = true, label = { Text("Website URL") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri))
                OutlinedTextField(username, { username = it.take(240) }, singleLine = true, label = { Text("Username / email") })
                OutlinedTextField(
                    password, { password = it.take(512) }, singleLine = true, label = { Text("Password *") },
                    visualTransformation = if (showPassword) VisualTransformation.None else PasswordVisualTransformation(),
                    trailingIcon = { IconButton(onClick = { showPassword = !showPassword }) { Icon(if (showPassword) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility, "Toggle password visibility") } }
                )
                TextButton(onClick = { password = generateVaultPassword(); showPassword = true }) {
                    Icon(Icons.Rounded.AutoAwesome, null)
                    Spacer(Modifier.width(5.dp))
                    Text("Generate strong password")
                }
                OutlinedTextField(notes, { notes = it.take(2000) }, label = { Text("Private notes") }, minLines = 2, maxLines = 4)
            }
        },
        confirmButton = {
            TextButton(enabled = title.isNotBlank() && password.isNotBlank(), onClick = {
                onSave(PasswordRecord(initial?.id ?: UUID.randomUUID().toString(), title.trim(), username.trim(), password, website.trim(), notes.trim()))
            }) { Text("Save encrypted") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
    )
}

private fun recoverPasswordFileTransactions(context: Context) {
    synchronized(PasswordVaultFileLock) {
        val directory = passwordVaultDir(context)
        val prefs = context.getSharedPreferences("luo_vault_password_index", Context.MODE_PRIVATE)
        val indexed = runCatching { loadPasswordMeta(prefs).map { it.id }.toSet() }.getOrNull()
            ?: return@synchronized
        directory.listFiles()?.forEach { file ->
            when {
                file.name.endsWith(".deleting") -> {
                    val id = file.name.removeSuffix(".deleting")
                    val original = File(directory, "$id.lvpwd")
                    if (id in indexed && !original.exists()) file.renameTo(original) else file.delete()
                }
                file.name.endsWith(".previous") -> {
                    val id = file.name.removeSuffix(".previous")
                    val original = File(directory, "$id.lvpwd")
                    if (!original.exists()) file.renameTo(original) else file.delete()
                }
                file.name.endsWith(".stage") -> file.delete()
            }
        }
    }
}

private fun passwordVaultDir(context: Context) = File(context.noBackupFilesDir, "luo-vault/passwords").apply { mkdirs() }

private fun passwordVaultKey(): SecretKey = VaultKeyStore.getOrCreate()

private fun encryptPasswordRecord(record: PasswordRecord, destination: File) {
    val cipher = Cipher.getInstance("AES/GCM/NoPadding")
    cipher.init(Cipher.ENCRYPT_MODE, passwordVaultKey())
    try {
        FileOutputStream(destination).use { raw ->
            raw.write(cipher.iv.size)
            raw.write(cipher.iv)
            CipherOutputStream(raw, cipher).use { encrypted ->
                val json = JSONObject().put("id", record.id).put("title", record.title).put("username", record.username)
                    .put("password", record.password).put("website", record.website).put("notes", record.notes)
                encrypted.write(json.toString().toByteArray(Charsets.UTF_8))
            }
        }
    } catch (error: Throwable) {
        destination.delete()
        throw error
    }
}

private fun decryptPasswordRecord(context: Context, id: String): PasswordRecord {
    val file = File(passwordVaultDir(context), "$id.lvpwd")
    FileInputStream(file).use { raw ->
        val ivSize = raw.read()
        require(ivSize in 12..16) { "Credential file is damaged." }
        val iv = ByteArray(ivSize)
        var offset = 0
        while (offset < ivSize) {
            val count = raw.read(iv, offset, ivSize - offset)
            require(count > 0) { "Credential file is incomplete." }
            offset += count
        }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, passwordVaultKey(), GCMParameterSpec(128, iv))
        val bytes = ByteArrayOutputStream()
        CipherInputStream(BufferedInputStream(raw), cipher).use { it.copyTo(bytes) }
        val json = JSONObject(bytes.toString("UTF-8"))
        return PasswordRecord(
            json.getString("id"), json.getString("title"), json.optString("username"),
            json.getString("password"), json.optString("website"), json.optString("notes")
        )
    }
}

private fun loadPasswordMeta(prefs: android.content.SharedPreferences): List<PasswordMeta> {
    val array = JSONArray(prefs.getString("entries", "[]"))
    val seen = mutableSetOf<String>()
    return (0 until array.length()).map { index ->
        val item = array.getJSONObject(index)
        val id = item.getString("id")
        val title = item.getString("title")
        require(id.matches(Regex("[A-Za-z0-9-]{1,80}")) && seen.add(id)) { "Password index contains an invalid or duplicate ID." }
        require(title.isNotBlank() && title.length <= 80) { "Password index contains an invalid title." }
        PasswordMeta(id, title)
    }
}

private fun savePasswordMeta(prefs: android.content.SharedPreferences, entries: List<PasswordMeta>): Boolean {
    val array = JSONArray()
    entries.forEach { array.put(JSONObject().put("id", it.id).put("title", it.title)) }
    return prefs.edit().putString("entries", array.toString()).commit()
}

private fun copySensitiveText(context: Context, value: String) {
    if (value.isBlank()) return
    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
    val token = java.util.UUID.randomUUID().toString()
    clipboard.setPrimaryClip(ClipData.newPlainText("Luo Vault $token", value))
    Handler(Looper.getMainLooper()).postDelayed({
        val currentLabel = runCatching { clipboard.primaryClipDescription?.label?.toString() }.getOrNull()
        if (currentLabel == "Luo Vault $token") {
            if (android.os.Build.VERSION.SDK_INT >= 28) clipboard.clearPrimaryClip()
            else clipboard.setPrimaryClip(ClipData.newPlainText("", ""))
        }
    }, 30_000)
}

private fun generateVaultPassword(length: Int = 24): String {
    val random = SecureRandom()
    val groups = listOf(
        "ABCDEFGHJKLMNPQRSTUVWXYZ",
        "abcdefghijkmnopqrstuvwxyz",
        "23456789",
        "!@#$%&*()-_=+[]{}?"
    )
    val all = groups.joinToString("")
    val chars = ArrayList<Char>(length)
    groups.forEach { group -> chars += group[random.nextInt(group.length)] }
    while (chars.size < length) chars += all[random.nextInt(all.length)]
    for (index in chars.lastIndex downTo 1) {
        val swap = random.nextInt(index + 1)
        val current = chars[index]
        chars[index] = chars[swap]
        chars[swap] = current
    }
    return chars.joinToString("")
}
