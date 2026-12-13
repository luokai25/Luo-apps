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
 * Kinetic, watch-inspired app field using a centered hexagonal packing layout.
 *
 * The launcher deliberately contains no labels, title, page indicators or controls.
 * Drag rotates the whole constellation, vertical drag changes its viewing tilt, and
 * pinch gestures zoom the complete layout. Hexagonal rings preserve even spacing as
 * the app count grows, including evenly distributed partial outer rings.
 */
/**
 * Wave-bounded, continuously scrolling 4×3 launcher.
 * One vertical cell is exactly one row of four apps.
 */
private class WaveBandShape : androidx.compose.ui.graphics.Shape {
    private fun upper(x: Float, width: Float): Float =
        15f + kotlin.math.sin((x / width).toDouble() * (Math.PI * 4.0)).toFloat() * 7f
    private fun lower(x: Float, width: Float, height: Float): Float =
        height - 15f + kotlin.math.sin((x / width) * (Math.PI * 4.0) + Math.PI).toFloat() * 7f

    override fun createOutline(
        size: androidx.compose.ui.geometry.Size,
        layoutDirection: androidx.compose.ui.unit.LayoutDirection,
        density: androidx.compose.ui.unit.Density
    ): androidx.compose.ui.graphics.Outline {
        val path = androidx.compose.ui.graphics.Path()
        val width = size.width.coerceAtLeast(1f)
        path.moveTo(0f, upper(0f, width))
        for (step in 1..96) {
            val x = width * step / 96f
            path.lineTo(x, upper(x, width))
        }
        for (step in 96 downTo 0) {
            val x = width * step / 96f
            path.lineTo(x, lower(x, width, size.height))
        }
        path.close()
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
                        val vx = velocity.x.coerceIn(-4200f, 4200f)
                        val vy = velocity.y.coerceIn(-4200f, 4200f)
                        if (kotlin.math.abs(vx) > 100f || kotlin.math.abs(vy) > 100f) {
                            flingJob = scope.launch {
                                kotlinx.coroutines.coroutineScope {
                                    launch {
                                        val decay = Animatable(pan.x)
                                        decay.animateDecay(vx, exponentialDecay()) {
                                            pan = pan.copy(x = value)
                                        }
                                    }
                                    launch {
                                        val decay = Animatable(pan.y)
                                        decay.animateDecay(vy, exponentialDecay()) {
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
        val bandHeightPx = viewportHeightPx * 0.70f
        val cellHeightPx = bandHeightPx / 3f
        val bandTopPx = (viewportHeightPx - bandHeightPx) / 2f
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
                animation = tween(5200, easing = androidx.compose.animation.core.LinearEasing)
            ),
            label = "launcherWavePhase"
        )

        // Overscan rows and columns flow behind the wave mask; the steady viewport is 4×3.
        Box(Modifier.fillMaxSize().clip(WaveBandShape(wavePhase)), contentAlignment = Alignment.TopStart) {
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

        // Wave rails are drawn over the clipping edge, giving rows a liquid pass-under transition.
        androidx.compose.foundation.Canvas(Modifier.fillMaxSize()) {
            val width = size.width.coerceAtLeast(1f)
            val bandTop = (size.height - bandHeightPx) / 2f
            val bandBottom = bandTop + bandHeightPx
            fun wavePath(yBase: Float, phase: Double): androidx.compose.ui.graphics.Path {
                val path = androidx.compose.ui.graphics.Path()
                for (step in 0..96) {
                    val x = width * step / 96f
                    val y = yBase + kotlin.math.sin((x / width).toDouble() * (Math.PI * 4.0) + phase).toFloat() * 7f
                    if (step == 0) path.moveTo(x, y) else path.lineTo(x, y)
                }
                return path
            }
            val upperPath = wavePath(bandTop + 15f, wavePhase.toDouble())
            val lowerPath = wavePath(bandBottom - 15f, wavePhase.toDouble() + Math.PI)
            drawPath(upperPath, Color(0x4455C8FF),
                style = androidx.compose.ui.graphics.drawscope.Stroke(width = 13f))
            drawPath(lowerPath, Color(0x4455C8FF),
                style = androidx.compose.ui.graphics.drawscope.Stroke(width = 13f))
            drawPath(upperPath, Color(0xFF69D2FF),
                style = androidx.compose.ui.graphics.drawscope.Stroke(width = 2.2f))
            drawPath(lowerPath, Color(0xFF69D2FF),
                style = androidx.compose.ui.graphics.drawscope.Stroke(width = 2.2f))
        }

        selectedModule?.let { module ->
            AlertDialog(
                onDismissRequest = { selectedModule = null },
                title = { Text(module.name) },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text("Version \${module.version}", color = MaterialTheme.colorScheme.primary)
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
                title = { Text("Uninstall \${module.name}?") },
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
