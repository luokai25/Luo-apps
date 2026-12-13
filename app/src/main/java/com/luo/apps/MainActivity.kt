package com.luo.apps

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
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
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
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
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.Apps
import androidx.compose.material.icons.rounded.Calculate
import androidx.compose.material.icons.rounded.Code
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.border
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.layout.ContentScale
import coil.compose.AsyncImage
import java.io.File
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private val Ink = Color(0xFF08090C)
private val Silver = Color(0xFFE8EDF5)

private data class LuoLauncherItem(
    val title: String,
    val icon: ImageVector,
    val builtIn: LuoApp? = null,
    val moduleId: String? = null,
    val moduleIconFile: File? = null
)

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
    Paint("Luo Paint", Icons.Rounded.Brush),
    Share("Luo Share", Icons.Rounded.Share),
    Calculator("Luo Calculator", Icons.Rounded.Calculate),
    Code("Luo Code", Icons.Rounded.Code)
}

class MainActivity : ComponentActivity() {
    private var installedModules by mutableStateOf(emptyList<LuoAppModuleManifest>())

    override fun onResume() {
        super.onResume()
        lifecycleScope.launch {
            installedModules = withContext(Dispatchers.IO) { LuoAppModuleStore.list(this@MainActivity) }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            LuoTheme {
                LuoGlassBackdrop {
                    LuoHome(modules = installedModules, onOpen = ::openApp, onOpenModule = ::openModule, onDeleteModule = ::deleteModule)
                }
            }
        }
    }

    private fun deleteModule(moduleId: String) {
        lifecycleScope.launch {
            withContext(Dispatchers.IO) { LuoAppModuleStore.delete(this@MainActivity, moduleId) }
            installedModules = withContext(Dispatchers.IO) { LuoAppModuleStore.list(this@MainActivity) }
        }
    }

    private fun openModule(moduleId: String) {
        val target = LuoAppModuleActivity::class.java
        val intent = Intent(this, target).putExtra(LuoAppModuleActivity.EXTRA_MODULE_ID, moduleId)
        if (AppLockPrefs.isEnabled(this)) {
            startActivity(Intent(this, AppLockActivity::class.java)
                .putExtra(AppLockActivity.EXTRA_TARGET, target.simpleName)
                .putExtra(LuoAppModuleActivity.EXTRA_MODULE_ID, moduleId))
        } else startActivity(intent)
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
            LuoApp.Share -> LuoShareActivity::class.java
            LuoApp.Calculator -> LuoCalculatorActivity::class.java
            LuoApp.Code -> LuoCodeActivity::class.java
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
private fun LuoHome(
    modules: List<LuoAppModuleManifest>,
    onOpen: (LuoApp) -> Unit,
    onOpenModule: (String) -> Unit,
    onDeleteModule: (String) -> Unit
) {
    val context = LocalContext.current
    var selectedModule by remember { mutableStateOf<LuoAppModuleManifest?>(null) }
    var confirmUninstall by remember { mutableStateOf<LuoAppModuleManifest?>(null) }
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
            .background(Color.Transparent)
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
        val apps = remember(modules, context) {
            LuoApp.entries.map { LuoLauncherItem(it.title, it.icon, builtIn = it) } +
                modules.map {
                    LuoLauncherItem(it.name, Icons.Rounded.Apps, moduleId = it.id, moduleIconFile = LuoAppModuleStore.iconFile(context, it))
                }
        }
        val appsPerRing = 8
        val ringCount = ((apps.size + appsPerRing - 1) / appsPerRing).coerceAtLeast(1)
        val radiusX = with(density) { (minSide * 0.34f).dp.toPx() }
        val radiusY = with(density) { (minSide * 0.28f).dp.toPx() }
        val orbSize = (minSide * if (apps.size > 8) 0.16f else 0.205f).coerceIn(54f, 88f).dp
        val orbitScale = animatedZoom * ambient

        Box(Modifier.size(210.dp).offset(x = (-110).dp, y = (-maxHeight.value * 0.22f).dp).blur(65.dp).background(Color(0x227F838B), CircleShape))
        Box(Modifier.size(240.dp).offset(x = (maxWidth.value * 0.30f).dp, y = (maxHeight.value * 0.30f).dp).blur(75.dp).background(Color(0x225F6269), CircleShape))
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
                    Brush.radialGradient(listOf(Color(0x226F737B), Color(0x08777B83), Color.Transparent)),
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
                    app.builtIn?.let(onOpen) ?: app.moduleId?.let(onOpenModule)
                },
                onLongClick = { selectedModule = modules.firstOrNull { it.id == app.moduleId } }
            )
        }

        selectedModule?.let { module ->
            AlertDialog(
                onDismissRequest = { selectedModule = null },
                title = { Text(module.name) },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text("Version ${module.version}", color = MaterialTheme.colorScheme.primary)
                        if (module.description.isNotBlank()) Text(module.description)
                        Text("Installed inside Luo Apps. Long-press an app icon to manage it.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                },
                confirmButton = {
                    TextButton(onClick = {
                        selectedModule = null
                        confirmUninstall = module
                    }) { Text("Uninstall", color = MaterialTheme.colorScheme.error) }
                },
                dismissButton = { TextButton(onClick = { selectedModule = null }) { Text("Close") } }
            )
        }

        confirmUninstall?.let { module ->
            AlertDialog(
                onDismissRequest = { confirmUninstall = null },
                title = { Text("Uninstall ${module.name}?") },
                text = { Text("This removes the installed copy from Luo Apps. Your original project files in Luo Code will not be deleted.") },
                confirmButton = {
                    TextButton(onClick = {
                        val id = module.id
                        confirmUninstall = null
                        onDeleteModule(id)
                    }) { Text("Uninstall", color = MaterialTheme.colorScheme.error) }
                },
                dismissButton = { TextButton(onClick = { confirmUninstall = null }) { Text("Keep app") } }
            )
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun AppOrb(
    app: LuoLauncherItem,
    size: androidx.compose.ui.unit.Dp,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
    onLongClick: () -> Unit = {}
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
            .combinedClickable(
                interactionSource = interactionSource,
                indication = null,
                onClick = onClick,
                onLongClick = onLongClick
            ),
        shape = CircleShape,
        color = Color.Transparent,
        border = BorderStroke(1.dp, Brush.linearGradient(listOf(Color(0xDDFFFFFF), Color(0x667F858F), Color(0xCCFFFFFF), Color(0x5571747B)))),
        shadowElevation = if (pressed) 12.dp else 22.dp
    ) {
        Box(
            Modifier.background(Brush.linearGradient(listOf(Color(0x66858B95), Color(0x4023262B), Color(0xAA08090C), Color(0x448D929B)))),
            contentAlignment = Alignment.Center
        ) {
            Box(Modifier.matchParentSize().padding(2.dp).border(1.dp, Brush.verticalGradient(listOf(Color(0x66FFFFFF), Color(0x08FFFFFF), Color(0x447E838B))), CircleShape))
            Box(Modifier.align(Alignment.TopCenter).fillMaxWidth(0.62f).height(1.dp).background(Brush.horizontalGradient(listOf(Color.Transparent, Color(0xAAFFFFFF), Color.Transparent))))
            when {
                app.moduleIconFile != null -> AsyncImage(
                    model = app.moduleIconFile,
                    contentDescription = app.title,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.size(size * 0.56f).clip(CircleShape)
                )
                app.builtIn == LuoApp.Ai -> LuoAiAvatar(Modifier.size(size * 0.52f))
                else -> Icon(app.icon, contentDescription = app.title, tint = Silver, modifier = Modifier.size(size * 0.40f))
            }
        }
    }
}
