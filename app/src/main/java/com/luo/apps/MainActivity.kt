package com.luo.apps

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.exponentialDecay
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectDragGestures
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
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.layout.ContentScale
import coil.compose.AsyncImage
import java.io.File
import kotlin.math.min
import kotlin.math.roundToInt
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

internal data class LuoLauncherPosition(val x: Float, val y: Float, val ring: Int)

/** Fixed 4×3 core grid. Further apps fill vertical columns beside it. */
internal fun luoLauncherPositions(count: Int): List<LuoLauncherPosition> {
    if (count <= 0) return emptyList()
    val result = mutableListOf<LuoLauncherPosition>()
    for (row in -1..1) for (column in 0..3) {
        if (result.size < count) result += LuoLauncherPosition(column - 1.5f, row.toFloat(), 0)
    }
    var extraIndex = 0
    while (result.size < count) {
        val sideColumn = extraIndex / 5
        val rowInColumn = extraIndex % 5
        val side = if (sideColumn % 2 == 0) -1f else 1f
        val outwardColumn = sideColumn / 2
        val x = side * (2.5f + outwardColumn)
        val y = when (rowInColumn) { 0 -> 0f; 1 -> -1f; 2 -> 1f; 3 -> -2f; else -> 2f }
        result += LuoLauncherPosition(x, y, sideColumn + 1)
        extraIndex++
    }
    return result
}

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
 * Kinetic, watch-inspired app field using a centered hexagonal packing layout.
 *
 * The launcher deliberately contains no labels, title, page indicators or controls.
 * Drag rotates the whole constellation, vertical drag changes its viewing tilt, and
 * pinch gestures zoom the complete layout. Hexagonal rings preserve even spacing as
 * the app count grows, including evenly distributed partial outer rings.
 */
@Composable
private fun LuoHome(
    modules: List<LuoAppModuleManifest>,
    onOpen: (LuoApp) -> Unit,
    onOpenModule: (String) -> Unit,
    onDeleteModule: (String) -> Unit
) {
    val context = LocalContext.current
    val launcherScope = rememberCoroutineScope()
    var flingJob by remember { mutableStateOf<kotlinx.coroutines.Job?>(null) }
    var selectedModule by remember { mutableStateOf<LuoAppModuleManifest?>(null) }
    var confirmUninstall by remember { mutableStateOf<LuoAppModuleManifest?>(null) }

    // The viewport pans through a stable 2D app field. No pinch/zoom gesture is installed.
    var panOffset by remember { mutableStateOf(androidx.compose.ui.geometry.Offset.Zero) }
    var touchPoint by remember { mutableStateOf<androidx.compose.ui.geometry.Offset?>(null) }
    var dragDirection by remember { mutableStateOf(androidx.compose.ui.geometry.Offset.Zero) }
    var waveActive by remember { mutableStateOf(false) }
    val waveFade by animateFloatAsState(
        targetValue = if (waveActive) 1f else 0f,
        animationSpec = tween(if (waveActive) 90 else 420, easing = FastOutSlowInEasing),
        label = "launcherTouchWave"
    )

    BoxWithConstraints(
        Modifier.fillMaxSize()
            .windowInsetsPadding(WindowInsets.safeDrawing)
            .background(Color.Transparent)
            .pointerInput(Unit) {
                val velocityTracker = VelocityTracker()
                detectDragGestures(
                    onDragStart = {
                        flingJob?.cancel()
                        flingJob = null
                        velocityTracker.resetTracking()
                        velocityTracker.addPosition(
                            android.os.SystemClock.uptimeMillis(),
                            it
                        )
                        touchPoint = it
                        waveActive = true
                    },
                    onDragEnd = {
                        waveActive = false
                        touchPoint = null
                        val velocity = velocityTracker.calculateVelocity()
                        val velocityX = velocity.x.coerceIn(-5200f, 5200f)
                        val velocityY = velocity.y.coerceIn(-5200f, 5200f)
                        if (kotlin.math.abs(velocityX) > 90f || kotlin.math.abs(velocityY) > 90f) {
                            flingJob = launcherScope.launch {
                                kotlinx.coroutines.coroutineScope {
                                    launch {
                                        val fling = Animatable(0f)
                                        var previous = 0f
                                        fling.animateDecay(velocityX, exponentialDecay()) {
                                            val delta = value - previous
                                            previous = value
                                            panOffset += androidx.compose.ui.geometry.Offset(delta, 0f)
                                        }
                                    }
                                    launch {
                                        val fling = Animatable(0f)
                                        var previous = 0f
                                        fling.animateDecay(velocityY, exponentialDecay()) {
                                            val delta = value - previous
                                            previous = value
                                            panOffset += androidx.compose.ui.geometry.Offset(0f, delta)
                                        }
                                    }
                                }
                            }
                        }
                    },
                    onDragCancel = {
                        flingJob?.cancel()
                        flingJob = null
                        waveActive = false
                        touchPoint = null
                    },
                    onDrag = { change, amount ->
                        change.consume()
                        velocityTracker.addPosition(change.uptimeMillis, change.position)
                        panOffset += amount
                        touchPoint = change.position
                        val length = amount.getDistance()
                        if (length > 0.5f) dragDirection = amount / length
                    }
                )
            },
        contentAlignment = Alignment.Center
    ) {
        val density = LocalDensity.current
        val haptics = LocalHapticFeedback.current
        val apps = remember(modules, context) {
            LuoApp.entries.map { LuoLauncherItem(it.title, it.icon, builtIn = it) } +
                modules.map {
                    LuoLauncherItem(it.name, Icons.Rounded.Apps, moduleId = it.id, moduleIconFile = LuoAppModuleStore.iconFile(context, it))
                }
        }
        val positions = remember(apps.size) { luoLauncherPositions(apps.size) }

        // Keep the 4×3 core grid at a constant cell size. Extra columns live outside
        // the initial viewport and become reachable through horizontal/vertical panning.
        val horizontalSpacing = maxWidth.value / 4.8f
        val verticalSpacing = maxHeight.value / 4.2f
        val latticeSpacing = min(horizontalSpacing, verticalSpacing).coerceAtLeast(1f)
        val spacingPx = with(density) { latticeSpacing.dp.toPx() }
        val orbSize = (latticeSpacing * 0.68f).coerceAtMost(68f).dp
        val centerX = constraints.maxWidth * 0.5f
        val centerY = constraints.maxHeight * 0.5f
        val activeTouch = touchPoint

        apps.forEachIndexed { index, app ->
            val point = positions[index]
            val baseX = point.x * spacingPx + panOffset.x
            val baseY = point.y * spacingPx + panOffset.y

            // Virtualize the infinite app field: compose only icons inside the
            // viewport plus a generous overscan band. Their stable grid indices
            // never change, so off-screen apps reappear at their original positions.
            val overscanX = centerX + spacingPx
            val overscanY = centerY + spacingPx
            if (kotlin.math.abs(baseX) <= overscanX && kotlin.math.abs(baseY) <= overscanY) {
                // A localized touch field creates a soft, sequential-looking ripple.
                val distance = if (activeTouch != null) {
                    kotlin.math.hypot(centerX + baseX - activeTouch.x, centerY + baseY - activeTouch.y)
                } else Float.POSITIVE_INFINITY
                val influence = if (distance.isFinite()) {
                    kotlin.math.exp(-distance / (spacingPx * 0.82f))
                } else 0f
                val rippleDistance = spacingPx * 0.13f * influence * waveFade
                val rippleX = dragDirection.x * rippleDistance
                val rippleY = dragDirection.y * rippleDistance

                val depth = ((point.y / 2f + 1f) * 0.5f).coerceIn(0f, 1f)
                val scale = 0.96f + depth * 0.04f
                val elevationAlpha = 0.94f + depth * 0.06f

                KineticAppOrb(
                    app = app,
                    size = orbSize,
                    baseX = baseX,
                    baseY = baseY,
                    rippleX = rippleX,
                    rippleY = rippleY,
                    scale = scale,
                    alpha = elevationAlpha,
                    cameraDistance = 28f * density.density,
                    motionStiffness = 160f + 560f * influence,
                    onClick = {
                        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                        app.builtIn?.let(onOpen) ?: app.moduleId?.let(onOpenModule)
                    },
                    onLongClick = { selectedModule = modules.firstOrNull { it.id == app.moduleId } }
                )
            }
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

@Composable
private fun KineticAppOrb(
    app: LuoLauncherItem,
    size: androidx.compose.ui.unit.Dp,
    baseX: Float,
    baseY: Float,
    rippleX: Float,
    rippleY: Float,
    scale: Float,
    alpha: Float,
    cameraDistance: Float,
    motionStiffness: Float,
    onClick: () -> Unit,
    onLongClick: () -> Unit
) {
    // The virtual grid position follows the viewport directly. Only the
    // small touch ripple is spring-animated, so spring lag cannot compress
    // neighbouring cells or create collisions during a fast fling.
    val x = remember(app.title) { Animatable(0f) }
    val y = remember(app.title) { Animatable(0f) }
    LaunchedEffect(rippleX, rippleY) {
        kotlinx.coroutines.coroutineScope {
            launch {
                x.animateTo(
                    rippleX,
                    spring(dampingRatio = 0.86f, stiffness = motionStiffness)
                )
            }
            launch {
                y.animateTo(
                    rippleY,
                    spring(
                        dampingRatio = 0.84f,
                        stiffness = motionStiffness * 0.82f
                    )
                )
            }
        }
    }
    AppOrb(
        app = app,
        size = size,
        modifier = Modifier
            .offset {
                IntOffset(
                    (baseX + x.value).roundToInt(),
                    (baseY + y.value).roundToInt()
                )
            }
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
                this.alpha = alpha
                this.cameraDistance = cameraDistance
            },
        onClick = onClick,
        onLongClick = onLongClick
    )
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
