package com.luo.apps

import android.content.Context
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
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
import org.json.JSONArray
import org.json.JSONObject
import java.io.*
import java.util.UUID
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream
import javax.crypto.Cipher
import javax.crypto.CipherInputStream
import javax.crypto.CipherOutputStream
import javax.crypto.SecretKey
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

private val RecoveryBg get() = LuoPalette.background
private val RecoveryText get() = LuoPalette.text
private val RecoveryMuted get() = LuoPalette.muted
private val RecoveryMagic = "LUOVLT01".toByteArray(Charsets.US_ASCII)
private const val RecoveryIterations = 250_000
private const val RecoveryMaxBytes = 512L * 1024L * 1024L

class VaultRecoveryActivity : ComponentActivity() {
    private var systemPickerPending = false
    private var needsReauthentication = false

    fun setSystemPickerPending(pending: Boolean) { systemPickerPending = pending }

    override fun onStop() {
        super.onStop()
        if (!systemPickerPending && !isChangingConfigurations) needsReauthentication = true
    }

    override fun onResume() {
        super.onResume()
        if (needsReauthentication) {
            needsReauthentication = false
            if (AppLockPrefs.hasPin(this) || AppLockPrefs.isEnabled(this)) {
                startActivity(android.content.Intent(this, AppLockActivity::class.java).putExtra(AppLockActivity.EXTRA_TARGET, VaultRecoveryActivity::class.java.simpleName))
                finish()
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE)
        cacheDir.listFiles()?.filter { it.name.startsWith("luo-recovery-") && System.currentTimeMillis() - it.lastModified() > 60 * 60 * 1000L }
            ?.forEach { runCatching { it.deleteRecursively() } }
        setContent {
            MaterialTheme(colorScheme = darkColorScheme(background = RecoveryBg, surface = LuoPalette.surface, primary = RecoveryText)) {
                VaultRecoveryScreen(onBack = { finish() })
            }
        }
    }
}

@Composable
private fun VaultRecoveryScreen(onBack: () -> Unit) {
    val activityContext = androidx.compose.ui.platform.LocalContext.current
    val context = activityContext.applicationContext
    val recoveryActivity = remember(activityContext) { VaultIntents.findActivity(activityContext) as? VaultRecoveryActivity }
    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf("Create a portable encrypted backup or restore one on this device.") }
    var showExportPrompt by remember { mutableStateOf(false) }
    var showImportPrompt by remember { mutableStateOf(false) }
    var passphrase by remember { mutableStateOf("") }
    var confirmation by remember { mutableStateOf("") }
    var restoreUri by remember { mutableStateOf<Uri?>(null) }

    val exportPicker = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { uri ->
        recoveryActivity?.setSystemPickerPending(false)
        val secret = passphrase
        passphrase = ""
        confirmation = ""
        if (uri != null && secret.length >= 12) {
            busy = true
            Thread {
                val result = runCatching { createRecoveryBackup(context, uri, secret) }
                ContextCompat.getMainExecutor(context).execute {
                    busy = false
                    message = result.fold(
                        { "Encrypted recovery backup created. Keep the passphrase separate from the backup file." },
                        { "Backup failed: ${it.localizedMessage ?: "storage or encryption error"}" }
                    )
                }
            }.start()
        }
    }

    val importPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        recoveryActivity?.setSystemPickerPending(false)
        if (uri != null) {
            runCatching { context.contentResolver.takePersistableUriPermission(uri, android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION) }
            restoreUri = uri
            passphrase = ""
            showImportPrompt = true
        }
    }

    LuoGlassBackdrop {
        Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().imePadding().padding(horizontal = 20.dp)) {
            Row(Modifier.fillMaxWidth().padding(top = 12.dp, bottom = 18.dp), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onBack) { Icon(Icons.Rounded.ArrowBack, "Back", tint = RecoveryText) }
                Column(Modifier.weight(1f).padding(start = 8.dp)) {
                    Text("VAULT RECOVERY", color = RecoveryText, fontSize = 13.sp, fontWeight = FontWeight.Bold, letterSpacing = 2.sp)
                    Text("Portable encrypted backup", color = RecoveryMuted, fontSize = 11.sp)
                }
                Icon(Icons.Rounded.Shield, null, tint = RecoveryText, modifier = Modifier.size(25.dp))
            }
            LuoGlassPanel(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(17.dp)) {
                    Icon(Icons.Rounded.Security, null, tint = RecoveryText, modifier = Modifier.size(32.dp))
                    Text("Your recovery key is your responsibility", color = RecoveryText, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(top = 12.dp))
                    Text(
                        "The backup is encrypted with a passphrase you choose. Luo does not store or receive it. If you lose the passphrase, the backup cannot be restored.",
                        color = RecoveryMuted, fontSize = 12.sp, lineHeight = 18.sp, modifier = Modifier.padding(top = 6.dp)
                    )
                }
            }
            LuoGlassPanel(Modifier.fillMaxWidth().padding(top = 12.dp)) {
                Column(Modifier.padding(16.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Rounded.Backup, null, tint = RecoveryText)
                        Text("Create recovery backup", color = RecoveryText, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(start = 10.dp))
                    }
                    Text("Packages your encrypted files and password records into one passphrase-protected file that can be restored on another device.", color = RecoveryMuted, fontSize = 11.sp, modifier = Modifier.padding(top = 7.dp))
                    Button(onClick = { passphrase = ""; confirmation = ""; showExportPrompt = true }, enabled = !busy, modifier = Modifier.fillMaxWidth().padding(top = 12.dp)) {
                        Text("Create encrypted backup")
                    }
                }
            }
            LuoGlassPanel(Modifier.fillMaxWidth().padding(top = 10.dp)) {
                Column(Modifier.padding(16.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Rounded.Restore, null, tint = RecoveryText)
                        Text("Restore a recovery backup", color = RecoveryText, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(start = 10.dp))
                    }
                    Text("Decrypts and verifies the entire backup before importing anything. Existing Vault items are kept; duplicate IDs are safely reassigned.", color = RecoveryMuted, fontSize = 11.sp, modifier = Modifier.padding(top = 7.dp))
                    OutlinedButton(onClick = { recoveryActivity?.setSystemPickerPending(true); importPicker.launch(arrayOf("application/octet-stream", "*/*")) }, enabled = !busy, modifier = Modifier.fillMaxWidth().padding(top = 12.dp)) {
                        Text("Choose backup file")
                    }
                }
            }
            Spacer(Modifier.weight(1f))
            Text(message, color = RecoveryMuted, fontSize = 11.sp, lineHeight = 16.sp, modifier = Modifier.padding(vertical = 12.dp))
            if (busy) LinearProgressIndicator(Modifier.fillMaxWidth(), color = RecoveryText)
        }
    }

    if (showExportPrompt) {
        AlertDialog(
            onDismissRequest = { showExportPrompt = false; passphrase = ""; confirmation = "" },
            title = { Text("Set recovery passphrase") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Use at least 12 characters. A long unique phrase is best. You will need this exact phrase to restore the backup.", fontSize = 12.sp)
                    OutlinedTextField(passphrase, { passphrase = it.take(128) }, singleLine = true, label = { Text("Recovery passphrase") }, visualTransformation = PasswordVisualTransformation())
                    OutlinedTextField(confirmation, { confirmation = it.take(128) }, singleLine = true, label = { Text("Confirm passphrase") }, visualTransformation = PasswordVisualTransformation())
                }
            },
            confirmButton = {
                TextButton(enabled = passphrase.length >= 12 && passphrase == confirmation && !busy, onClick = {
                    showExportPrompt = false
                    recoveryActivity?.setSystemPickerPending(true)
                    exportPicker.launch("Luo-Vault-Recovery.lvr")
                }) { Text("Continue") }
            },
            dismissButton = { TextButton(onClick = { showExportPrompt = false; passphrase = ""; confirmation = "" }) { Text("Cancel") } }
        )
    }

    if (showImportPrompt) {
        AlertDialog(
            onDismissRequest = { showImportPrompt = false; passphrase = ""; restoreUri = null },
            title = { Text("Restore encrypted backup") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Enter the exact recovery passphrase used when this backup was created.", fontSize = 12.sp)
                    OutlinedTextField(passphrase, { passphrase = it.take(128) }, singleLine = true, label = { Text("Recovery passphrase") }, visualTransformation = PasswordVisualTransformation())
                }
            },
            confirmButton = {
                TextButton(enabled = passphrase.length >= 12 && restoreUri != null && !busy, onClick = {
                    val uri = restoreUri ?: return@TextButton
                    val secret = passphrase
                    showImportPrompt = false
                    passphrase = ""
                    restoreUri = null
                    busy = true
                    Thread {
                        val result = runCatching { restoreRecoveryBackup(context, uri, secret) }
                        ContextCompat.getMainExecutor(context).execute {
                            busy = false
                            message = result.fold(
                                { "Restored ${it.first} file(s) and ${it.second} password record(s)." },
                                { "Restore failed. The backup was not imported: ${it.localizedMessage ?: "wrong passphrase or damaged file"}" }
                            )
                        }
                    }.start()
                }) { Text("Verify and restore") }
            },
            dismissButton = { TextButton(onClick = { showImportPrompt = false; passphrase = ""; restoreUri = null }) { Text("Cancel") } }
        )
    }
}

private data class RecoveryFile(val id: String, val name: String, val size: Long)
private data class RecoveryPassword(val id: String, val title: String)

private fun createRecoveryBackup(context: Context, destination: Uri, passphrase: String) {
    val vaultPrefs = context.getSharedPreferences("luo_vault_index", Context.MODE_PRIVATE)
    val passwordPrefs = context.getSharedPreferences("luo_vault_password_index", Context.MODE_PRIVATE)
    val files = loadRecoveryFiles(vaultPrefs)
    val passwords = loadRecoveryPasswords(passwordPrefs)
    require(files.size + passwords.size <= 2000) { "Vault contains too many records for one recovery backup." }
    val manifest = JSONObject().put("format", 1)
    val fileArray = JSONArray()
    files.forEach { fileArray.put(JSONObject().put("id", it.id).put("name", it.name).put("size", it.size)) }
    val passwordArray = JSONArray()
    passwords.forEach { passwordArray.put(JSONObject().put("id", it.id).put("title", it.title)) }
    manifest.put("files", fileArray).put("passwords", passwordArray)
    val manifestBytes = manifest.toString().toByteArray(Charsets.UTF_8)
    require(manifestBytes.size <= 2 * 1024 * 1024) { "Recovery manifest exceeds the 2 MB safety limit." }

    var estimatedBytes = 0L
    files.forEach { entry ->
        val source = File(File(context.noBackupFilesDir, "luo-vault"), "${entry.id}.lvault")
        require(source.isFile) { "Vault file is missing: ${entry.name}" }
        estimatedBytes += source.length()
    }
    passwords.forEach { entry ->
        val record = File(File(context.noBackupFilesDir, "luo-vault/passwords"), "${entry.id}.lvpwd")
        require(record.isFile) { "Password record is missing: ${entry.title}" }
        estimatedBytes += record.length()
    }
    require(estimatedBytes <= RecoveryMaxBytes) { "Vault contents exceed the 512 MB recovery-backup limit." }

    val salt = ByteArray(16).also { java.security.SecureRandom().nextBytes(it) }
    val key = recoveryKey(passphrase, salt)
    val cipher = Cipher.getInstance("AES/GCM/NoPadding")
    cipher.init(Cipher.ENCRYPT_MODE, key)
    val iv = cipher.iv
    val output = context.contentResolver.openOutputStream(destination, "wt") ?: error("Backup destination is not writable.")
    try {
        output.use { raw ->
            raw.write(RecoveryMagic)
            raw.write(salt)
            raw.write(iv.size)
            raw.write(iv)
            val encrypted = CipherOutputStream(raw, cipher)
            ZipOutputStream(BufferedOutputStream(encrypted)).use { zip ->
                zip.putNextEntry(ZipEntry("manifest.json"))
                zip.write(manifestBytes)
                zip.closeEntry()
                files.forEach { entry ->
                    val source = File(File(context.noBackupFilesDir, "luo-vault"), "${entry.id}.lvault")
                    require(source.isFile) { "Vault file is missing: ${entry.name}" }
                    zip.putNextEntry(ZipEntry("payload/files/${entry.id}"))
                    copyDeviceDecrypted(context, source, zip)
                    zip.closeEntry()
                }
                passwords.forEach { entry ->
                    val source = File(File(context.noBackupFilesDir, "luo-vault/passwords"), "${entry.id}.lvpwd")
                    zip.putNextEntry(ZipEntry("payload/passwords/${entry.id}"))
                    copyDeviceDecrypted(context, source, zip)
                    zip.closeEntry()
                }
            }
        }
    } catch (error: Throwable) {
        runCatching { context.contentResolver.delete(destination, null, null) }
        throw error
    }
}

private fun restoreRecoveryBackup(context: Context, sourceUri: Uri, passphrase: String): Pair<Int, Int> {
    val staging = File.createTempFile("luo-recovery-", ".dir", context.cacheDir)
    check(staging.delete() && staging.mkdirs()) { "Couldn't create a private restore workspace." }
    val zipFile = File(staging, "recovery.zip")
    try {
        val input = context.contentResolver.openInputStream(sourceUri) ?: error("Backup file cannot be opened.")
        input.use { raw ->
            val magic = readExact(raw, RecoveryMagic.size)
            require(magic.contentEquals(RecoveryMagic)) { "This is not a supported Luo Vault recovery file." }
            val salt = readExact(raw, 16)
            val ivSize = raw.read()
            require(ivSize in 12..16) { "Recovery header is damaged." }
            val iv = readExact(raw, ivSize)
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, recoveryKey(passphrase, salt), GCMParameterSpec(128, iv))
            FileOutputStream(zipFile).use { out ->
                CipherInputStream(BufferedInputStream(raw), cipher).use { decrypted ->
                    val buffer = ByteArray(64 * 1024)
                    var written = 0L
                    while (true) {
                        val read = decrypted.read(buffer)
                        if (read < 0) break
                        written += read
                        require(written <= RecoveryMaxBytes + 2L * 1024L * 1024L) { "Recovery backup exceeds the 512 MB safety limit." }
                        out.write(buffer, 0, read)
                    }
                }
            }
        }

        val stagedEntries = mutableMapOf<String, File>()
        var totalBytes = 0L
        ZipInputStream(BufferedInputStream(FileInputStream(zipFile))).use { zip ->
            var entry = zip.nextEntry
            var count = 0
            while (entry != null) {
                count++
                require(count <= 2500) { "Recovery archive contains too many entries." }
                require(!entry.isDirectory) { "Unexpected directory entry in recovery archive." }
                val name = entry.name
                require(name == "manifest.json" || name.matches(Regex("payload/(files|passwords)/[A-Za-z0-9-]{1,80}"))) {
                    "Recovery archive contains an unsafe path."
                }
                require(!stagedEntries.containsKey(name)) { "Recovery archive contains duplicate entries." }
                val stagedFile = File.createTempFile("item-", ".stage", staging)
                FileOutputStream(stagedFile).use { out ->
                    val buffer = ByteArray(64 * 1024)
                    var read: Int
                    while (zip.read(buffer).also { read = it } >= 0) {
                        totalBytes += read
                        require(totalBytes <= RecoveryMaxBytes) { "Recovery backup exceeds the 512 MB safety limit." }
                        out.write(buffer, 0, read)
                    }
                }
                stagedEntries[name] = stagedFile
                zip.closeEntry()
                entry = zip.nextEntry
            }
        }

        val manifestFile = stagedEntries["manifest.json"] ?: error("Recovery manifest is missing.")
        require(manifestFile.length() <= 2L * 1024L * 1024L) { "Recovery manifest is too large." }
        val manifest = JSONObject(manifestFile.readText(Charsets.UTF_8))
        require(manifest.optInt("format") == 1) { "Unsupported recovery backup version." }
        val filesArray = manifest.optJSONArray("files") ?: JSONArray()
        val passwordsArray = manifest.optJSONArray("passwords") ?: JSONArray()
        require(filesArray.length() + passwordsArray.length() <= 2000) { "Recovery backup has too many records." }
        val expectedPayloads = mutableSetOf("manifest.json")
        for (i in 0 until filesArray.length()) {
            val item = filesArray.getJSONObject(i)
            val id = item.getString("id")
            val name = item.getString("name")
            require(id.matches(Regex("[A-Za-z0-9-]{1,80}"))) { "Invalid file identifier in manifest." }
            require(name.isNotBlank() && name.length <= 512) { "Invalid file name in recovery manifest." }
            require(item.optLong("size", -1L) >= 0L) { "Invalid file size in recovery manifest." }
            require(expectedPayloads.add("payload/files/$id")) { "Duplicate file identifier in manifest." }
        }
        for (i in 0 until passwordsArray.length()) {
            val item = passwordsArray.getJSONObject(i)
            val id = item.getString("id")
            val title = item.getString("title")
            require(id.matches(Regex("[A-Za-z0-9-]{1,80}"))) { "Invalid password identifier in manifest." }
            require(title.isNotBlank() && title.length <= 80) { "Invalid password title in recovery manifest." }
            require(expectedPayloads.add("payload/passwords/$id")) { "Duplicate password identifier in manifest." }
            val recordFile = stagedEntries["payload/passwords/$id"] ?: error("Password backup payload is missing.")
            require(recordFile.length() <= 64L * 1024L) { "Password record payload is too large." }
            val record = JSONObject(recordFile.readText(Charsets.UTF_8))
            require(record.getString("id") == id) { "Password record identifier does not match its manifest." }
            require(record.getString("password").isNotBlank() && record.getString("password").length <= 512) {
                "Password record is missing a valid password."
            }
            require(record.optString("username").length <= 240 && record.optString("website").length <= 240 &&
                record.optString("notes").length <= 2000) { "Password record contains fields that exceed supported limits." }
        }
        require(stagedEntries.keys == expectedPayloads) { "Recovery archive payload does not match its manifest." }

        // The backup is now authenticated and structurally validated. Only at this
        // explicit recovery boundary may an unusable device key be replaced.
        // Existing device-encrypted records cannot survive key replacement; never leave
        // their stale index entries visible as if they were still decryptable.
        val vaultPrefs = context.getSharedPreferences("luo_vault_index", Context.MODE_PRIVATE)
        val passwordPrefs = context.getSharedPreferences("luo_vault_password_index", Context.MODE_PRIVATE)
        val canKeepExistingRecords = VaultKeyStore.hasUsableKeyForRecoveryRestore()
        VaultKeyStore.getOrCreateForRecoveryRestore()
        if (!canKeepExistingRecords) {
            val filesCleared = vaultPrefs.edit().putString("entries", "[]").commit()
            val passwordsCleared = passwordPrefs.edit().putString("entries", "[]").commit()
            if (!filesCleared || !passwordsCleared) {
                // Best-effort fail-closed cleanup: an index tied to the replaced key
                // must not be presented as valid Vault content.
                vaultPrefs.edit().putString("entries", "[]").commit()
                passwordPrefs.edit().putString("entries", "[]").commit()
                error("The old Vault key was unavailable. The old index could not be safely reset; retry recovery.")
            }
        }
        val currentFiles = if (canKeepExistingRecords) loadRecoveryFiles(vaultPrefs).toMutableList() else mutableListOf()
        val currentPasswords = if (canKeepExistingRecords) loadRecoveryPasswords(passwordPrefs).toMutableList() else mutableListOf()
        val usedFileIds = currentFiles.map { it.id }.toMutableSet()
        val usedPasswordIds = currentPasswords.map { it.id }.toMutableSet()
        val created = mutableListOf<File>()
        val seenFileIds = mutableSetOf<String>()
        val seenPasswordIds = mutableSetOf<String>()
        try {
            for (i in 0 until filesArray.length()) {
                val item = filesArray.getJSONObject(i)
                val oldId = item.getString("id")
                require(oldId.matches(Regex("[A-Za-z0-9-]{1,80}")) && seenFileIds.add(oldId)) { "Invalid or duplicate file identifier." }
                val staged = stagedEntries["payload/files/$oldId"] ?: error("Backup payload is missing for ${item.optString("name")}.")
                var id = oldId
                if (id in usedFileIds) id = UUID.randomUUID().toString()
                val destination = File(File(context.noBackupFilesDir, "luo-vault").apply { mkdirs() }, "$id.lvault")
                encryptForDevice(context, staged, destination)
                created += destination
                currentFiles += RecoveryFile(id, item.optString("name", "Recovered file").take(512), destination.length())
                usedFileIds += id
            }
            for (i in 0 until passwordsArray.length()) {
                val item = passwordsArray.getJSONObject(i)
                val oldId = item.getString("id")
                require(oldId.matches(Regex("[A-Za-z0-9-]{1,80}")) && seenPasswordIds.add(oldId)) { "Invalid or duplicate password record identifier." }
                val staged = stagedEntries["payload/passwords/$oldId"] ?: error("Password backup payload is missing.")
                var id = oldId
                if (id in usedPasswordIds) id = UUID.randomUUID().toString()
                val destinationDir = File(context.noBackupFilesDir, "luo-vault/passwords").apply { mkdirs() }
                val destination = File(destinationDir, "$id.lvpwd")
                val recordJson = JSONObject(staged.readText(Charsets.UTF_8))
                    .put("id", id)
                    .put("title", item.optString("title", "Recovered credential").take(80))
                val normalizedRecord = File.createTempFile("password-record-", ".stage", staging)
                normalizedRecord.writeText(recordJson.toString(), Charsets.UTF_8)
                encryptForDevice(context, normalizedRecord, destination)
                normalizedRecord.delete()
                created += destination
                currentPasswords += RecoveryPassword(id, item.optString("title", "Recovered credential").take(80))
                usedPasswordIds += id
            }
            val previousFiles = vaultPrefs.getString("entries", "[]")
            val previousPasswords = passwordPrefs.getString("entries", "[]")
            try {
                saveRecoveryFiles(vaultPrefs, currentFiles)
                saveRecoveryPasswords(passwordPrefs, currentPasswords)
            } catch (error: Throwable) {
                vaultPrefs.edit().putString("entries", previousFiles).commit()
                passwordPrefs.edit().putString("entries", previousPasswords).commit()
                throw error
            }
        } catch (error: Throwable) {
            created.forEach { it.delete() }
            throw error
        }
        return (filesArray.length() to passwordsArray.length())
    } finally {
        staging.deleteRecursively()
    }
}

private fun copyDeviceDecrypted(context: Context, source: File, destination: OutputStream) {
    FileInputStream(source).use { raw ->
        val ivSize = raw.read()
        require(ivSize in 12..16) { "An encrypted Vault record has an invalid header." }
        val iv = readExact(raw, ivSize)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, deviceVaultKey(), GCMParameterSpec(128, iv))
        CipherInputStream(BufferedInputStream(raw), cipher).use { decrypted -> decrypted.copyTo(destination, 64 * 1024) }
    }
}

private fun encryptForDevice(context: Context, source: File, destination: File) {
    val cipher = Cipher.getInstance("AES/GCM/NoPadding")
    cipher.init(Cipher.ENCRYPT_MODE, deviceVaultKey())
    try {
        FileInputStream(source).use { input ->
            FileOutputStream(destination).use { raw ->
                raw.write(cipher.iv.size)
                raw.write(cipher.iv)
                CipherOutputStream(raw, cipher).use { encrypted -> input.copyTo(encrypted, 64 * 1024) }
            }
        }
    } catch (error: Throwable) {
        destination.delete()
        throw error
    }
}

private fun deviceVaultKey(): SecretKey = VaultKeyStore.getOrCreate()

private fun recoveryKey(passphrase: String, salt: ByteArray): SecretKey {
    val passwordChars = passphrase.toCharArray()
    val spec = PBEKeySpec(passwordChars, salt, RecoveryIterations, 256)
    passwordChars.fill('\u0000')
    val bytes = try {
        SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
    } finally {
        spec.clearPassword()
    }
    val key = SecretKeySpec(bytes, "AES")
    bytes.fill(0)
    return key
}

private fun readExact(input: InputStream, size: Int): ByteArray {
    val bytes = ByteArray(size)
    var offset = 0
    while (offset < size) {
        val count = input.read(bytes, offset, size - offset)
        require(count > 0) { "Recovery file is incomplete." }
        offset += count
    }
    return bytes
}

private fun loadRecoveryFiles(prefs: android.content.SharedPreferences): List<RecoveryFile> {
    val array = JSONArray(prefs.getString("entries", "[]"))
    val seen = mutableSetOf<String>()
    return (0 until array.length()).map { index ->
        val item = array.getJSONObject(index)
        val id = item.getString("id")
        require(id.matches(Regex("[A-Za-z0-9-]{1,80}")) && seen.add(id)) { "Vault file index contains an invalid or duplicate ID." }
        val name = item.getString("name")
        require(name.isNotBlank() && name.length <= 512) { "Vault file index contains an invalid name." }
        RecoveryFile(id, name, item.optLong("size").coerceAtLeast(0))
    }
}

private fun saveRecoveryFiles(prefs: android.content.SharedPreferences, entries: List<RecoveryFile>) {
    val array = JSONArray()
    entries.forEach { array.put(JSONObject().put("id", it.id).put("name", it.name).put("size", it.size)) }
    check(prefs.edit().putString("entries", array.toString()).commit()) { "Couldn't save restored Vault index." }
}

private fun loadRecoveryPasswords(prefs: android.content.SharedPreferences): List<RecoveryPassword> {
    val array = JSONArray(prefs.getString("entries", "[]"))
    val seen = mutableSetOf<String>()
    return (0 until array.length()).map { index ->
        val item = array.getJSONObject(index)
        val id = item.getString("id")
        require(id.matches(Regex("[A-Za-z0-9-]{1,80}")) && seen.add(id)) { "Password index contains an invalid or duplicate ID." }
        val title = item.getString("title")
        require(title.isNotBlank() && title.length <= 80) { "Password index contains an invalid title." }
        RecoveryPassword(id, title)
    }
}

private fun saveRecoveryPasswords(prefs: android.content.SharedPreferences, entries: List<RecoveryPassword>) {
    val array = JSONArray()
    entries.forEach { array.put(JSONObject().put("id", it.id).put("title", it.title)) }
    check(prefs.edit().putString("entries", array.toString()).commit()) { "Couldn't save restored password index." }
}
