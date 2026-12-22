package com.luo.apps

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.shape.CutCornerShape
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
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.layout.ContentScale
import coil.compose.AsyncImage
import java.io.File
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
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
                LuoHome(modules = installedModules, onOpen = ::openApp, onOpenModule = ::openModule, onDeleteModule = ::deleteModule)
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

/** Number of rows required by the classic launcher grid. */
internal fun luoAncientLauncherRowCount(appCount: Int, columns: Int = 4): Int =
    if (appCount <= 0 || columns <= 0) 0 else (appCount + columns - 1) / columns

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun LuoHome(
    modules: List<LuoAppModuleManifest>,
    onOpen: (LuoApp) -> Unit,
    onOpenModule: (String) -> Unit,
    onDeleteModule: (String) -> Unit
) {
    val haptics = LocalHapticFeedback.current
    var selectedModule by remember { mutableStateOf<LuoAppModuleManifest?>(null) }
    var confirmUninstall by remember { mutableStateOf<LuoAppModuleManifest?>(null) }
    val intro = remember { Animatable(0f) }
    LaunchedEffect(Unit) { intro.animateTo(1f, tween(850, easing = FastOutSlowInEasing)) }

    val context = LocalContext.current
    val apps = remember(modules, context) {
        LuoApp.entries.map { LuoLauncherItem(it.title, it.icon, builtIn = it) } +
            modules.map { LuoLauncherItem(it.name, Icons.Rounded.Apps, moduleId = it.id,
                moduleIconFile = LuoAppModuleStore.iconFile(context, it)) }
    }

    Box(
        Modifier.fillMaxSize().background(
            Brush.linearGradient(listOf(Color(0xFF202630), Ink, Color(0xFF0B0D11)))
        ),
        contentAlignment = Alignment.Center
    ) {
        Box(
            Modifier.size(300.dp).blur(90.dp)
                .background(Color(0x227F91A8), CircleShape)
        )
        Column(
            modifier = Modifier.fillMaxSize()
                .windowInsetsPadding(WindowInsets.safeDrawing)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 28.dp),
            verticalArrangement = Arrangement.spacedBy(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            apps.chunked(4).forEachIndexed { rowIndex, rowApps ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    rowApps.forEachIndexed { columnIndex, app ->
                        val slot = rowIndex * 4 + columnIndex
                        Column(
                            modifier = Modifier.weight(1f)
                                .combinedClickable(
                                    onClick = {
                                        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                        app.builtIn?.let(onOpen) ?: app.moduleId?.let(onOpenModule)
                                    },
                                    onLongClick = {
                                        selectedModule = modules.firstOrNull { it.id == app.moduleId }
                                    }
                                )
                                .graphicsLayer {
                                    val progress = (intro.value - slot * 0.025f).coerceIn(0f, 1f)
                                    alpha = progress
                                    scaleX = 0.82f + progress * 0.18f
                                    scaleY = 0.82f + progress * 0.18f
                                },
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            AppOrb(app, 72.dp)
                            Text(
                                app.title.removePrefix("Luo "),
                                color = Silver.copy(alpha = 0.92f),
                                fontSize = 11.sp,
                                maxLines = 1,
                                textAlign = TextAlign.Center
                            )
                        }
                    }
                    repeat(4 - rowApps.size) { Spacer(Modifier.weight(1f)) }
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
                    Text("Installed inside Luo Apps. Long-press an app icon to manage it.",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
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

@Composable
private fun AppOrb(app: LuoLauncherItem, size: androidx.compose.ui.unit.Dp) {
    Surface(
        modifier = Modifier.size(size),
        shape = CircleShape,
        color = Color(0x2EFFFFFF),
        border = BorderStroke(1.dp, Color(0x66FFFFFF)),
        shadowElevation = 18.dp
    ) {
        Box(
            Modifier.background(Brush.linearGradient(listOf(Color(0x55FFFFFF), Color(0x08000000)))),
            contentAlignment = Alignment.Center
        ) {
            if (app.moduleIconFile?.exists() == true) {
                AsyncImage(model = app.moduleIconFile, contentDescription = app.title,
                    contentScale = ContentScale.Fit, modifier = Modifier.size(size * 0.58f))
            } else {
                Icon(app.icon, contentDescription = app.title, tint = Silver, modifier = Modifier.size(size * 0.37f))
            }
        }
    }
}
