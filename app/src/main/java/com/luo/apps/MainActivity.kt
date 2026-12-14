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
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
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

/** Maps each vertical row to exactly four consecutive launcher entries. */
internal fun luoWaveAppIndex(row: Int, column: Int, appCount: Int): Int? =
    if (appCount <= 0) null else Math.floorMod(row * 4 + column, appCount)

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
 * Clips the launcher to the SAME two mountain contours painted by LuoGlassBackdrop.
 * No second pair of rails or independently invented wave geometry exists here.
 */
private class WaveBandShape(private val drift: Float) : androidx.compose.ui.graphics.Shape {
    override fun createOutline(
        size: androidx.compose.ui.geometry.Size,
        layoutDirection: androidx.compose.ui.unit.LayoutDirection,
        density: androidx.compose.ui.unit.Density
    ): androidx.compose.ui.graphics.Outline {
        val w = size.width.coerceAtLeast(1f)
        val h = size.height.coerceAtLeast(1f)
        val shift = drift * w * 0.035f
        val path = androidx.compose.ui.graphics.Path().apply {
            moveTo(0f, h * 0.30f)
            cubicTo(w * 0.19f + shift, h * 0.19f, w * 0.34f - shift, h * 0.49f, w * 0.57f + shift, h * 0.37f)
            cubicTo(w * 0.78f + shift, h * 0.25f, w * 0.86f - shift, h * 0.24f, w, h * 0.28f)
            lineTo(w, h * 0.66f)
            cubicTo(w * 0.91f + shift, h * 0.61f, w * 0.82f - shift, h * 0.64f, w * 0.61f - shift, h * 0.74f)
            cubicTo(w * 0.39f + shift, h * 0.83f, w * 0.18f - shift, h * 0.61f, 0f, h * 0.70f)
            close()
        }
        return androidx.compose.ui.graphics.Outline.Generic(path)
    }
}

@Composable
private fun LuoHome(
    modules: List<LuoAppModuleManifest>,
    onOpen: (LuoApp) -> Unit,
    onOpenModule: (String) -> Unit,
    onDeleteModule: (String) -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val haptics = LocalHapticFeedback.current
    var selectedModule by remember { mutableStateOf<LuoAppModuleManifest?>(null) }
    var confirmUninstall by remember { mutableStateOf<LuoAppModuleManifest?>(null) }
    var pan by remember { mutableStateOf(androidx.compose.ui.geometry.Offset.Zero) }
    var flingJob by remember { mutableStateOf<kotlinx.coroutines.Job?>(null) }

    val apps = remember(modules, context) {
        LuoApp.entries.map { LuoLauncherItem(it.title, it.icon, builtIn = it) } +
            modules.map {
                LuoLauncherItem(it.name, Icons.Rounded.Apps, moduleId = it.id,
                    moduleIconFile = LuoAppModuleStore.iconFile(context, it))
            }
    }

    BoxWithConstraints(
        Modifier.fillMaxSize()
            .windowInsetsPadding(WindowInsets.safeDrawing)
            .pointerInput(apps.size) {
                val tracker = VelocityTracker()
                detectDragGestures(
                    onDragStart = {
                        flingJob?.cancel()
                        tracker.resetTracking()
                        tracker.addPosition(android.os.SystemClock.uptimeMillis(), it)
                    },
                    onDrag = { change, delta ->
                        change.consume()
                        tracker.addPosition(change.uptimeMillis, change.position)
                        pan += delta
                    },
                    onDragEnd = {
                        val velocity = tracker.calculateVelocity()
                        val vx = (velocity.x * 0.48f).coerceIn(-2100f, 2100f)
                        val vy = (velocity.y * 0.48f).coerceIn(-2100f, 2100f)
                        if (kotlin.math.abs(vx) > 100f || kotlin.math.abs(vy) > 100f) {
                            flingJob = scope.launch {
                                kotlinx.coroutines.coroutineScope {
                                    launch {
                                        val decay = Animatable(pan.x)
                                        decay.animateDecay(vx, exponentialDecay(frictionMultiplier = 2.35f)) {
                                            pan = pan.copy(x = value)
                                        }
                                    }
                                    launch {
                                        val decay = Animatable(pan.y)
                                        decay.animateDecay(vy, exponentialDecay(frictionMultiplier = 2.35f)) {
                                            pan = pan.copy(y = value)
                                        }
                                    }
                                }
                            }
                        }
                    },
                    onDragCancel = {
                        flingJob?.cancel()
                        flingJob = null
                    }
                )
            },
        contentAlignment = Alignment.Center
    ) {
        val density = LocalDensity.current
        val viewportWidthPx = constraints.maxWidth.toFloat().coerceAtLeast(1f)
        val viewportHeightPx = constraints.maxHeight.toFloat().coerceAtLeast(1f)
        val cellWidthPx = viewportWidthPx / 4f
        // The app field occupies the existing mountain-to-mountain opening from LuoGlassBackdrop.
        val bandHeightPx = viewportHeightPx * 0.40f
        val cellHeightPx = bandHeightPx / 3f
        val bandTopPx = viewportHeightPx * 0.30f
        val backdropDrift = LocalLuoBackdropDrift.current
        val baseColumn = kotlin.math.floor(pan.x / cellWidthPx).toInt()
        val baseRow = kotlin.math.floor(pan.y / cellHeightPx).toInt()
        val residualX = pan.x - baseColumn * cellWidthPx
        val residualY = pan.y - baseRow * cellHeightPx
        val orbSize = with(density) {
            (min(cellWidthPx, cellHeightPx) * 0.56f).toDp()
        }.coerceAtMost(70.dp)
        val orbPx = with(density) { orbSize.toPx() }
        val waveTransition = rememberInfiniteTransition(label = "launcherWaveMotion")
        val wavePhase by waveTransition.animateFloat(
            initialValue = 0f,
            targetValue = (Math.PI * 2.0).toFloat(),
            animationSpec = infiniteRepeatable(
                animation = tween(16800, easing = androidx.compose.animation.core.LinearEasing)
            ),
            label = "launcherWavePhase"
        )

        // Overscan rows and columns flow behind the wave mask; the steady viewport is 4×3.
        Box(Modifier.fillMaxSize().clip(WaveBandShape(backdropDrift)), contentAlignment = Alignment.TopStart) {
            // Fine liquid-electric filaments connect the moving orbs. They are drawn
            // behind the icons and inherit the exact same mountain-shaped clipping mask.
            androidx.compose.foundation.Canvas(Modifier.fillMaxSize()) {
                val pulse = (kotlin.math.sin(wavePhase * 1.35f) + 1f) * 0.5f
                val silver = Color(0xFFBFC7D2)
                fun thunderPath(x1: Float, y1: Float, x2: Float, y2: Float, seed: Float): Path {
                    val dx = x2 - x1
                    val dy = y2 - y1
                    val length = kotlin.math.sqrt(dx * dx + dy * dy).coerceAtLeast(1f)
                    val nx = -dy / length
                    val ny = dx / length
                    return Path().apply {
                        moveTo(x1, y1)
                        for (step in 1..5) {
                            val t = step / 6f
                            val wave = kotlin.math.sin(wavePhase * 1.7f + seed + step * 1.91f)
                            val jitter = wave * (2.0f + pulse * 2.2f) * if (step == 3) 1.45f else 1f
                            lineTo(x1 + dx * t + nx * jitter, y1 + dy * t + ny * jitter)
                        }
                        lineTo(x2, y2)
                    }
                }
                for (row in 0..2) for (column in 0..3) {
                    val x = (column + 0.5f) * cellWidthPx + residualX
                    val y = bandTopPx + (row + 0.5f) * cellHeightPx + residualY
                    val neighbors = buildList {
                        if (column < 3) add(column + 1 to row)
                        if (row < 2) add(column to row + 1)
                        if (column < 3 && row < 2 && (row + column) % 2 == 0) add(column + 1 to row + 1)
                    }
                    neighbors.forEach { (nextColumn, nextRow) ->
                        val endX = (nextColumn + 0.5f) * cellWidthPx + residualX
                        val endY = bandTopPx + (nextRow + 0.5f) * cellHeightPx + residualY
                        val path = thunderPath(x, y, endX, endY, (row * 7 + column * 3).toFloat())
                        drawPath(path, silver.copy(alpha = 0.075f + pulse * 0.055f),
                            style = Stroke(width = 7.5f, cap = StrokeCap.Round))
                        drawPath(path, silver.copy(alpha = 0.19f + pulse * 0.18f),
                            style = Stroke(width = 1.05f, cap = StrokeCap.Round))
                        // A tiny moving current travels along each connection.
                        val travel = (wavePhase / (Math.PI.toFloat() * 2f) + row * 0.17f + column * 0.11f) % 1f
                        val dotX = x + (endX - x) * travel
                        val dotY = y + (endY - y) * travel
                        drawCircle(silver.copy(alpha = 0.22f + pulse * 0.2f), radius = 2.1f + pulse,
                            center = androidx.compose.ui.geometry.Offset(dotX, dotY))
                    }
                }
            }
            if (apps.isNotEmpty()) {
                for (row in -1..3) {
                    for (column in -1..4) {
                        val globalRow = row - baseRow
                        val globalColumn = column - baseColumn
                        val appIndex = luoWaveAppIndex(globalRow, globalColumn, apps.size) ?: continue
                        val app = apps[appIndex]
                        val centerX = (column + 0.5f) * cellWidthPx + residualX
                        val centerY = bandTopPx + (row + 0.5f) * cellHeightPx + residualY
                        key("$globalRow:$globalColumn") {
                            AppOrb(
                                app = app,
                                size = orbSize,
                                motionPhase = wavePhase,
                                motionColumn = globalColumn.toFloat(),
                                motionRow = globalRow.toFloat(),
                                modifier = Modifier.offset {
                                    IntOffset((centerX - orbPx / 2f).roundToInt(),
                                        (centerY - orbPx / 2f).roundToInt())
                                },
                                onClick = {
                                    haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                    app.builtIn?.let(onOpen) ?: app.moduleId?.let(onOpenModule)
                                },
                                onLongClick = {
                                    selectedModule = modules.firstOrNull { it.id == app.moduleId }
                                }
                            )
                        }
                    }
                }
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
                        Text("Installed inside Luo Apps. Long-press an app icon to manage it.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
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
    motionPhase: Float,
    motionColumn: Float,
    motionRow: Float,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
    onLongClick: () -> Unit = {}
) {
    val interactionSource = remember { MutableInteractionSource() }
    val pressed by interactionSource.collectIsPressedAsState()
    val pressScale by animateFloatAsState(
        targetValue = if (pressed) 0.94f else 1f,
        animationSpec = spring(
            dampingRatio = Spring.DampingRatioNoBouncy,
            stiffness = Spring.StiffnessLow
        ),
        label = "appOrbPress"
    )
    val phase = motionPhase * 0.42f + motionColumn * 0.63f + motionRow * 0.47f
    val aura = (kotlin.math.sin(phase * 0.8f + 0.7f) + 1f) * 0.5f

    Box(
        modifier = modifier.size(size).graphicsLayer {
            // Slow, weighty drift: restrained tilt and almost imperceptible breathing.
            translationY = kotlin.math.sin(phase) * 1.35f
            rotationZ = kotlin.math.sin(phase * 0.58f) * 1.15f
            val breathe = 1f + kotlin.math.sin(phase + 0.9f) * 0.010f
            scaleX = pressScale * breathe
            scaleY = pressScale * breathe
        },
        contentAlignment = Alignment.Center
    ) {
        // Diffuse black-silver plasma aura, kept soft enough not to obscure the icon.
        Box(
            Modifier.fillMaxSize(0.98f).blur(size * 0.20f)
                .background(
                    Brush.radialGradient(
                        listOf(
                            Color(0x668D99AA).copy(alpha = 0.16f + aura * 0.10f),
                            Color(0x55464F5D).copy(alpha = 0.22f + aura * 0.08f),
                            Color.Transparent
                        )
                    ),
                    CircleShape
                )
        )
        Surface(
            modifier = Modifier.fillMaxSize(0.91f).combinedClickable(
                interactionSource = interactionSource,
                indication = null,
                onClick = onClick,
                onLongClick = onLongClick
            ),
            shape = CircleShape,
            color = Color(0xFF090B10),
            border = BorderStroke(
                1.dp,
                Brush.linearGradient(
                    listOf(
                        Color(0xFFE2E8F2).copy(alpha = 0.62f + aura * 0.14f),
                        Color(0xFF687382).copy(alpha = 0.52f),
                        Color(0xFF171C24),
                        Color(0xFFB7C0CC).copy(alpha = 0.58f + aura * 0.12f)
                    )
                )
            ),
            shadowElevation = if (pressed) 9.dp else 16.dp
        ) {
            Box(
                Modifier.background(
                    Brush.radialGradient(
                        listOf(Color(0xFF343B46), Color(0xFF171C24), Color(0xFF07090D))
                    )
                ),
                contentAlignment = Alignment.Center
            ) {
                Box(
                    Modifier.matchParentSize().padding(2.dp).border(
                        1.dp,
                        Brush.verticalGradient(
                            listOf(Color(0x66FFFFFF), Color(0x06FFFFFF), Color(0x557E8998))
                        ),
                        CircleShape
                    )
                )
                Box(
                    Modifier.align(Alignment.TopCenter).fillMaxWidth(0.58f).height(1.dp)
                        .background(
                            Brush.horizontalGradient(
                                listOf(Color.Transparent, Color(0xBBDCE4EF), Color.Transparent)
                            )
                        )
                )
                when {
                    app.moduleIconFile != null -> AsyncImage(
                        model = app.moduleIconFile,
                        contentDescription = app.title,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.size(size * 0.50f).clip(CircleShape)
                    )
                    app.builtIn == LuoApp.Ai -> LuoAiAvatar(Modifier.size(size * 0.48f))
                    else -> Icon(
                        app.icon,
                        contentDescription = app.title,
                        tint = Color(0xFFE0E6EF),
                        modifier = Modifier.size(size * 0.38f)
                    )
                }
            }
        }
    }
}
