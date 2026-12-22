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
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectDragGestures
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
import androidx.compose.material.icons.rounded.AutoStories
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
import androidx.compose.ui.res.painterResource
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
    Browser("Luo Browser", Icons.Rounded.Language),
    Mail("Luo Mail", Icons.Rounded.Email),
    Paint("Luo Paint", Icons.Rounded.Brush),
    Share("Luo Share", Icons.Rounded.Share),
    Calculator("Luo Calculator", Icons.Rounded.Calculate),
    Code("Luo Code", Icons.Rounded.Code),
    Word("Luo Word", Icons.Rounded.AutoStories)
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
            LuoApp.Browser -> BrowserActivity::class.java
            LuoApp.Mail -> MailActivity::class.java
            LuoApp.Paint -> LuoPaintStudioActivity::class.java
            LuoApp.Share -> LuoShareActivity::class.java
            LuoApp.Calculator -> LuoCalculatorActivity::class.java
            LuoApp.Code -> LuoCodeActivity::class.java
            LuoApp.Word -> LuoWordActivity::class.java
        }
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
    LuoApp.Notes, LuoApp.Files, LuoApp.Planner, LuoApp.Recorder, LuoApp.Word, LuoApp.Calculator -> "Work"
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
    var spaceIndex by remember { mutableIntStateOf(0) }
    var rotation by remember { mutableIntStateOf(0) }
    var category by remember { mutableStateOf("All") }
    var motionMode by remember { mutableStateOf("Dynamic") }
    var singularity by remember { mutableStateOf(false) }
    val apps = remember(modules, context) {
        LuoApp.entries.map { LuoLauncherItem(it.title, it.icon, builtIn = it) } +
            modules.map { LuoLauncherItem(it.name, Icons.Rounded.Apps, moduleId = it.id,
                moduleIconFile = LuoAppModuleStore.iconFile(context, it)) }
    }
    val space = LuoLauncherSpace.entries[spaceIndex.coerceIn(0, 3)]
    val duration = when (motionMode) { "Calm" -> 26000; "Extreme" -> 8500; else -> 16000 }
    val motion = rememberInfiniteTransition(label = "livingLiquidUniverse")
    val phase by motion.animateFloat(0f, (Math.PI * 2.0).toFloat(),
        infiniteRepeatable(tween(duration, easing = androidx.compose.animation.core.LinearEasing)),
        label = "liquidPhase")
    val coreScale by animateFloatAsState(if (singularity) 1.09f else 1f,
        spring(dampingRatio = Spring.DampingRatioMediumBouncy), label = "coreScale")

    BoxWithConstraints(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing)) {
        val launcherWidth = maxWidth
        val launcherHeight = maxHeight
        val calm = motionMode == "Calm"
        Box(Modifier.fillMaxSize().pointerInput(spaceIndex, apps.size) {
            var drag = androidx.compose.ui.geometry.Offset.Zero
            detectDragGestures(
                onDragStart = { drag = androidx.compose.ui.geometry.Offset.Zero },
                onDrag = { change, delta -> change.consume(); drag += delta },
                onDragEnd = {
                    if (kotlin.math.abs(drag.x) > 76f && kotlin.math.abs(drag.x) > kotlin.math.abs(drag.y) * 1.12f) {
                        if (space == LuoLauncherSpace.Universe) {
                            rotation = Math.floorMod(rotation + if (drag.x < 0f) 3 else -3, apps.size.coerceAtLeast(1))
                        } else spaceIndex = luoLauncherSpaceAfterSwipe(spaceIndex, drag.x)
                        haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    } else if (kotlin.math.abs(drag.y) > 100f) {
                        spaceIndex = if (drag.y < 0f) LuoLauncherSpace.Core.ordinal else LuoLauncherSpace.Universe.ordinal
                    }
                }
            )
        }) {
            androidx.compose.foundation.Canvas(Modifier.fillMaxSize()) {
                val w = size.width; val h = size.height
                repeat(4) { layer ->
                    val y = h * (0.22f + layer * 0.17f)
                    val drift = phase * (if (calm) 0.10f else 0.22f) + layer * 1.4f
                    val path = Path().apply {
                        moveTo(0f, y)
                        cubicTo(w * 0.22f, y + kotlin.math.sin(drift) * h * 0.08f,
                            w * 0.34f, y - h * 0.12f + kotlin.math.cos(drift) * h * 0.05f,
                            w * 0.57f, y + kotlin.math.sin(drift + 1f) * h * 0.07f)
                        cubicTo(w * 0.76f, y + h * 0.11f, w * 0.88f,
                            y - h * 0.08f + kotlin.math.sin(drift + 2f) * h * 0.05f, w, y)
                    }
                    drawPath(path, Brush.horizontalGradient(listOf(Color.Transparent,
                        Color(0x228D9DB2), Color(0x1D42A5FF), Color.Transparent)),
                        style = Stroke(width = if (layer == 1) 1.5.dp.toPx() else 0.8.dp.toPx()))
                }
                val center = androidx.compose.ui.geometry.Offset(w * 0.5f, h * 0.52f)
                drawCircle(Brush.radialGradient(listOf(Color(0x263C91D9), Color.Transparent), center, w * 0.52f),
                    w * 0.52f, center)
            }

            Column(Modifier.fillMaxSize().padding(horizontal = 18.dp, vertical = 10.dp)) {
                Row(Modifier.fillMaxWidth().padding(top = 4.dp),
                    horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Column {
                        Text("LUO", style = MaterialTheme.typography.titleLarge, color = Silver, letterSpacing = 5.sp)
                        Text(space.label.uppercase(), style = MaterialTheme.typography.labelSmall,
                            color = Color(0xFF8294AA), letterSpacing = 2.sp)
                    }
                    Text(apps.size.toString() + " EXPERIENCES", style = MaterialTheme.typography.labelSmall,
                        color = Color(0xFF68788D), letterSpacing = 1.sp)
                }

                Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                    when (space) {
                        LuoLauncherSpace.Universe -> {
                            val count = minOf(12, apps.size)
                            val rx = (launcherWidth * 0.34f).coerceAtLeast(112.dp)
                            val ry = (launcherHeight * 0.27f).coerceAtLeast(100.dp)
                            for (slot in 0 until count) {
                                val app = apps[Math.floorMod(slot + rotation, apps.size)]
                                val angle = (slot.toFloat() / count.coerceAtLeast(1) * Math.PI * 2.0).toFloat() + phase * 0.035f
                                val depth = (kotlin.math.sin(angle) + 1f) * 0.5f
                                Column(Modifier.offset(
                                    x = launcherWidth / 2 + kotlin.math.cos(angle) * rx - 34.dp,
                                    y = launcherHeight * 0.52f + kotlin.math.sin(angle) * ry - 42.dp
                                ).width(68.dp).graphicsLayer {
                                    translationY = if (calm) 0f else kotlin.math.sin(phase + slot) * 2.4f
                                    val scale = (0.82f + depth * 0.18f) * coreScale
                                    scaleX = scale; scaleY = scale; alpha = 0.78f + depth * 0.22f
                                }, horizontalAlignment = Alignment.CenterHorizontally) {
                                    AppOrb(app, 62.dp, phase, slot.toFloat(), depth,
                                        onClick = { haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                            app.builtIn?.let(onOpen) ?: app.moduleId?.let(onOpenModule) },
                                        onLongClick = { selectedModule = modules.firstOrNull { it.id == app.moduleId } })
                                    Text(app.title.removePrefix("Luo "), color = Silver,
                                        style = MaterialTheme.typography.labelSmall, maxLines = 1)
                                }
                            }
                            Surface(Modifier.align(Alignment.Center).size(104.dp)
                                .graphicsLayer { scaleX = coreScale; scaleY = coreScale }
                                .clickable {
                                    singularity = !singularity
                                    rotation = Math.floorMod(rotation + 5, apps.size.coerceAtLeast(1))
                                    haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                }, shape = CircleShape, color = Color(0xE9090D14),
                                border = BorderStroke(1.dp, Brush.sweepGradient(listOf(
                                    Color(0xFFB9C7D8), Color(0xFF3C8ED0), Color(0xFF596575), Color(0xFFE5ECF5)))),
                                shadowElevation = 24.dp) {
                                Box(contentAlignment = Alignment.Center) {
                                    androidx.compose.foundation.Canvas(Modifier.fillMaxSize()) {
                                        drawCircle(Brush.radialGradient(listOf(Color(0x553B9CEB), Color.Transparent)))
                                        drawCircle(Color(0x8849A7F5), size.minDimension * 0.035f,
                                            androidx.compose.ui.geometry.Offset(size.width / 2f, size.height / 2f))
                                    }
                                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                        Text("L", color = Silver, style = MaterialTheme.typography.headlineLarge,
                                            fontWeight = androidx.compose.ui.text.font.FontWeight.Light)
                                        Text(if (singularity) "SINGULARITY" else "CORE",
                                            color = Color(0xFF80BFFF), style = MaterialTheme.typography.labelSmall)
                                    }
                                }
                            }
                            Text("DRAG TO ORBIT  •  TAP AN ORB  •  TOUCH THE CORE",
                                Modifier.align(Alignment.BottomCenter).padding(bottom = 8.dp),
                                color = Color(0xFF65768D), style = MaterialTheme.typography.labelSmall)
                        }

                        LuoLauncherSpace.Constellation -> {
                            Column(Modifier.fillMaxWidth().verticalScroll(androidx.compose.foundation.rememberScrollState()),
                                verticalArrangement = Arrangement.spacedBy(16.dp)) {
                                apps.groupBy(::launcherCategory).forEach { (group, items) ->
                                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                        Row(verticalAlignment = Alignment.CenterVertically) {
                                            Text(group.uppercase(), color = Color(0xFF8DA7C4),
                                                style = MaterialTheme.typography.labelMedium, letterSpacing = 1.5.sp)
                                            Spacer(Modifier.width(8.dp))
                                            Box(Modifier.weight(1f).height(1.dp).background(Color(0x334B5C70)))
                                        }
                                        items.chunked(4).forEach { groupRow ->
                                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                                groupRow.forEach { app ->
                                                    Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                                                        AppOrb(app, 50.dp, phase, 0f, 0f,
                                                            onClick = { app.builtIn?.let(onOpen) ?: app.moduleId?.let(onOpenModule) },
                                                            onLongClick = { selectedModule = modules.firstOrNull { it.id == app.moduleId } })
                                                        Text(app.title.removePrefix("Luo "), color = Silver,
                                                            style = MaterialTheme.typography.labelSmall, maxLines = 1)
                                                    }
                                                }
                                                repeat(4 - groupRow.size) { Spacer(Modifier.weight(1f)) }
                                            }
                                        }
                                    }
                                }
                            }
                        }

                        LuoLauncherSpace.Spaces -> {
                            val categories = listOf("All", "Create", "Work", "Connect", "System", "Installed")
                            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                                Text("Choose a space to focus your universe", color = Silver,
                                    style = MaterialTheme.typography.titleMedium)
                                categories.chunked(3).forEach { row ->
                                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                        row.forEach { value ->
                                            FilterChip(selected = category == value, onClick = { category = value },
                                                label = { Text(value) })
                                        }
                                    }
                                }
                                val filtered = if (category == "All") apps else apps.filter { launcherCategory(it) == category }
                                Column(Modifier.fillMaxWidth().verticalScroll(androidx.compose.foundation.rememberScrollState()),
                                    verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                    filtered.chunked(4).forEach { row ->
                                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                            row.forEach { app ->
                                                Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                                                    AppOrb(app, 52.dp, phase, 0f, 0f,
                                                        onClick = { app.builtIn?.let(onOpen) ?: app.moduleId?.let(onOpenModule) },
                                                        onLongClick = { selectedModule = modules.firstOrNull { it.id == app.moduleId } })
                                                    Text(app.title.removePrefix("Luo "), color = Silver,
                                                        style = MaterialTheme.typography.labelSmall, maxLines = 1)
                                                }
                                            }
                                            repeat(4 - row.size) { Spacer(Modifier.weight(1f)) }
                                        }
                                    }
                                }
                            }
                        }

                        LuoLauncherSpace.Core -> {
                            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(18.dp)) {
                                Text("Luo Core", color = Silver, style = MaterialTheme.typography.headlineMedium)
                                Text("Tune the motion of your living launcher.", color = Color(0xFF8292A7))
                                Text("MOTION PROFILE", color = Color(0xFF8DA7C4),
                                    style = MaterialTheme.typography.labelMedium, letterSpacing = 1.5.sp)
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    listOf("Calm", "Dynamic", "Extreme").forEach { mode ->
                                        FilterChip(selected = motionMode == mode, onClick = { motionMode = mode },
                                            label = { Text(mode) })
                                    }
                                }
                                Surface(color = Color(0x66151C27), shape = MaterialTheme.shapes.large,
                                    border = BorderStroke(1.dp, Color(0x334D6078))) {
                                    Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                        Text("Installed experiences", color = Silver, style = MaterialTheme.typography.titleMedium)
                                        Text(apps.size.toString() + " apps and modules belong to this universe.",
                                            color = Color(0xFF8A9AAF), style = MaterialTheme.typography.bodySmall)
                                        Text("Long-press an installed module in Universe or Constellation to manage it.",
                                            color = Color(0xFF71839A), style = MaterialTheme.typography.bodySmall)
                                    }
                                }
                                TextButton(onClick = {
                                    singularity = !singularity
                                    rotation = Math.floorMod(rotation + 7, apps.size.coerceAtLeast(1))
                                    spaceIndex = LuoLauncherSpace.Universe.ordinal
                                }) { Text("Open the Singularity") }
                            }
                        }
                    }
                }

                Row(Modifier.fillMaxWidth().padding(bottom = 4.dp),
                    horizontalArrangement = Arrangement.SpaceEvenly, verticalAlignment = Alignment.CenterVertically) {
                    LuoLauncherSpace.entries.forEachIndexed { index, item ->
                        TextButton(onClick = {
                            spaceIndex = index
                            haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        }) {
                            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                Box(Modifier.width(if (index == spaceIndex) 22.dp else 5.dp).height(3.dp)
                                    .clip(CircleShape).background(if (index == spaceIndex) Color(0xFF74B9FF) else Color(0x557A8798)))
                                Text(item.label, color = if (index == spaceIndex) Silver else Color(0xFF718095),
                                    style = MaterialTheme.typography.labelSmall)
                            }
                        }
                    }
                }
            }
        }
    }

    selectedModule?.let { module ->
        AlertDialog(onDismissRequest = { selectedModule = null }, title = { Text(module.name) },
            text = { Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("Version " + module.version, color = MaterialTheme.colorScheme.primary)
                if (module.description.isNotBlank()) Text(module.description)
                Text("Installed inside Luo Apps. Long-press an app icon to manage it.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            } },
            confirmButton = { TextButton(onClick = { selectedModule = null; confirmUninstall = module }) {
                Text("Uninstall", color = MaterialTheme.colorScheme.error) } },
            dismissButton = { TextButton(onClick = { selectedModule = null }) { Text("Close") } })
    }
    confirmUninstall?.let { module ->
        AlertDialog(onDismissRequest = { confirmUninstall = null },
            title = { Text("Uninstall " + module.name + "?") },
            text = { Text("This removes the installed copy from Luo Apps. Your original project files in Luo Code will not be deleted.") },
            confirmButton = { TextButton(onClick = {
                val id = module.id; confirmUninstall = null; onDeleteModule(id)
            }) { Text("Uninstall", color = MaterialTheme.colorScheme.error) } },
            dismissButton = { TextButton(onClick = { confirmUninstall = null }) { Text("Keep app") } })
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
        // Living liquid-chrome edge: smooth, independent crescents instead of
        // a web of sharp lines between icons. The highlights orbit very slowly.
        androidx.compose.foundation.Canvas(Modifier.fillMaxSize()) {
            val center = androidx.compose.ui.geometry.Offset(this.size.width / 2f, this.size.height / 2f)
            val radius = this.size.minDimension * 0.465f
            val arcSize = androidx.compose.ui.geometry.Size(radius * 2f, radius * 2f)
            val arcTopLeft = androidx.compose.ui.geometry.Offset(center.x - radius, center.y - radius)
            val angle = motionPhase * 0.52f + motionColumn * 0.31f + motionRow * 0.23f
            val chrome = Brush.sweepGradient(
                listOf(
                    Color.Transparent,
                    Color(0x12DDE5F0),
                    Color(0xA9F1F5FA),
                    Color(0x337C8797),
                    Color.Transparent,
                    Color(0x88D8E0EA),
                    Color.Transparent
                ), center
            )
            drawArc(
                brush = chrome,
                startAngle = angle * 18f - 142f,
                sweepAngle = 238f,
                useCenter = false,
                topLeft = arcTopLeft,
                size = arcSize,
                style = Stroke(width = 1.25.dp.toPx(), cap = StrokeCap.Round)
            )
            drawArc(
                color = Color(0x668E9AAA).copy(alpha = 0.10f + aura * 0.07f),
                startAngle = -angle * 13f + 36f,
                sweepAngle = 72f,
                useCenter = false,
                topLeft = androidx.compose.ui.geometry.Offset(center.x - radius * 0.94f, center.y - radius * 0.94f),
                size = androidx.compose.ui.geometry.Size(radius * 1.88f, radius * 1.88f),
                style = Stroke(width = 2.8.dp.toPx(), cap = StrokeCap.Round)
            )
            val glintAngle = Math.toRadians((angle * 18f - 142f).toDouble())
            val glint = androidx.compose.ui.geometry.Offset(
                center.x + kotlin.math.cos(glintAngle).toFloat() * radius,
                center.y + kotlin.math.sin(glintAngle).toFloat() * radius
            )
            drawCircle(Color(0x99F4F7FC).copy(alpha = 0.30f + aura * 0.22f), 1.35.dp.toPx(), glint)
        }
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
                    app.builtIn == LuoApp.Word -> Image(
                        painter = painterResource(R.drawable.ic_luo_word),
                        contentDescription = app.title,
                        contentScale = ContentScale.Fit,
                        modifier = Modifier.size(size * 0.50f)
                    )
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
