package com.luo.apps

import android.app.Activity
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
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.StickyNote2
import androidx.compose.material.icons.rounded.CameraAlt
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.PhotoLibrary
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.CalendarMonth
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.Wifi
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Language
import androidx.compose.material.icons.rounded.Email
import androidx.compose.material.icons.rounded.Brush
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.Apps
import androidx.compose.material.icons.rounded.Calculate
import androidx.compose.material.icons.rounded.Code
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.DocumentScanner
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
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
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

internal data class LuoLauncherOrbitSlot(val ring: Int, val index: Int, val count: Int)

/** Assigns every app to a deterministic inner (8) or outer orbit slot. */
internal fun luoLauncherOrbitSlot(slot: Int, appCount: Int): LuoLauncherOrbitSlot? {
    if (appCount <= 0 || slot !in 0 until appCount) return null
    val innerCount = minOf(8, appCount)
    return if (slot < innerCount) {
        LuoLauncherOrbitSlot(ring = 0, index = slot, count = innerCount)
    } else {
        LuoLauncherOrbitSlot(ring = 1, index = slot - innerCount, count = appCount - innerCount)
    }
}

/** Maps each vertical row to exactly four consecutive launcher entries. */
internal fun luoWaveAppIndex(row: Int, column: Int, appCount: Int): Int? =
    if (appCount <= 0) null else Math.floorMod(row * 4 + column, appCount)

/** Horizontal swipes advance or reverse the four launcher spaces with safe wraparound. */
internal fun luoLauncherSpaceAfterSwipe(currentIndex: Int, deltaX: Float, spaceCount: Int = 4): Int =
    if (spaceCount <= 0) 0 else Math.floorMod(currentIndex + if (deltaX < 0f) 1 else -1, spaceCount)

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

/** Moves the 4-icon launcher window in response to a horizontal flick. */
internal fun luoLauncherRotationAfterSwipe(currentRotation: Int, deltaX: Float, appCount: Int, pageSize: Int = 4): Int =
    if (appCount <= 0) 0 else Math.floorMod(
        currentRotation + if (deltaX < 0f) pageSize.coerceAtLeast(1) else -pageSize.coerceAtLeast(1),
        appCount
    )

internal enum class LuoApp(val title: String, val icon: ImageVector) {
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
    Browser("Luo Browser", Icons.Rounded.Language),
    Mail("Luo Mail", Icons.Rounded.Email),
    Paint("Luo Paint", Icons.Rounded.Brush),
    Share("Luo Share", Icons.Rounded.Share),
    Calculator("Luo Calculator", Icons.Rounded.Calculate),
    Code("Luo Code", Icons.Rounded.Code),
    Scanner("Luo MD Scanner", Icons.Rounded.DocumentScanner)
}

internal fun luoLauncherTarget(app: LuoApp): Class<out Activity> = when (app) {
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
    LuoApp.Browser -> BrowserActivity::class.java
    LuoApp.Mail -> MailActivity::class.java
    LuoApp.Paint -> LuoPaintStudioActivity::class.java
    LuoApp.Share -> LuoShareActivity::class.java
    LuoApp.Calculator -> LuoCalculatorActivity::class.java
    LuoApp.Code -> LuoCodeActivity::class.java
    LuoApp.Scanner -> LuoScannerActivity::class.java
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
        val target = luoLauncherTarget(app)
        if (app != LuoApp.Settings && AppLockPrefs.isEnabled(this)) {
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

private enum class LuoLauncherSpace(val label: String) {
    Universe("Universe"), Constellation("Constellation"), Spaces("Spaces"), Core("Core")
}

private fun launcherCategory(item: LuoLauncherItem): String = when (item.builtIn) {
    LuoApp.Gallery, LuoApp.Camera, LuoApp.Music, LuoApp.Paint -> "Create"
    LuoApp.Notes, LuoApp.Files, LuoApp.Planner, LuoApp.Recorder, LuoApp.Scanner, LuoApp.Calculator -> "Work"
    LuoApp.Network, LuoApp.Browser, LuoApp.Mail, LuoApp.Share -> "Connect"
    LuoApp.Settings, LuoApp.Ai, LuoApp.Code -> "System"
    null -> "Installed"
}

@Composable
private fun LuoHome(
    modules: List<LuoAppModuleManifest>,
    onOpen: (LuoApp) -> Unit,
    onOpenModule: (String) -> Unit,
    onDeleteModule: (String) -> Unit
) {
    val context = LocalContext.current
    val haptics = LocalHapticFeedback.current
    var selectedModule by remember { mutableStateOf<LuoAppModuleManifest?>(null) }
    var confirmUninstall by remember { mutableStateOf<LuoAppModuleManifest?>(null) }
    var rotation by remember { mutableIntStateOf(0) }
    var fieldLean by remember { mutableFloatStateOf(0f) }
    var singularity by remember { mutableStateOf(false) }
    val apps = remember(modules, context) {
        LuoApp.entries.map { LuoLauncherItem(it.title, it.icon, builtIn = it) } +
            modules.map { LuoLauncherItem(it.name, Icons.Rounded.Apps, moduleId = it.id,
                moduleIconFile = LuoAppModuleStore.iconFile(context, it)) }
    }
    val orderedApps = remember(apps, rotation) {
        if (apps.isEmpty()) emptyList() else apps.indices.map { apps[Math.floorMod(it + rotation, apps.size)] }
    }
    val motion = rememberInfiniteTransition(label = "luoSpatialField")
    val phase by motion.animateFloat(
        initialValue = 0f,
        targetValue = (Math.PI * 2.0).toFloat(),
        animationSpec = infiniteRepeatable(
            animation = tween(18000, easing = androidx.compose.animation.core.LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "chromeDrift"
    )
    val lean by animateFloatAsState(
        targetValue = fieldLean,
        animationSpec = spring(dampingRatio = Spring.DampingRatioMediumBouncy, stiffness = Spring.StiffnessLow),
        label = "fieldLean"
    )
    val corePulse by animateFloatAsState(
        targetValue = if (singularity) 1.18f else 1f,
        animationSpec = spring(dampingRatio = Spring.DampingRatioLowBouncy, stiffness = Spring.StiffnessMediumLow),
        label = "corePulse"
    )

    Box(
        Modifier.fillMaxSize()
            .pointerInput(apps.size) {
                var drag = androidx.compose.ui.geometry.Offset.Zero
                detectDragGestures(
                    onDragStart = { drag = androidx.compose.ui.geometry.Offset.Zero },
                    onDrag = { change, delta ->
                        change.consume()
                        drag += delta
                        fieldLean = (drag.y / 18f).coerceIn(-8f, 8f)
                    },
                    onDragEnd = {
                        if (kotlin.math.abs(drag.x) > 72f && kotlin.math.abs(drag.x) > kotlin.math.abs(drag.y) * 1.12f) {
                            rotation = luoLauncherRotationAfterSwipe(rotation, drag.x, apps.size)
                            haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        } else if (kotlin.math.abs(drag.y) > 88f) {
                            singularity = !singularity
                            haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                        }
                        fieldLean = 0f
                    },
                    onDragCancel = { fieldLean = 0f }
                )
            }
    ) {
        androidx.compose.foundation.Canvas(Modifier.fillMaxSize()) {
            val w = size.width
            val h = size.height
            val center = androidx.compose.ui.geometry.Offset(w * 0.5f, h * 0.48f)
            drawRect(
                Brush.verticalGradient(
                    listOf(Color(0xFF05070B), Color(0xFF0A0E15), Color(0xFF05070B))
                )
            )
            drawCircle(
                Brush.radialGradient(
                    listOf(Color(0x334A9DEB), Color(0x142A5D8C), Color.Transparent),
                    center,
                    w * 0.72f
                ),
                w * 0.72f,
                center
            )
            repeat(5) { layer ->
                val t = phase * (0.12f + layer * 0.012f) + layer * 1.16f
                val y = h * (0.17f + layer * 0.145f)
                val path = Path().apply {
                    moveTo(-w * 0.08f, y + kotlin.math.sin(t) * h * 0.035f)
                    cubicTo(
                        w * 0.18f, y - h * 0.12f + kotlin.math.cos(t) * h * 0.07f,
                        w * 0.38f, y + h * 0.13f + kotlin.math.sin(t + 1f) * h * 0.045f,
                        w * 0.61f, y - h * 0.015f + kotlin.math.cos(t + 2f) * h * 0.055f
                    )
                    cubicTo(
                        w * 0.82f, y - h * 0.10f + kotlin.math.sin(t + 2.5f) * h * 0.06f,
                        w * 0.91f, y + h * 0.08f + kotlin.math.cos(t + 3f) * h * 0.045f,
                        w * 1.08f, y + kotlin.math.sin(t + 4f) * h * 0.035f
                    )
                }
                drawPath(
                    path,
                    Brush.horizontalGradient(
                        listOf(Color.Transparent, Color(0x174B8BC4), Color(0x2A9FB8D8), Color(0x124B8BC4), Color.Transparent)
                    ),
                    style = Stroke(width = (if (layer == 2) 1.8f else 0.9f).dp.toPx())
                )
            }
            // Fine chrome glints give the background depth without competing with the app sculptures.
            repeat(22) { index ->
                val x = ((index * 73) % 101) / 100f * w
                val y = ((index * 47) % 97) / 100f * h
                val twinkle = (kotlin.math.sin(phase * 1.4f + index) + 1f) * 0.5f
                drawCircle(Color(0xFFBBD8F3).copy(alpha = 0.08f + twinkle * 0.12f), 0.7.dp.toPx(), androidx.compose.ui.geometry.Offset(x, y))
            }
        }

        Column(
            Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing)
                .padding(horizontal = 18.dp, vertical = 16.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            // A small dimensional Luo core is the only branding in the icon-only home field.
            Surface(
                modifier = Modifier.size(48.dp).graphicsLayer {
                    rotationY = kotlin.math.sin(phase * 0.45f) * 8f
                    rotationX = kotlin.math.cos(phase * 0.36f) * 5f
                    cameraDistance = 28f * density
                    scaleX = corePulse
                    scaleY = corePulse
                }.clickable {
                    singularity = !singularity
                    haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                },
                shape = RoundedCornerShape(17.dp),
                color = Color(0xFF0A0E15),
                border = BorderStroke(1.dp, Brush.linearGradient(listOf(Color(0xFFE5F0FF), Color(0xFF4C8DBD), Color(0xFF657487)))),
                shadowElevation = 22.dp
            ) {
                Box(
                    Modifier.fillMaxSize().background(
                        Brush.radialGradient(listOf(Color(0xFF435D78), Color(0xFF151F2B), Color(0xFF070A10)))
                    ),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        "L",
                        color = Color(0xFFE9F2FF),
                        style = MaterialTheme.typography.headlineMedium,
                        fontWeight = androidx.compose.ui.text.font.FontWeight.Light
                    )
                }
            }

            Spacer(Modifier.weight(0.7f))

            Column(
                Modifier.fillMaxWidth().graphicsLayer {
                    rotationX = lean
                    cameraDistance = 34f * density
                },
                verticalArrangement = Arrangement.spacedBy(19.dp)
            ) {
                orderedApps.chunked(4).forEachIndexed { rowIndex, rowApps ->
                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(11.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        rowApps.forEachIndexed { columnIndex, app ->
                            Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
                                LuoSpatialIcon(
                                    app = app,
                                    slot = rowIndex * 4 + columnIndex,
                                    phase = phase,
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
                        repeat(4 - rowApps.size) { Spacer(Modifier.weight(1f)) }
                    }
                }
            }

            Spacer(Modifier.weight(0.7f))

            // Four tactile page marks; a horizontal flick moves the next group of sculptures forward.
            Row(
                horizontalArrangement = Arrangement.spacedBy(7.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                repeat(4) { page ->
                    val active = page == (if (apps.isEmpty()) 0 else (rotation / 4) % 4)
                    Box(
                        Modifier.width(if (active) 23.dp else 6.dp)
                            .height(4.dp)
                            .clip(CircleShape)
                            .background(if (active) Color(0xFFD9E7F7) else Color(0xFF465363))
                    )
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
                    Text("Version " + module.version, color = MaterialTheme.colorScheme.primary)
                    if (module.description.isNotBlank()) Text(module.description)
                    Text(
                        "Installed inside Luo Apps. Long-press an app icon to manage it.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = { selectedModule = null; confirmUninstall = module }) {
                    Text("Uninstall", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = { TextButton(onClick = { selectedModule = null }) { Text("Close") } }
        )
    }
    confirmUninstall?.let { module ->
        AlertDialog(
            onDismissRequest = { confirmUninstall = null },
            title = { Text("Uninstall " + module.name + "?") },
            text = {
                Text("This removes the installed copy from Luo Apps. Your original project files in Luo Code will not be deleted.")
            },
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

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun LuoSpatialIcon(
    app: LuoLauncherItem,
    slot: Int,
    phase: Float,
    onClick: () -> Unit,
    onLongClick: () -> Unit
) {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    var touchTiltX by remember { mutableFloatStateOf(0f) }
    var touchTiltY by remember { mutableFloatStateOf(0f) }
    val tiltX by animateFloatAsState(
        targetValue = touchTiltX + if (pressed) 5f else 0f,
        animationSpec = spring(dampingRatio = Spring.DampingRatioMediumBouncy, stiffness = Spring.StiffnessMedium),
        label = "iconTiltX"
    )
    val tiltY by animateFloatAsState(
        targetValue = touchTiltY + if (pressed) -5f else 0f,
        animationSpec = spring(dampingRatio = Spring.DampingRatioMediumBouncy, stiffness = Spring.StiffnessMedium),
        label = "iconTiltY"
    )
    val bob = kotlin.math.sin(phase * 0.62f + slot * 0.72f)
    val shimmer = (kotlin.math.sin(phase * 0.8f + slot * 0.91f) + 1f) * 0.5f
    val accent = when (slot % 5) {
        0 -> Color(0xFF8CCBFF)
        1 -> Color(0xFFB7C8DC)
        2 -> Color(0xFF6FADE0)
        3 -> Color(0xFFDAE5F3)
        else -> Color(0xFF7195B8)
    }
    val shape = when (slot % 4) {
        0 -> RoundedCornerShape(23.dp)
        1 -> CircleShape
        2 -> CutCornerShape(14.dp)
        else -> RoundedCornerShape(topStart = 24.dp, topEnd = 10.dp, bottomEnd = 24.dp, bottomStart = 10.dp)
    }
    val density = LocalDensity.current

    Box(
        Modifier.size(72.dp)
            .graphicsLayer {
                cameraDistance = 28f * density.density
                rotationX = tiltX + kotlin.math.sin(phase * 0.28f + slot) * 1.8f
                rotationY = tiltY + kotlin.math.cos(phase * 0.24f + slot * 0.5f) * 2.2f
                rotationZ = kotlin.math.sin(phase * 0.2f + slot) * 0.7f
                translationY = bob * 2.2f * density.density
                translationZ = if (pressed) 14f * density.density else 0f
                val scale = if (pressed) 0.965f else 1f
                scaleX = scale
                scaleY = scale
            }
            .pointerInput(app.title) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    val width = size.width.coerceAtLeast(1).toFloat()
                    val height = size.height.coerceAtLeast(1).toFloat()
                    fun updateTilt(x: Float, y: Float) {
                        touchTiltY = ((x / width) - 0.5f) * 22f
                        touchTiltX = (0.5f - (y / height)) * 22f
                    }
                    updateTilt(down.position.x, down.position.y)
                    do {
                        val event = awaitPointerEvent(PointerEventPass.Initial)
                        val change = event.changes.firstOrNull() ?: break
                        if (!change.pressed) break
                        updateTilt(change.position.x, change.position.y)
                    } while (true)
                    touchTiltX = 0f
                    touchTiltY = 0f
                }
            },
        contentAlignment = Alignment.Center
    ) {
        Box(
            Modifier.fillMaxSize().blur(13.dp)
                .background(
                    Brush.radialGradient(listOf(accent.copy(alpha = 0.34f + shimmer * 0.13f), Color.Transparent)),
                    shape
                )
        )
        // The offset dark extrusion is the visible sidewall of each sculpted icon.
        Box(
            Modifier.fillMaxSize().offset(y = 6.dp)
                .clip(shape)
                .background(Brush.verticalGradient(listOf(Color(0xFF222B37), Color(0xFF030508))))
        )
        Surface(
            modifier = Modifier.fillMaxSize().padding(bottom = 5.dp)
                .combinedClickable(
                    interactionSource = interaction,
                    indication = null,
                    onClick = onClick,
                    onLongClick = onLongClick
                ),
            shape = shape,
            color = Color(0xFF0A0E15),
            border = BorderStroke(
                1.15.dp,
                Brush.linearGradient(
                    listOf(
                        Color(0xFFF0F5FC).copy(alpha = 0.92f),
                        accent.copy(alpha = 0.72f),
                        Color(0xFF46576A),
                        Color(0xFFC9D5E4).copy(alpha = 0.84f)
                    )
                )
            ),
            shadowElevation = if (pressed) 8.dp else 20.dp
        ) {
            Box(
                Modifier.fillMaxSize().background(
                    Brush.radialGradient(
                        listOf(Color(0xFF39495B), Color(0xFF182331), Color(0xFF080B11))
                    )
                ),
                contentAlignment = Alignment.Center
            ) {
                Box(
                    Modifier.fillMaxSize().padding(4.dp).clip(shape)
                        .background(
                            Brush.linearGradient(
                                listOf(Color(0x36FFFFFF), Color.Transparent, Color(0x223B8ACB))
                            )
                        )
                )
                Box(
                    Modifier.align(Alignment.TopCenter).fillMaxWidth(0.62f).height(1.2.dp)
                        .background(
                            Brush.horizontalGradient(
                                listOf(Color.Transparent, Color(0xFFEAF5FF).copy(alpha = 0.9f), Color.Transparent)
                            )
                        )
                )
                Box(
                    Modifier.size(45.dp).clip(CircleShape)
                        .background(
                            Brush.radialGradient(
                                listOf(accent.copy(alpha = 0.25f), Color(0x161B2734), Color.Transparent)
                            )
                        ),
                    contentAlignment = Alignment.Center
                ) {
                    when {
                        app.moduleIconFile != null -> AsyncImage(
                            model = app.moduleIconFile,
                            contentDescription = app.title,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.size(33.dp).clip(CircleShape)
                        )
                        app.builtIn == LuoApp.Ai -> LuoAiAvatar(Modifier.size(34.dp))
                        else -> Box(contentAlignment = Alignment.Center) {
                            // A dark offset silhouette and a raised chrome face make the glyph read as a tiny 3D object.
                            Icon(
                                imageVector = app.icon,
                                contentDescription = null,
                                tint = Color(0xFF02050A),
                                modifier = Modifier.size(33.dp).offset(y = 1.8.dp)
                            )
                            Icon(
                                imageVector = app.icon,
                                contentDescription = app.title,
                                tint = Color(0xFFE8F0FA),
                                modifier = Modifier.size(32.dp).graphicsLayer {
                                    translationZ = 5f * density.density
                                    shadowElevation = 4f * density.density
                                }
                            )
                        }
                    }
                }
                Box(
                    Modifier.align(Alignment.BottomCenter).fillMaxWidth(0.48f).height(2.dp)
                        .background(accent.copy(alpha = 0.14f + shimmer * 0.16f))
                )
            }
        }
    }
}
