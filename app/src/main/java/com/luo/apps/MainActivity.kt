package com.luo.apps

import android.content.Intent
import android.content.ContentValues
import android.net.Uri
import android.os.Bundle
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import coil.compose.AsyncImage
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.scale
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.content.FileProvider
import java.io.File
import java.util.concurrent.Executors

private val Ink = Color(0xFF08090C)
private val Silver = Color(0xFFE8EDF5)
private val Muted = Color(0xFF9AA3B1)
private val Glass = Color(0x24FFFFFF)
private val Line = Color(0x38FFFFFF)

private enum class LuoApp(val title: String, val subtitle: String, val icon: ImageVector) {
    Gallery("Luo Gallery", "Your visual library", Icons.Rounded.PhotoLibrary),
    Editor("Luo Editor", "Create something beautiful", Icons.Rounded.AutoFixHigh),
    Camera("Luo Camera", "Capture the moment", Icons.Rounded.CameraAlt),
    Music("Luo Music", "Your sound, your space", Icons.Rounded.GraphicEq),
    Settings("Luo Settings", "Make Luo yours", Icons.Rounded.Tune)
}

class MainActivity : ComponentActivity() {
    private val executor = Executors.newSingleThreadExecutor()
    private var updateInfo by mutableStateOf<ReleaseInfo?>(null)
    private var updateMessage by mutableStateOf<String?>(null)
    private var downloading by mutableStateOf(false)

    private val picker = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri != null) {
            selectedMedia = uri
            runCatching { contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
            editorLauncher.launch(Intent(this, EditorActivity::class.java).apply {
                data = uri
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            })
        }
    }
    private val musicPicker = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri != null) {
            runCatching {
                startActivity(Intent(Intent.ACTION_VIEW).apply {
                    setDataAndType(uri, "audio/*")
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                })
            }
        }
    }
    private var selectedMedia by mutableStateOf<Uri?>(null)
    private val galleryLauncher = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        result.data?.data?.let { chosen ->
            selectedMedia = chosen
            runCatching { contentResolver.takePersistableUriPermission(chosen, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
        }
    }
    private val editorLauncher = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        result.data?.data?.let { edited ->
            selectedMedia = edited
        }
    }
    private var pendingCameraUri: Uri? = null
    private val cameraCapture = registerForActivityResult(ActivityResultContracts.TakePicture()) { saved ->
        val captured = pendingCameraUri
        if (saved) {
            selectedMedia = captured
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                captured?.let { contentResolver.update(it, ContentValues().apply {
                    put(MediaStore.Images.Media.IS_PENDING, 0)
                }, null, null) }
            }
        } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            captured?.let { contentResolver.delete(it, null, null) }
        }
        pendingCameraUri = null
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            LuoTheme {
                LuoHome(
                    onOpen = ::openApp,
                    update = updateInfo,
                    updateMessage = updateMessage,
                    downloading = downloading,
                    onDismissUpdate = { updateInfo = null },
                    onUpdate = ::downloadAndInstall,
                    onCheckUpdates = ::checkForUpdates,
                    selectedMedia = selectedMedia,
                    versionName = BuildConfig.VERSION_NAME
                )
            }
        }
        checkForUpdates()
    }

    private fun openApp(app: LuoApp) {
        when (app) {
            LuoApp.Gallery -> galleryLauncher.launch(Intent(this, GalleryActivity::class.java))
            LuoApp.Editor -> {
                val media = selectedMedia
                if (media == null || contentResolver.getType(media)?.startsWith("image/") != true) picker.launch(arrayOf("image/*"))
                else editorLauncher.launch(Intent(this, EditorActivity::class.java).apply {
                    data = media
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                })
            }
            LuoApp.Camera -> startActivity(Intent(this, CameraActivity::class.java))
            LuoApp.Music -> startActivity(Intent(this, MusicActivity::class.java))
            LuoApp.Settings -> checkForUpdates()
        }
    }

    private fun checkForUpdates() {
        executor.execute {
            val result = UpdateManager.check(this)
            runOnUiThread {
                updateInfo = result
                if (result == null) updateMessage = "You're running the latest available version."
            }
        }
    }

    private fun downloadAndInstall(release: ReleaseInfo) {
        if (!packageManager.canRequestPackageInstalls()) {
            startActivity(Intent(android.provider.Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:$packageName")))
            updateMessage = "Allow Luo Apps to install updates, then tap Update again."
            return
        }
        downloading = true
        executor.execute {
            val result = runCatching { UpdateManager.download(this, release) }
            runOnUiThread {
                downloading = false
                result.onSuccess { apk ->
                    val uri = FileProvider.getUriForFile(this, "$packageName.provider", apk)
                    val intent = Intent(Intent.ACTION_VIEW).apply {
                        setDataAndType(uri, "application/vnd.android.package-archive")
                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
                    }
                    startActivity(intent)
                }.onFailure { updateMessage = "Update download failed: ${it.localizedMessage ?: "Please try again."}" }
            }
        }
    }

    override fun onDestroy() {
        executor.shutdown()
        super.onDestroy()
    }
}

@Composable
private fun LuoTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = darkColorScheme(
        background = Ink, surface = Color(0xFF171A20), primary = Silver,
        onBackground = Silver, onSurface = Silver
    ), content = content)
}

@Composable
private fun LuoHome(
    onOpen: (LuoApp) -> Unit,
    update: ReleaseInfo?,
    updateMessage: String?,
    downloading: Boolean,
    onDismissUpdate: () -> Unit,
    onUpdate: (ReleaseInfo) -> Unit,
    onCheckUpdates: () -> Unit,
    selectedMedia: Uri?,
    versionName: String
) {
    var selected by remember { mutableStateOf<LuoApp?>(null) }
    var introDone by remember { mutableStateOf(false) }
    var orbitRotation by remember { mutableFloatStateOf(0f) }
    val intro = remember { Animatable(0f) }
    LaunchedEffect(Unit) {
        intro.animateTo(1f, tween(1500, easing = FastOutSlowInEasing))
        introDone = true
    }

    Box(Modifier.fillMaxSize().background(Brush.linearGradient(listOf(Color(0xFF242A33), Ink, Color(0xFF101216))))) {
        Box(Modifier.align(Alignment.TopEnd).offset(x = 90.dp, y = (-90).dp).size(260.dp).blur(80.dp).background(Color(0x447C91A9), CircleShape))
        Box(Modifier.align(Alignment.BottomStart).offset(x = (-90).dp, y = 100.dp).size(240.dp).blur(80.dp).background(Color(0x334E596B), CircleShape))

        Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().padding(horizontal = 22.dp)) {
            Row(Modifier.fillMaxWidth().padding(top = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("LUO", color = Silver, fontSize = 13.sp, fontWeight = FontWeight.Bold, letterSpacing = 5.sp)
                    Text("APPS", color = Muted, fontSize = 10.sp, letterSpacing = 4.sp)
                }
                Surface(shape = CircleShape, color = Glass, border = BorderStroke(1.dp, Line), modifier = Modifier.size(42.dp).clickable { onOpen(LuoApp.Settings) }) {
                    Box(contentAlignment = Alignment.Center) { Icon(Icons.Rounded.Tune, null, tint = Silver, modifier = Modifier.size(19.dp)) }
                }
            }

            Spacer(Modifier.height(34.dp))
            Text("A universe of", color = Muted, fontSize = 15.sp, letterSpacing = 1.sp)
            Text("possibilities.", color = Silver, fontSize = 34.sp, fontWeight = FontWeight.Light, letterSpacing = (-1).sp)
            Text("Everything you need. One Luo.", color = Muted, fontSize = 13.sp, modifier = Modifier.padding(top = 6.dp))

            Spacer(Modifier.weight(1f))
            Box(
                Modifier.fillMaxWidth().height(310.dp).pointerInput(Unit) {
                    detectDragGestures { change, dragAmount ->
                        change.consume()
                        orbitRotation = (orbitRotation + dragAmount.x * 0.55f) % 360f
                    }
                },
                contentAlignment = Alignment.Center
            ) {
                Box(Modifier.size(270.dp).alpha(0.45f).background(Brush.radialGradient(listOf(Color(0x337F8FA3), Color.Transparent)), CircleShape))
                LuoApp.entries.forEachIndexed { index, app ->
                    val angle = (index * 72f - 90f + orbitRotation) * (Math.PI / 180f)
                    val radius = 112f + ((1f - intro.value) * 62f)
                    Box(
                        Modifier.offset(
                            x = (kotlin.math.cos(angle) * radius).dp,
                            y = (kotlin.math.sin(angle) * radius).dp
                        ).scale(0.72f + intro.value * 0.28f)
                    ) {
                        AppOrb(app, 66.dp) { selected = app }
                    }
                }
                Surface(
                    modifier = Modifier.size(82.dp),
                    shape = CircleShape,
                    color = Color(0x2EFFFFFF),
                    border = BorderStroke(1.dp, Color(0x66FFFFFF)),
                    shadowElevation = 22.dp
                ) {
                    Box(Modifier.background(Brush.linearGradient(listOf(Color(0x66FFFFFF), Color(0x08000000)))), contentAlignment = Alignment.Center) {
                        Text("L", color = Silver, fontSize = 34.sp, fontWeight = FontWeight.Light, letterSpacing = (-2).sp)
                    }
                }
            }
            Text("DRAG TO ROTATE  ·  TAP TO OPEN", color = Muted, fontSize = 9.sp, letterSpacing = 3.sp, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth().padding(bottom = 18.dp))
            Surface(color = Glass, shape = RoundedCornerShape(28.dp), border = BorderStroke(1.dp, Line), modifier = Modifier.fillMaxWidth().padding(bottom = 18.dp)) {
                Row(Modifier.padding(horizontal = 16.dp, vertical = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Rounded.AutoAwesome, null, tint = Silver, modifier = Modifier.size(19.dp))
                    Spacer(Modifier.width(10.dp))
                    Text("Five experiences. One home.", color = Silver, fontSize = 12.sp, modifier = Modifier.weight(1f))
                    Text("v$versionName", color = Muted, fontSize = 11.sp)
                }
            }
        }
    }

    selected?.let { app ->
        AppDetailSheet(app = app, updateMessage = updateMessage, onClose = { selected = null }, onSwitch = { selected = it }, onLaunch = {
            selected = null
            onOpen(app)
        }, selectedMedia = selectedMedia, onCheckUpdates = onCheckUpdates)
    }

    if (update != null) {
        Dialog(
            onDismissRequest = { if (!downloading) onDismissUpdate() },
            properties = DialogProperties(usePlatformDefaultWidth = false)
        ) {
            Surface(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 22.dp),
                shape = RoundedCornerShape(32.dp),
                color = Color(0xF21B2028),
                border = BorderStroke(1.dp, Color(0x66FFFFFF)),
                shadowElevation = 30.dp
            ) {
                Column(
                    Modifier.background(Brush.linearGradient(listOf(Color(0xFF343D49), Color(0xFF171B22), Color(0xFF111419)))).padding(24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Surface(
                        modifier = Modifier.size(66.dp),
                        shape = CircleShape,
                        color = Color(0x33FFFFFF),
                        border = BorderStroke(1.dp, Color(0x66FFFFFF))
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(Icons.Rounded.SystemUpdateAlt, contentDescription = null, tint = Silver, modifier = Modifier.size(29.dp))
                        }
                    }
                    Spacer(Modifier.height(20.dp))
                    Text("A new Luo experience", color = Silver, fontSize = 22.sp, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center)
                    Text("Luo Apps update · ${update.version}", color = Muted, fontSize = 12.sp, modifier = Modifier.padding(top = 7.dp))
                    Spacer(Modifier.height(16.dp))
                    Text(
                        update.notes.ifBlank { "A new version is ready, with improvements and new experiences." },
                        color = Silver.copy(alpha = 0.82f),
                        fontSize = 13.sp,
                        textAlign = TextAlign.Center,
                        lineHeight = 20.sp,
                        modifier = Modifier.fillMaxWidth()
                    )
                    if (downloading) {
                        Spacer(Modifier.height(18.dp))
                        LinearProgressIndicator(Modifier.fillMaxWidth(), color = Silver, trackColor = Color(0x33FFFFFF))
                        Text("Preparing your update…", color = Muted, fontSize = 11.sp, modifier = Modifier.padding(top = 8.dp))
                    }
                    Spacer(Modifier.height(22.dp))
                    Button(
                        onClick = { onUpdate(update) },
                        enabled = !downloading,
                        modifier = Modifier.fillMaxWidth().height(52.dp),
                        shape = RoundedCornerShape(18.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = Silver, contentColor = Ink)
                    ) {
                        Text(if (downloading) "Downloading…" else "Update Luo Apps", fontWeight = FontWeight.SemiBold)
                    }
                    TextButton(onClick = onDismissUpdate, enabled = !downloading) {
                        Text("No thanks", color = Muted)
                    }
                }
            }
        }
    }
}

@Composable
private fun AppOrb(app: LuoApp, size: androidx.compose.ui.unit.Dp, onClick: () -> Unit) {
    Surface(
        modifier = Modifier.size(size).clickable(onClick = onClick),
        shape = CircleShape,
        color = Color(0x2EFFFFFF),
        border = BorderStroke(1.dp, Color(0x66FFFFFF)),
        shadowElevation = 18.dp
    ) {
        Box(Modifier.background(Brush.linearGradient(listOf(Color(0x55FFFFFF), Color(0x08000000)))), contentAlignment = Alignment.Center) {
            Icon(app.icon, contentDescription = app.title, tint = Silver, modifier = Modifier.size(size * 0.37f))
        }
    }
}

@Composable
private fun AppDetailSheet(
    app: LuoApp,
    updateMessage: String?,
    onClose: () -> Unit,
    onSwitch: (LuoApp) -> Unit,
    onLaunch: () -> Unit,
    selectedMedia: Uri?,
    onCheckUpdates: () -> Unit
) {
    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(
            modifier = Modifier.fillMaxSize(),
            shape = RoundedCornerShape(0.dp),
            color = Color(0xFF090B10)
        ) {
            Column(
                Modifier.fillMaxSize().background(
                    Brush.verticalGradient(listOf(Color(0xFF202630), Color(0xFF0B0D12), Color(0xFF08090C)))
                ).statusBarsPadding().navigationBarsPadding().padding(horizontal = 22.dp)
            ) {
                Row(Modifier.fillMaxWidth().padding(top = 12.dp, bottom = 22.dp), verticalAlignment = Alignment.CenterVertically) {
                    Surface(
                        modifier = Modifier.size(44.dp).clickable(onClick = onClose),
                        shape = CircleShape,
                        color = Glass,
                        border = BorderStroke(1.dp, Line)
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(Icons.Rounded.ArrowBack, contentDescription = "Back to Luo Apps", tint = Silver)
                        }
                    }
                    Column(Modifier.weight(1f).padding(start = 14.dp)) {
                        Text("LUO WORKSPACE", color = Muted, fontSize = 9.sp, letterSpacing = 2.5.sp)
                        Text(app.title, color = Silver, fontSize = 20.sp, fontWeight = FontWeight.SemiBold)
                    }
                    Surface(shape = CircleShape, color = Glass, border = BorderStroke(1.dp, Line), modifier = Modifier.size(42.dp)) {
                        Box(contentAlignment = Alignment.Center) { Icon(app.icon, contentDescription = null, tint = Silver, modifier = Modifier.size(19.dp)) }
                    }
                }

                when (app) {
                    LuoApp.Gallery -> {
                        Text("YOUR MOMENTS", color = Muted, fontSize = 10.sp, letterSpacing = 2.5.sp)
                        Text("A home for every frame.", color = Silver, fontSize = 27.sp, fontWeight = FontWeight.Light, modifier = Modifier.padding(top = 6.dp))
                        Text("Browse and bring your photos and videos into Luo Gallery.", color = Muted, fontSize = 13.sp, modifier = Modifier.padding(top = 8.dp))
                        Spacer(Modifier.height(22.dp))
                        Surface(Modifier.fillMaxWidth().weight(1f), shape = RoundedCornerShape(28.dp), color = Color(0xFF171B22), border = BorderStroke(1.dp, Line)) {
                            Box(contentAlignment = Alignment.Center) {
                                if (selectedMedia != null) {
                                    AsyncImage(model = selectedMedia, contentDescription = "Selected media", contentScale = ContentScale.Fit, modifier = Modifier.fillMaxSize().padding(10.dp))
                                } else {
                                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                        Icon(Icons.Rounded.PhotoLibrary, null, tint = Muted, modifier = Modifier.size(54.dp))
                                        Text("Your gallery starts here", color = Silver, fontSize = 16.sp, modifier = Modifier.padding(top = 14.dp))
                                        Text("Import a photo or video to preview it here.", color = Muted, fontSize = 12.sp, modifier = Modifier.padding(top = 6.dp))
                                    }
                                }
                            }
                        }
                        Spacer(Modifier.height(18.dp))
                        WorkspaceButton(if (selectedMedia == null) "Import photos & videos" else "Import another item", Icons.Rounded.AddPhotoAlternate, onLaunch)
                        if (selectedMedia != null) Text("Selected media is displayed inside Luo Gallery.", color = Muted, fontSize = 11.sp, modifier = Modifier.padding(top = 10.dp))
                    }
                    LuoApp.Editor -> {
                        Text("CREATIVE STUDIO", color = Muted, fontSize = 10.sp, letterSpacing = 2.5.sp)
                        Text("Make the image yours.", color = Silver, fontSize = 27.sp, fontWeight = FontWeight.Light, modifier = Modifier.padding(top = 6.dp))
                        Text("Adjust light and color, apply looks, rotate, then save your finished image.", color = Muted, fontSize = 13.sp, modifier = Modifier.padding(top = 8.dp))
                        Spacer(Modifier.height(22.dp))
                        Surface(Modifier.fillMaxWidth().weight(1f), shape = RoundedCornerShape(28.dp), color = Color(0xFF171B22), border = BorderStroke(1.dp, Line)) {
                            Box(contentAlignment = Alignment.Center) {
                                if (selectedMedia != null) AsyncImage(model = selectedMedia, contentDescription = "Image ready to edit", contentScale = ContentScale.Fit, modifier = Modifier.fillMaxSize().padding(12.dp))
                                else Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                    Icon(Icons.Rounded.AutoFixHigh, null, tint = Muted, modifier = Modifier.size(54.dp))
                                    Text("Your next creation", color = Silver, fontSize = 16.sp, modifier = Modifier.padding(top = 14.dp))
                                    Text("Choose an image and open the editing studio.", color = Muted, fontSize = 12.sp, modifier = Modifier.padding(top = 6.dp))
                                }
                            }
                        }
                        Spacer(Modifier.height(18.dp))
                        WorkspaceButton(if (selectedMedia == null) "Choose an image" else "Open editing studio", Icons.Rounded.AutoFixHigh, onLaunch)
                    }
                    LuoApp.Camera -> {
                        Text("CAPTURE STUDIO", color = Muted, fontSize = 10.sp, letterSpacing = 2.5.sp)
                        Text("See it. Frame it. Keep it.", color = Silver, fontSize = 27.sp, fontWeight = FontWeight.Light, modifier = Modifier.padding(top = 6.dp))
                        Text("A dedicated camera with live preview, lens switching, flash, zoom, exposure and timed capture.", color = Muted, fontSize = 13.sp, modifier = Modifier.padding(top = 8.dp))
                        Spacer(Modifier.height(22.dp))
                        Surface(Modifier.fillMaxWidth().weight(1f), shape = RoundedCornerShape(28.dp), color = Color(0xFF171B22), border = BorderStroke(1.dp, Line)) {
                            Column(Modifier.padding(22.dp), verticalArrangement = Arrangement.Center) {
                                listOf("Live camera preview", "0.6× · 1× · 2× · 4× zoom presets", "Auto / On / Off flash", "Front and rear cameras", "Exposure compensation", "3-second and 10-second timer", "Rule-of-thirds composition grid").forEach { feature ->
                                    Row(Modifier.padding(vertical = 9.dp), verticalAlignment = Alignment.CenterVertically) {
                                        Icon(Icons.Rounded.CheckCircle, null, tint = Silver, modifier = Modifier.size(18.dp))
                                        Text(feature, color = Silver, fontSize = 13.sp, modifier = Modifier.padding(start = 12.dp))
                                    }
                                }
                            }
                        }
                        Spacer(Modifier.height(18.dp))
                        WorkspaceButton("Enter Luo Camera", Icons.Rounded.CameraAlt, onLaunch)
                    }
                    LuoApp.Music -> {
                        Text("LISTENING SPACE", color = Muted, fontSize = 10.sp, letterSpacing = 2.5.sp)
                        Text("Your sound. Your atmosphere.", color = Silver, fontSize = 27.sp, fontWeight = FontWeight.Light, modifier = Modifier.padding(top = 6.dp))
                        Text("Bring a track into Luo Music to start building your personal listening library.", color = Muted, fontSize = 13.sp, modifier = Modifier.padding(top = 8.dp))
                        Spacer(Modifier.height(22.dp))
                        Surface(Modifier.fillMaxWidth().weight(1f), shape = RoundedCornerShape(28.dp), color = Color(0xFF171B22), border = BorderStroke(1.dp, Line)) {
                            Column(Modifier.padding(22.dp), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
                                Icon(Icons.Rounded.GraphicEq, null, tint = Silver, modifier = Modifier.size(58.dp))
                                Text("The sound room", color = Silver, fontSize = 18.sp, modifier = Modifier.padding(top = 16.dp))
                                Text("Your music experience belongs inside Luo, not in a launcher shortcut.", color = Muted, fontSize = 12.sp, textAlign = TextAlign.Center, modifier = Modifier.padding(top = 8.dp))
                            }
                        }
                        Spacer(Modifier.height(18.dp))
                        WorkspaceButton("Choose music", Icons.Rounded.LibraryMusic, onLaunch)
                    }
                    LuoApp.Settings -> {
                        Text("CONTROL CENTER", color = Muted, fontSize = 10.sp, letterSpacing = 2.5.sp)
                        Text("Make Luo yours.", color = Silver, fontSize = 27.sp, fontWeight = FontWeight.Light, modifier = Modifier.padding(top = 6.dp))
                        Text("Manage your Luo Apps experience and keep the collection up to date.", color = Muted, fontSize = 13.sp, modifier = Modifier.padding(top = 8.dp))
                        Spacer(Modifier.height(22.dp))
                        Surface(Modifier.fillMaxWidth().weight(1f), shape = RoundedCornerShape(28.dp), color = Color(0xFF171B22), border = BorderStroke(1.dp, Line)) {
                            Column(Modifier.padding(20.dp)) {
                                SettingsRow("Software updates", "Check for the latest Luo Apps release", Icons.Rounded.SystemUpdateAlt, onCheckUpdates)
                                Divider(color = Line, modifier = Modifier.padding(vertical = 14.dp))
                                SettingsRow("App collection", "Gallery · Editor · Camera · Music", Icons.Rounded.Apps)
                                Divider(color = Line, modifier = Modifier.padding(vertical = 14.dp))
                                SettingsRow("Privacy", "Your media stays on your device unless you share it", Icons.Rounded.Security)
                                if (updateMessage != null) Text(updateMessage, color = Silver, fontSize = 12.sp, modifier = Modifier.padding(top = 18.dp))
                            }
                        }
                        Spacer(Modifier.height(18.dp))
                        WorkspaceButton("Check for updates", Icons.Rounded.SystemUpdateAlt, onCheckUpdates)
                    }
                }
                Spacer(Modifier.height(18.dp))
                Surface(
                    modifier = Modifier.fillMaxWidth().padding(bottom = 12.dp),
                    shape = RoundedCornerShape(22.dp),
                    color = Color(0x332D3541),
                    border = BorderStroke(1.dp, Line)
                ) {
                    Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 9.dp), horizontalArrangement = Arrangement.SpaceEvenly) {
                        LuoApp.entries.forEach { destination ->
                            Column(
                                modifier = Modifier.weight(1f).clip(RoundedCornerShape(13.dp)).clickable { onSwitch(destination) }.padding(vertical = 5.dp),
                                horizontalAlignment = Alignment.CenterHorizontally
                            ) {
                                Icon(destination.icon, contentDescription = destination.title, tint = if (destination == app) Silver else Muted, modifier = Modifier.size(20.dp))
                                Text(destination.title.removePrefix("Luo "), color = if (destination == app) Silver else Muted, fontSize = 8.sp, maxLines = 1)
                            }
                        }
                    }
                }
                Text("LUO'S CREATIONS", color = Muted, fontSize = 9.sp, letterSpacing = 3.sp, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth().padding(bottom = 10.dp))
            }
        }
    }
}

@Composable
private fun WorkspaceButton(label: String, icon: ImageVector, onClick: () -> Unit) {
    Button(onClick = onClick, modifier = Modifier.fillMaxWidth().height(56.dp), shape = RoundedCornerShape(18.dp),
        colors = ButtonDefaults.buttonColors(containerColor = Silver, contentColor = Ink)) {
        Icon(icon, contentDescription = null)
        Spacer(Modifier.width(10.dp))
        Text(label, fontWeight = FontWeight.SemiBold)
    }
}

@Composable
private fun SettingsRow(title: String, description: String, icon: ImageVector, onClick: (() -> Unit)? = null) {
    Row(Modifier.fillMaxWidth().then(if (onClick != null) Modifier.clickable { onClick() } else Modifier).padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Surface(shape = RoundedCornerShape(13.dp), color = Glass, modifier = Modifier.size(42.dp)) {
            Box(contentAlignment = Alignment.Center) { Icon(icon, null, tint = Silver) }
        }
        Column(Modifier.weight(1f).padding(start = 12.dp)) {
            Text(title, color = Silver, fontSize = 14.sp, fontWeight = FontWeight.Medium)
            Text(description, color = Muted, fontSize = 11.sp, modifier = Modifier.padding(top = 3.dp))
        }
        if (onClick != null) Icon(Icons.Rounded.ChevronRight, null, tint = Muted)
    }
}
