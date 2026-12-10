package com.luo.apps

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.core.content.FileProvider
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.StickyNote2
import androidx.compose.material.icons.rounded.CameraAlt
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.PhotoLibrary
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.CalendarMonth
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.Wifi
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Language
import androidx.compose.material.icons.rounded.Email
import androidx.compose.material.icons.rounded.Brush
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.IntOffset
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

private val Ink = Color(0xFF08090C)
private val Silver = Color(0xFFE8EDF5)

private enum class LuoApp(val title: String, val icon: ImageVector) {
    Gallery("Luo Gallery", Icons.Rounded.PhotoLibrary),
    Camera("Luo Camera", Icons.Rounded.CameraAlt),
    Music("Luo Music", Icons.Rounded.GraphicEq),
    Notes("Luo Notes", Icons.Rounded.StickyNote2),
    Settings("Luo Settings", Icons.Rounded.Tune),
    Files("Luo Files", Icons.Rounded.FolderOpen),
    Planner("Luo Planner", Icons.Rounded.CalendarMonth),
    Recorder("Luo Recorder", Icons.Rounded.Mic),
    Network("Luo Network", Icons.Rounded.Wifi),
    Ai("Luo AI", Icons.Rounded.AutoAwesome),
    Vault("Luo Vault", Icons.Rounded.Lock),
    Browser("Luo Browser", Icons.Rounded.Language),
    Mail("Luo Mail", Icons.Rounded.Email),
    Paint("Luo Paint", Icons.Rounded.Brush)
}

class MainActivity : ComponentActivity() {
    private var availableUpdate by mutableStateOf<ReleaseInfo?>(null)
    private var updateBusy by mutableStateOf(false)
    private var updateError by mutableStateOf<String?>(null)
    private var verifiedUpdateFile: File? = null
    private var awaitingInstallPermission = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            LuoTheme {
                Box(Modifier.fillMaxSize()) {
                    LuoHome(onOpen = ::openApp)
                    availableUpdate?.let { release ->
                        AlertDialog(
                            onDismissRequest = { if (!updateBusy) availableUpdate = null },
                            title = { Text("Luo Apps update available") },
                            text = {
                                Column {
                                    Text("Version ${release.version} is ready.")
                                    if (release.notes.isNotBlank()) {
                                        Spacer(Modifier.height(10.dp))
                                        Text(release.notes.take(1200))
                                    }
                                    if (updateBusy) {
                                        Spacer(Modifier.height(14.dp))
                                        LinearProgressIndicator(Modifier.fillMaxWidth())
                                        Text("Downloading and verifying the update…")
                                    }
                                }
                            },
                            confirmButton = {
                                Button(enabled = !updateBusy, onClick = { downloadAndInstall(release) }) {
                                    Text(if (updateBusy) "Please wait…" else "Update Luo Apps")
                                }
                            },
                            dismissButton = {
                                TextButton(enabled = !updateBusy, onClick = { availableUpdate = null }) {
                                    Text("No thanks")
                                }
                            }
                        )
                    }
                    updateError?.let { message ->
                        AlertDialog(
                            onDismissRequest = { updateError = null },
                            title = { Text("Update could not start") },
                            text = { Text(message) },
                            confirmButton = {
                                TextButton(onClick = { updateError = null }) { Text("OK") }
                            }
                        )
                    }
                }
            }
        }
        checkForUpdates()
    }

    override fun onResume() {
        super.onResume()
        if (awaitingInstallPermission && Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && packageManager.canRequestPackageInstalls()) {
            awaitingInstallPermission = false
            installVerifiedUpdate()
        }
    }

    private fun checkForUpdates() {
        lifecycleScope.launch {
            val release = runCatching {
                withContext(Dispatchers.IO) { UpdateManager.check(this@MainActivity) }
            }.getOrNull()
            if (!isFinishing && !isDestroyed && release != null) availableUpdate = release
        }
    }

    private fun downloadAndInstall(release: ReleaseInfo) {
        if (updateBusy) return
        lifecycleScope.launch {
            updateBusy = true
            try {
                verifiedUpdateFile = withContext(Dispatchers.IO) {
                    UpdateManager.download(this@MainActivity, release)
                }
                availableUpdate = null
                requestInstallPermissionOrInstall()
            } catch (error: Exception) {
                updateError = error.message ?: "The update could not be downloaded or verified."
            } finally {
                updateBusy = false
            }
        }
    }

    private fun requestInstallPermissionOrInstall() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && !packageManager.canRequestPackageInstalls()) {
            awaitingInstallPermission = true
            startActivity(
                Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:$packageName"))
            )
            return
        }
        installVerifiedUpdate()
    }

    private fun installVerifiedUpdate() {
        val apk = verifiedUpdateFile ?: return
        if (!apk.isFile || apk.length() < 100_000L) {
            updateError = "The verified update file is no longer available. Please download it again."
            verifiedUpdateFile = null
            return
        }
        try {
            val uri = FileProvider.getUriForFile(this, "$packageName.provider", apk)
            val installIntent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, "application/vnd.android.package-archive")
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            startActivity(installIntent)
            verifiedUpdateFile = null
        } catch (error: Exception) {
            updateError = error.message ?: "Android could not open the package installer."
        }
    }

    private fun openApp(app: LuoApp) {
        val target = when (app) {
            LuoApp.Gallery -> GalleryActivity::class.java
            LuoApp.Camera -> CameraActivity::class.java
            LuoApp.Music -> MusicActivity::class.java
            LuoApp.Notes -> NotesActivity::class.java
            LuoApp.Settings -> SettingsActivity::class.java
            LuoApp.Files -> FilesActivity::class.java
            LuoApp.Planner -> PlannerActivity::class.java
            LuoApp.Recorder -> RecorderActivity::class.java
            LuoApp.Network -> NetworkActivity::class.java
            LuoApp.Ai -> LuoAiActivity::class.java
            LuoApp.Vault -> VaultActivity::class.java
            LuoApp.Browser -> BrowserActivity::class.java
            LuoApp.Mail -> MailActivity::class.java
            LuoApp.Paint -> LuoPaintStudioActivity::class.java
        }
        val requiresVaultLock = app == LuoApp.Vault && AppLockPrefs.hasPin(this)
        if (app != LuoApp.Settings && (AppLockPrefs.isEnabled(this) || requiresVaultLock)) {
            startActivity(Intent(this, AppLockActivity::class.java).putExtra(AppLockActivity.EXTRA_TARGET, target.simpleName))
        } else {
            startActivity(Intent(this, target))
        }
    }
}

@Composable
private fun LuoTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = darkColorScheme(
            background = Ink,
            surface = Color(0xFF171A20),
            primary = Silver,
            onBackground = Silver,
            onSurface = Silver
        ),
        content = content
    )
}

/**
 * Kinetic, watch-inspired app field.
 *
 * The launcher deliberately contains no labels, title, page indicators or controls.
 * Drag rotates the app constellation, vertical drag changes its viewing tilt, and
 * pinch gestures change the orbit radius. The layout is generated from the app list,
 * so adding apps does not require hand-positioning another row of buttons.
 */
@Composable
private fun LuoHome(onOpen: (LuoApp) -> Unit) {
    var rotation by remember { mutableFloatStateOf(-90f) }
    var tilt by remember { mutableFloatStateOf(0f) }
    var zoom by remember { mutableFloatStateOf(1f) }
    val animatedRotation by animateFloatAsState(rotation, tween(180, easing = FastOutSlowInEasing), label = "orbitRotation")
    val animatedTilt by animateFloatAsState(tilt, tween(220), label = "orbitTilt")
    val animatedZoom by animateFloatAsState(zoom, tween(180), label = "orbitZoom")
    val pulse = rememberInfiniteTransition(label = "launcherPulse")
    val ambient by pulse.animateFloat(
        initialValue = 0.94f,
        targetValue = 1.04f,
        animationSpec = infiniteRepeatable(tween(2600), RepeatMode.Reverse),
        label = "ambientPulse"
    )

    BoxWithConstraints(
        Modifier.fillMaxSize()
            .windowInsetsPadding(WindowInsets.safeDrawing)
            .background(Brush.linearGradient(listOf(Color(0xFF202A38), Ink, Color(0xFF08090C))))
            .pointerInput(Unit) {
                detectTransformGestures { _, pan, zoomChange, _ ->
                    rotation = (rotation + pan.x * 0.62f) % 360f
                    tilt = (tilt + pan.y * 0.075f).coerceIn(-24f, 24f)
                    zoom = (zoom * zoomChange).coerceIn(0.72f, 1.42f)
                }
            },
        contentAlignment = Alignment.Center
    ) {
        val density = LocalDensity.current
        val haptics = LocalHapticFeedback.current
        val minSide = min(maxWidth.value, maxHeight.value)
        val apps = LuoApp.entries
        val appsPerRing = 8
        val ringCount = ((apps.size + appsPerRing - 1) / appsPerRing).coerceAtLeast(1)
        val radiusX = with(density) { (minSide * 0.34f).dp.toPx() }
        val radiusY = with(density) { (minSide * 0.28f).dp.toPx() }
        val orbSize = (minSide * if (apps.size > 8) 0.16f else 0.205f).coerceIn(54f, 88f).dp
        val orbitScale = animatedZoom * ambient

        Box(Modifier.size(210.dp).offset(x = (-110).dp, y = (-maxHeight.value * 0.22f).dp).blur(65.dp).background(Color(0x227FB7F0), CircleShape))
        Box(Modifier.size(240.dp).offset(x = (maxWidth.value * 0.30f).dp, y = (maxHeight.value * 0.30f).dp).blur(75.dp).background(Color(0x2256B8C9), CircleShape))
        Box(
            Modifier.size((minSide * 0.78f).dp)
                .graphicsLayer {
                    scaleX = orbitScale
                    scaleY = orbitScale
                    rotationZ = animatedRotation * -0.16f
                    rotationX = animatedTilt * 0.45f
                    alpha = 0.34f
                }
                .background(
                    Brush.radialGradient(listOf(Color(0x226F91B7), Color(0x087F91A8), Color.Transparent)),
                    CircleShape
                )
        )
        Box(
            Modifier.size((minSide * 0.60f).dp)
                .graphicsLayer {
                    rotationZ = animatedRotation * 0.18f
                    rotationX = animatedTilt
                    alpha = 0.20f
                }
                .background(Color.Transparent, CircleShape)
        )

        apps.forEachIndexed { index, app ->
            val ringIndex = index / appsPerRing
            val indexInRing = index % appsPerRing
            val itemsInRing = min(appsPerRing, apps.size - ringIndex * appsPerRing).coerceAtLeast(1)
            val ringFraction = (ringIndex + 1f) / ringCount
            val angle = Math.toRadians((animatedRotation + indexInRing * (360.0 / itemsInRing) + ringIndex * 22.5f))
            val depth = ((sin(angle).toFloat() + 1f) / 2f)
            val scale = (0.84f + depth * 0.20f) * orbitScale
            val x = cos(angle).toFloat() * radiusX * ringFraction * animatedZoom
            val y = sin(angle).toFloat() * radiusY * ringFraction * animatedZoom
            val elevationAlpha = 0.78f + depth * 0.22f

            AppOrb(
                app = app,
                size = orbSize,
                modifier = Modifier
                    .offset { IntOffset(x.roundToInt(), y.roundToInt()) }
                    .graphicsLayer {
                        scaleX = scale
                        scaleY = scale
                        alpha = elevationAlpha
                        rotationX = animatedTilt * -0.35f
                        cameraDistance = 28f * density.density
                    },
                onClick = {
                    haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                    onOpen(app)
                }
            )
        }
    }
}

@Composable
private fun AppOrb(
    app: LuoApp,
    size: androidx.compose.ui.unit.Dp,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    val interactionSource = remember { MutableInteractionSource() }
    val pressed by interactionSource.collectIsPressedAsState()
    val pressScale by animateFloatAsState(
        targetValue = if (pressed) 0.90f else 1f,
        animationSpec = spring(
            dampingRatio = Spring.DampingRatioMediumBouncy,
            stiffness = Spring.StiffnessMedium
        ),
        label = "appOrbPress"
    )

    Surface(
        modifier = modifier
            .size(size)
            .graphicsLayer {
                scaleX = pressScale
                scaleY = pressScale
            }
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                onClick = onClick
            ),
        shape = CircleShape,
        color = if (pressed) Color(0x66FFFFFF) else Color(0x32FFFFFF),
        border = BorderStroke(1.dp, if (pressed) Color(0xCCFFFFFF) else Color(0x70FFFFFF)),
        shadowElevation = if (pressed) 12.dp else 22.dp
    ) {
        Box(
            Modifier.background(Brush.linearGradient(listOf(Color(0x66FFFFFF), Color(0x10000000)))),
            contentAlignment = Alignment.Center
        ) {
            if (app == LuoApp.Ai) LuoAiAvatar(Modifier.size(size * 0.52f))
            else Icon(app.icon, contentDescription = app.title, tint = Silver, modifier = Modifier.size(size * 0.40f))
        }
    }
}
