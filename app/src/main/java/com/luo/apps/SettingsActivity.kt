package com.luo.apps

import android.content.Intent
import android.content.ComponentName
import android.appwidget.AppWidgetManager
import android.widget.Toast
import android.Manifest
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import android.os.Build
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ArrowBack
import androidx.compose.material.icons.rounded.SystemUpdateAlt
import androidx.compose.material.icons.rounded.Apps
import androidx.compose.material.icons.rounded.Security
import androidx.compose.material.icons.rounded.Widgets
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.FileProvider
import androidx.core.content.ContextCompat
import java.io.File
import java.util.concurrent.Executors

private val SettingsBg get() = LuoPalette.background
private val SettingsSilver get() = LuoPalette.text
private val SettingsMuted get() = LuoPalette.muted

@Composable
private fun LuoWidgetAddRow(label: String, description: String, onAdd: () -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(label, color = SettingsSilver, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
            Text(description, color = SettingsMuted, fontSize = 10.sp)
        }
        TextButton(onClick = onAdd) {
            Text("Add", color = SettingsSilver)
        }
    }
}

class SettingsActivity : ComponentActivity() {
    private val executor = Executors.newSingleThreadExecutor()
    private var updateInfo by mutableStateOf<ReleaseInfo?>(null)
    private var status by mutableStateOf("Your Luo Apps collection is up to date.")
    private var permissionSummary by mutableStateOf("")
    private var checking by mutableStateOf(false)
    private var downloading by mutableStateOf(false)
    private var pendingUpdateAvailable by mutableStateOf(false)
    private var installerLaunched = false
    private var awaitingPermissionReturn = false
    private var appLockEnabled by mutableStateOf(false)
    private var appPinConfigured by mutableStateOf(false)
    private var selectedLightTheme by mutableStateOf(false)

    private val installResult = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        installerLaunched = false
        val prefs = getSharedPreferences("luo_updater", MODE_PRIVATE)
        val apkPath = prefs.getString("pending_apk", null)
        val expectedVersion = prefs.getString("pending_version", null)
        val installedVersion = runCatching {
            packageManager.getPackageInfo(packageName, 0).versionName.orEmpty()
        }.getOrDefault("")
        if (!expectedVersion.isNullOrBlank() && installedVersion == expectedVersion) {
            prefs.edit().remove("pending_apk").remove("pending_version").apply()
            apkPath?.let { File(it).delete() }
            pendingUpdateAvailable = false
            status = "Luo Apps version $installedVersion installed successfully."
        } else {
            pendingUpdateAvailable = !apkPath.isNullOrBlank() && File(apkPath).isFile
            status = "Installation wasn't completed. Your update is saved; resume installation when ready."
        }
    }

    private fun requestLuoWidget(provider: Class<*>, label: String) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) {
            Toast.makeText(this, "Home-screen widget pinning needs Android 8.0 or later.", Toast.LENGTH_LONG).show()
            return
        }
        val manager = AppWidgetManager.getInstance(this)
        if (!manager.isRequestPinAppWidgetSupported) {
            Toast.makeText(this, "Your launcher does not support direct widget pinning. Add it from the home-screen Widgets menu.", Toast.LENGTH_LONG).show()
            return
        }
        val accepted = manager.requestPinAppWidget(ComponentName(this, provider), null, null)
        if (!accepted) {
            Toast.makeText(this, "Open your home-screen Widgets menu to add $label.", Toast.LENGTH_LONG).show()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        appLockEnabled = AppLockPrefs.isEnabled(this)
        appPinConfigured = AppLockPrefs.hasPin(this)
        selectedLightTheme = LuoThemePrefs.isLight(this)
        setContent {
            MaterialTheme(colorScheme = if (selectedLightTheme) lightColorScheme(
                background = SettingsBg, surface = LuoPalette.surface, primary = SettingsSilver,
                onBackground = SettingsSilver, onSurface = SettingsSilver
            ) else darkColorScheme(
                background = SettingsBg, surface = LuoPalette.surface, primary = SettingsSilver,
                onBackground = SettingsSilver, onSurface = SettingsSilver
            )) {
                LuoSettingsScreen(
                    version = BuildConfig.VERSION_NAME,
                    status = status,
                    appLockEnabled = appLockEnabled,
                    appPinConfigured = appPinConfigured,
                    lightTheme = selectedLightTheme,
                    onThemeChange = { light -> LuoThemePrefs.setLight(this, light); selectedLightTheme = light },
                    onToggleAppLock = { enabled -> AppLockPrefs.setEnabled(this, enabled); appLockEnabled = enabled; refreshLuoWidgets(this) },
                    onSaveAppPin = { pin -> AppLockPrefs.setPin(this, pin); appPinConfigured = true; refreshLuoWidgets(this) },
                    permissionSummary = permissionSummary,
                    checking = checking,
                    downloading = downloading,
                    update = updateInfo,
                    onBack = { finish() },
                    onManagePermissions = ::openPermissionSettings,
                    onCheck = ::checkForUpdates,
                    onUpdate = ::downloadAndInstall,
                    onResumeInstall = ::continueInstall,
                    canResumeInstall = pendingUpdateAvailable,
                    onDismissUpdate = { updateInfo = null },
                    onRequestWidget = ::requestLuoWidget
                )
            }
        }
        permissionSummary = buildPermissionSummary()
        // Updates are checked only when the user explicitly taps the Settings button.
    }

    override fun onResume() {
        super.onResume()
        permissionSummary = buildPermissionSummary()
        val prefs = getSharedPreferences("luo_updater", MODE_PRIVATE)
        val pendingApk = resolvePendingApk(prefs)
        val expectedVersion = prefs.getString("pending_version", null)
        val installedVersion = runCatching { packageManager.getPackageInfo(packageName, 0).versionName.orEmpty() }.getOrDefault("")
        if (!expectedVersion.isNullOrBlank() && installedVersion == expectedVersion) {
            prefs.edit().remove("pending_apk").remove("pending_version").apply()
            pendingApk?.delete()
            pendingUpdateAvailable = false
            status = "Luo Apps version $installedVersion installed successfully."
        } else if (pendingApk?.isFile == true && awaitingPermissionReturn) {
            awaitingPermissionReturn = false
            if (packageManager.canRequestPackageInstalls()) installPending(pendingApk)
            else {
                pendingUpdateAvailable = true
                status = "Install permission wasn't granted. Your downloaded update is saved."
            }
        } else if (pendingApk?.isFile == true && !installerLaunched) {
            pendingUpdateAvailable = true
            status = "Luo Apps update is downloaded and ready to install."
        }
    }

    private fun hasPermission(permission: String): Boolean =
        ContextCompat.checkSelfPermission(this, permission) == PackageManager.PERMISSION_GRANTED

    private fun buildPermissionSummary(): String {
        val camera = if (hasPermission(Manifest.permission.CAMERA)) "Camera: Allowed" else "Camera: Off"
        val microphone = if (hasPermission(Manifest.permission.RECORD_AUDIO)) "Microphone: Allowed" else "Microphone: Off"
        val photos = if (Build.VERSION.SDK_INT >= 33) {
            val images = hasPermission(Manifest.permission.READ_MEDIA_IMAGES)
            val videos = hasPermission(Manifest.permission.READ_MEDIA_VIDEO)
            val selected = Build.VERSION.SDK_INT >= 34 && hasPermission(Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED)
            when {
                images && videos -> "Photos & videos: Full"
                selected -> "Photos & videos: Limited"
                images -> "Photos: Allowed"
                videos -> "Videos: Allowed"
                else -> "Photos & videos: Off"
            }
        } else if (hasPermission(Manifest.permission.READ_EXTERNAL_STORAGE)) "Media: Allowed" else "Media: Off"
        val audio = if (Build.VERSION.SDK_INT >= 33) {
            if (hasPermission(Manifest.permission.READ_MEDIA_AUDIO)) "Music: Allowed" else "Music: Off"
        } else if (hasPermission(Manifest.permission.READ_EXTERNAL_STORAGE)) "Music: Allowed" else "Music: Off"
        return listOf(camera, microphone, photos, audio).distinct().joinToString(" · ")
    }

    private fun openPermissionSettings() {
        startActivity(Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
            data = Uri.parse("package:" + packageName)
        })
    }

    private fun checkForUpdates() {
        if (checking || downloading) return
        checking = true
        executor.execute {
            val result = runCatching { UpdateManager.check(applicationContext) }
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                checking = false
                result.onSuccess {
                    updateInfo = it
                    status = if (it == null) "Luo Apps " + BuildConfig.VERSION_NAME + " is the latest version."
                    else "Luo Apps version " + it.version + " is ready."
                }.onFailure {
                    status = "Couldn't check for updates. Check your connection and try again."
                }
            }
        }
    }

    private fun downloadAndInstall(release: ReleaseInfo) {
        if (downloading) return
        downloading = true
        status = "Downloading Luo Apps " + release.version + "…"
        executor.execute {
            val result = runCatching { UpdateManager.download(applicationContext, release) }
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                downloading = false
                result.onSuccess { apk ->
                    getSharedPreferences("luo_updater", MODE_PRIVATE).edit()
                        .putString("pending_apk", apk.absolutePath)
                        .putString("pending_version", release.version).apply()
                    pendingUpdateAvailable = true
                    status = "Luo Apps " + release.version + " downloaded and verified."
                    continueInstall()
                }.onFailure { error ->
                    status = "Update failed: " + (error.localizedMessage ?: "Please try again.")
                }
            }
        }
    }

    private fun resolvePendingApk(prefs: android.content.SharedPreferences): File? {
        val path = prefs.getString("pending_apk", null) ?: return null
        val source = File(path)
        if (!source.isFile) return source
        val noBackupRoot = runCatching { noBackupFilesDir.canonicalPath + File.separator }.getOrNull() ?: return source
        val sourcePath = runCatching { source.canonicalPath }.getOrNull() ?: return source
        if (!sourcePath.startsWith(noBackupRoot)) return source

        val folder = File(filesDir, "updates")
        if (!folder.exists() && !folder.mkdirs()) {
            status = "Couldn't prepare the saved update. Please download it again."
            return null
        }
        val target = File(folder, source.name)
        return runCatching {
            val expectedLength = source.length()
            source.copyTo(target, overwrite = true)
            if (!target.isFile || target.length() != expectedLength || target.length() < 100_000L) {
                error("The saved update could not be copied completely")
            }
            prefs.edit().putString("pending_apk", target.absolutePath).apply()
            source.delete()
            target
        }.getOrElse {
            target.delete()
            status = "Couldn't prepare the saved update for Android's installer. Please download it again."
            null
        }
    }

    private fun continueInstall() {
        val prefs = getSharedPreferences("luo_updater", MODE_PRIVATE)
        val apk = resolvePendingApk(prefs)
        if (apk == null || !apk.exists() || apk.length() < 1024L) {
            getSharedPreferences("luo_updater", MODE_PRIVATE).edit().remove("pending_apk").remove("pending_version").apply()
            pendingUpdateAvailable = false
            status = "The update file is missing or incomplete. Please download it again."
            return
        }
        if (!packageManager.canRequestPackageInstalls()) {
            status = "Allow installs from Luo Apps. Your downloaded update is saved."
            awaitingPermissionReturn = true
            startActivity(Intent(android.provider.Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES).apply {
                data = Uri.parse("package:" + packageName)
            })
            return
        }
        installPending(apk)
    }

    private fun installPending(apk: File) {
        if (!apk.exists()) return
        val uri = FileProvider.getUriForFile(this, packageName + ".provider", apk)
        val intent = Intent(Intent.ACTION_INSTALL_PACKAGE).apply {
            data = uri
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            putExtra(Intent.EXTRA_RETURN_RESULT, true)
        }
        installerLaunched = true
        runCatching { installResult.launch(intent) }.onFailure {
            installerLaunched = false
            pendingUpdateAvailable = true
            status = "Android couldn't open the package installer: " + (it.localizedMessage ?: "Please try again.")
        }
    }

    override fun onDestroy() {
        executor.shutdownNow()
        super.onDestroy()
    }
}

@Composable
private fun LuoSettingsScreen(
    version: String,
    status: String,
    appLockEnabled: Boolean,
    appPinConfigured: Boolean,
    lightTheme: Boolean,
    onThemeChange: (Boolean) -> Unit,
    onToggleAppLock: (Boolean) -> Unit,
    onSaveAppPin: (String) -> Unit,
    permissionSummary: String,
    checking: Boolean,
    downloading: Boolean,
    update: ReleaseInfo?,
    canResumeInstall: Boolean,
    onBack: () -> Unit,
    onManagePermissions: () -> Unit,
    onCheck: () -> Unit,
    onUpdate: (ReleaseInfo) -> Unit,
    onResumeInstall: () -> Unit,
    onDismissUpdate: () -> Unit,
    onRequestWidget: (Class<*>, String) -> Unit
) {
    var showPinDialog by remember { mutableStateOf(false) }
    var showWidgetsGuide by remember { mutableStateOf(false) }
    var pinInput by remember { mutableStateOf("") }
    var pinConfirm by remember { mutableStateOf("") }
    var pinError by remember { mutableStateOf("") }
    LuoGlassBackdrop {
        Column(
            Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().imePadding()
                .verticalScroll(rememberScrollState()).padding(horizontal = 20.dp)
        ) {
            Row(Modifier.fillMaxWidth().padding(top = 12.dp, bottom = 26.dp), verticalAlignment = Alignment.CenterVertically) {
                Surface(Modifier.size(44.dp).clickable(onClick = onBack), shape = CircleShape, color = LuoThemeColor(Color(0x35FFFFFF)), border = BorderStroke(1.dp, LuoThemeColor(Color(0x33FFFFFF))) ) {
                    Box(contentAlignment = Alignment.Center) { Icon(Icons.Rounded.ArrowBack, "Back", tint = SettingsSilver) }
                }
                Column(Modifier.weight(1f).padding(start = 14.dp)) {
                    Text("LUO SETTINGS", color = SettingsSilver, fontSize = 13.sp, fontWeight = FontWeight.Bold, letterSpacing = 2.4.sp)
                    Text("Collection control center", color = SettingsMuted, fontSize = 11.sp)
                }
            }
            Text("Your Luo.", color = SettingsSilver, fontSize = 30.sp, fontWeight = FontWeight.Light)
            Text("One home for seventeen dedicated apps.", color = SettingsMuted, fontSize = 13.sp, modifier = Modifier.padding(top = 6.dp))
            Spacer(Modifier.height(18.dp))
            LuoGlassPanel(Modifier.fillMaxWidth(), radius = 22.dp) {
                Column(Modifier.padding(17.dp)) {
                    Text("Appearance", color = SettingsSilver, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                    Text("Choose how Luo Apps looks across the launcher and apps.", color = SettingsMuted, fontSize = 11.sp, modifier = Modifier.padding(top = 3.dp, bottom = 12.dp))
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        FilterChip(selected = !lightTheme, onClick = { onThemeChange(false) }, label = { Text("Dark") })
                        FilterChip(selected = lightTheme, onClick = { onThemeChange(true) }, label = { Text("Light") })
                    }
                }
            }
            Spacer(Modifier.height(12.dp))
            SettingsInfoCard(Icons.Rounded.Apps, "Luo Apps", "Version " + version, "Gallery · Camera · Music · Notes · Files · Planner · Recorder · Network · AI · Browser · Mail · Paint · Share · Calculator · Code · MD Scanner · Settings")
            Spacer(Modifier.height(12.dp))
            SettingsInfoCard(Icons.Rounded.Security, "Your privacy", "Your local media stays on your device", "Luo Apps only reads media after you grant access.")
            Spacer(Modifier.height(12.dp))
            Surface(
                Modifier.fillMaxWidth().clickable { showWidgetsGuide = true },
                shape = RoundedCornerShape(22.dp),
                color = LuoThemeColor(Color(0x2BFFFFFF)),
                border = BorderStroke(1.dp, LuoThemeColor(Color(0x24FFFFFF)))
            ) {
                Row(Modifier.padding(17.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Rounded.Widgets, null, tint = SettingsSilver, modifier = Modifier.size(25.dp))
                    Column(Modifier.weight(1f).padding(start = 14.dp)) {
                        Text("Luo Widgets", color = SettingsSilver, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                        Text("Bring your Luo apps to your phone's home screen", color = SettingsMuted, fontSize = 11.sp, modifier = Modifier.padding(top = 3.dp))
                        Text("Music · Planner · Notes · Quick actions", color = SettingsMuted, fontSize = 10.sp, modifier = Modifier.padding(top = 5.dp))
                    }
                    Icon(Icons.Rounded.ArrowBack, null, tint = SettingsMuted, modifier = Modifier.size(17.dp))
                }
            }
            Spacer(Modifier.height(12.dp))

            SettingsInfoCard(Icons.Rounded.Security, "App permissions", "Review what Luo Apps can access", permissionSummary)
            Spacer(Modifier.height(12.dp))
            Surface(Modifier.fillMaxWidth(), shape = RoundedCornerShape(22.dp), color = LuoThemeColor(Color(0x2BFFFFFF)), border = BorderStroke(1.dp, LuoThemeColor(Color(0x24FFFFFF)))) {
                Column(Modifier.padding(17.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Rounded.Security, null, tint = SettingsSilver, modifier = Modifier.size(25.dp))
                        Column(Modifier.weight(1f).padding(start = 14.dp)) {
                            Text("Luo App Lock", color = SettingsSilver, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                            Text("Protect your Luo apps with fingerprint or password", color = SettingsMuted, fontSize = 11.sp)
                        }
                        Switch(checked = appLockEnabled, onCheckedChange = onToggleAppLock, enabled = appPinConfigured)
                    }
                    Text(if (appPinConfigured) if (appLockEnabled) "Protection is enabled. Settings stays accessible so you can change your lock." else "Password saved. Turn on protection whenever you're ready." else "Set a password first. Fingerprint unlock can then be used when supported.", color = SettingsMuted, fontSize = 10.sp, modifier = Modifier.padding(top = 9.dp))
                    OutlinedButton(onClick = { pinInput = ""; pinConfirm = ""; pinError = ""; showPinDialog = true }, modifier = Modifier.fillMaxWidth().padding(top = 10.dp), shape = RoundedCornerShape(14.dp), border = BorderStroke(1.dp, LuoThemeColor(Color(0x55FFFFFF)))) {
                        Text(if (appPinConfigured) "Change app password" else "Set app password", color = SettingsSilver)
                    }
                }
            }
            OutlinedButton(
                onClick = onManagePermissions,
                modifier = Modifier.fillMaxWidth().padding(top = 10.dp).height(48.dp),
                shape = RoundedCornerShape(16.dp),
                border = BorderStroke(1.dp, LuoThemeColor(Color(0x55FFFFFF)))
            ) {
                Icon(Icons.Rounded.Security, null)
                Spacer(Modifier.width(8.dp))
                Text("Manage Android permissions", color = SettingsSilver)
            }
            Spacer(Modifier.height(12.dp))
            SettingsInfoCard(Icons.Rounded.SystemUpdateAlt, "Software updates", "Check for the newest signed version", status)
            Spacer(Modifier.height(18.dp))
            Button(
                onClick = onCheck,
                enabled = !checking && !downloading,
                modifier = Modifier.fillMaxWidth().height(54.dp),
                shape = RoundedCornerShape(18.dp),
                colors = ButtonDefaults.buttonColors(containerColor = SettingsSilver, contentColor = SettingsBg)
            ) {
                if (checking) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                else Icon(Icons.Rounded.SystemUpdateAlt, null)
                Spacer(Modifier.width(9.dp))
                Text(if (checking) "Checking…" else "Check for updates", fontWeight = FontWeight.SemiBold)
            }
            if (canResumeInstall && !downloading) {
                OutlinedButton(
                    onClick = onResumeInstall,
                    modifier = Modifier.fillMaxWidth().padding(top = 12.dp).height(52.dp),
                    shape = RoundedCornerShape(18.dp),
                    border = BorderStroke(1.dp, LuoThemeColor(Color(0x66FFFFFF)))
                ) {
                    Icon(Icons.Rounded.SystemUpdateAlt, null)
                    Spacer(Modifier.width(8.dp))
                    Text("Resume installation", color = SettingsSilver)
                }
            }
            if (downloading) {
                LinearProgressIndicator(Modifier.fillMaxWidth().padding(top = 18.dp), color = SettingsSilver, trackColor = LuoThemeColor(Color(0x33FFFFFF)))
                Text("Downloading and verifying Luo Apps…", color = SettingsMuted, fontSize = 11.sp, modifier = Modifier.padding(top = 8.dp))
            }
        }
    }

    if (showPinDialog) {
        AlertDialog(
            onDismissRequest = { showPinDialog = false },
            title = { Text(if (appPinConfigured) "Change app password" else "Create app password") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(pinInput, { pinInput = it.filter(Char::isDigit).take(12) }, label = { Text("New password (4–12 digits)") }, singleLine = true, visualTransformation = androidx.compose.ui.text.input.PasswordVisualTransformation(), keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(keyboardType = androidx.compose.ui.text.input.KeyboardType.NumberPassword))
                    OutlinedTextField(pinConfirm, { pinConfirm = it.filter(Char::isDigit).take(12) }, label = { Text("Confirm password") }, singleLine = true, visualTransformation = androidx.compose.ui.text.input.PasswordVisualTransformation(), keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(keyboardType = androidx.compose.ui.text.input.KeyboardType.NumberPassword))
                    if (pinError.isNotBlank()) Text(pinError, color = MaterialTheme.colorScheme.error, fontSize = 11.sp)
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    when {
                        pinInput.length < 4 -> pinError = "Use at least 4 digits."
                        pinInput != pinConfirm -> pinError = "Passwords don't match."
                        else -> { onSaveAppPin(pinInput); showPinDialog = false }
                    }
                }) { Text("Save password") }
            },
            dismissButton = { TextButton(onClick = { showPinDialog = false }) { Text("Cancel") } }
        )
    }
    if (showWidgetsGuide) {
        AlertDialog(
            onDismissRequest = { showWidgetsGuide = false },
            containerColor = LuoThemeColor(Color(0xFF171D27)),
            title = { Text("Luo Widgets", color = SettingsSilver) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("Put useful Luo controls directly on your Android home screen. Widgets work locally and do not add a new app to your launcher.", color = SettingsMuted, fontSize = 13.sp)
                    Text("AVAILABLE WIDGETS", color = SettingsSilver, fontSize = 10.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.3.sp)
                    Text("Choose a widget and tap Add. Your launcher will show its confirmation prompt.", color = SettingsMuted, fontSize = 12.sp)
                    LuoWidgetAddRow("Luo Music", "Track and playback controls") { onRequestWidget(LuoMusicWidgetProvider::class.java, "Luo Music") }
                    LuoWidgetAddRow("Luo Planner", "Next task and open-task count") { onRequestWidget(LuoPlannerWidgetProvider::class.java, "Luo Planner") }
                    LuoWidgetAddRow("Luo Notes", "Latest pinned or recent note") { onRequestWidget(LuoNotesWidgetProvider::class.java, "Luo Notes") }
                    LuoWidgetAddRow("Quick Actions", "Camera and Recorder shortcuts") { onRequestWidget(LuoQuickActionsWidgetProvider::class.java, "Quick Actions") }
                    Text("You can also resize and rearrange widgets from your home screen.", color = SettingsMuted, fontSize = 11.sp)
                }
            },
            confirmButton = { TextButton(onClick = { showWidgetsGuide = false }) { Text("Got it", color = SettingsSilver) } }
        )
    }
    if (update != null) {
        AlertDialog(
            onDismissRequest = { if (!downloading) onDismissUpdate() },
            containerColor = LuoThemeColor(Color(0xFF1A1F27)),
            title = { Text("Luo Apps", color = SettingsSilver, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth()) },
            text = {
                Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.fillMaxWidth()) {
                    Icon(Icons.Rounded.SystemUpdateAlt, null, tint = SettingsSilver, modifier = Modifier.size(38.dp))
                    Text("Version " + update.version, color = SettingsSilver, fontSize = 17.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(top = 12.dp))

                }
            },
            confirmButton = {
                TextButton(onClick = { onUpdate(update) }, enabled = !downloading) {
                    Text(if (downloading) "Downloading…" else "Update Luo Apps", color = SettingsSilver)
                }
            },
            dismissButton = { TextButton(onClick = onDismissUpdate, enabled = !downloading) { Text("Later", color = SettingsMuted) } }
        )
    }
}

@Composable
private fun SettingsInfoCard(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    title: String,
    subtitle: String,
    detail: String
) {
    LuoGlassPanel(Modifier.fillMaxWidth(), radius = 22.dp) {
        Row(Modifier.padding(17.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(icon, null, tint = SettingsSilver, modifier = Modifier.size(25.dp))
            Column(Modifier.weight(1f).padding(start = 14.dp)) {
                Text(title, color = SettingsSilver, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                Text(subtitle, color = SettingsSilver.copy(alpha = 0.82f), fontSize = 12.sp, modifier = Modifier.padding(top = 3.dp))
                Text(detail, color = SettingsMuted, fontSize = 10.sp, modifier = Modifier.padding(top = 5.dp))
            }
        }
    }
}
