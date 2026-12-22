package com.luo.apps

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.SearchOff
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Calculate
import androidx.compose.material.icons.rounded.Code
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.DocumentScanner
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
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
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private val Ink = Color(0xFF08090C)
private val Silver = Color(0xFFE8EDF5)

private data class LuoLauncherItem(
    val title: String,
    val icon: ImageVector,
    val builtIn: LuoApp? = null,
    val moduleId: String? = null,
    val moduleIconFile: File? = null,
    val stableKey: String
)

/** Selects a responsive column count without imposing an app-count ceiling. */
internal fun luoAncientLauncherColumnCount(availableWidthDp: Float, minCellWidthDp: Float = 72f, spacingDp: Float = 10f): Int {
    if (!availableWidthDp.isFinite() || availableWidthDp <= 0f || !minCellWidthDp.isFinite() || minCellWidthDp <= 0f || !spacingDp.isFinite() || spacingDp < 0f) return 1
    return kotlin.math.floor((availableWidthDp + spacingDp) / (minCellWidthDp + spacingDp)).toInt().coerceAtLeast(1)
}

/** Computes the number of rows needed for any non-negative app count. */
internal fun luoAncientLauncherRowCount(appCount: Int, columns: Int): Int =
    if (appCount <= 0 || columns <= 0) 0 else 1 + (appCount - 1) / columns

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

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun LuoHome(
    modules: List<LuoAppModuleManifest>,
    onOpen: (LuoApp) -> Unit,
    onOpenModule: (String) -> Unit,
    onDeleteModule: (String) -> Unit
) {
    val haptics = LocalHapticFeedback.current
    val context = LocalContext.current
    var selectedModule by remember { mutableStateOf<LuoAppModuleManifest?>(null) }
    var confirmUninstall by remember { mutableStateOf<LuoAppModuleManifest?>(null) }
    var searchQuery by remember { mutableStateOf("") }

    // Built-ins retain their familiar order; installed modules are appended alphabetically.
    // There is no launcher-side app limit. LazyVerticalGrid composes visible cells only.
    val apps = remember(modules, context) {
        LuoApp.entries.map { app ->
            LuoLauncherItem(app.title, app.icon, builtIn = app, stableKey = "builtin:${app.name}")
        } + modules.sortedBy { it.name.lowercase(java.util.Locale.ROOT) }.map { module ->
            LuoLauncherItem(module.name, Icons.Rounded.Apps, moduleId = module.id,
                moduleIconFile = LuoAppModuleStore.iconFile(context, module), stableKey = "module:${module.id}")
        }
    }
    val filteredApps = remember(apps, searchQuery) {
        val query = searchQuery.trim().lowercase(java.util.Locale.ROOT)
        if (query.isEmpty()) apps else apps.filter { it.title.lowercase(java.util.Locale.ROOT).contains(query) }
    }

    Column(
        modifier = Modifier.fillMaxSize()
            .background(Brush.linearGradient(listOf(Color(0xFF202630), Ink, Color(0xFF0B0D11))))
            .windowInsetsPadding(WindowInsets.safeDrawing)
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(modifier = Modifier.weight(1f)) {
                Text("LUO", color = Silver, fontSize = 23.sp, letterSpacing = 4.sp)
                Text(if (apps.size == 1) "1 app" else "${apps.size} apps",
                    color = Silver.copy(alpha = 0.62f), fontSize = 12.sp)
            }
            Surface(shape = RoundedCornerShape(50), color = Color(0x24FFFFFF),
                border = BorderStroke(1.dp, Color(0x44FFFFFF))) {
                Text("ANCIENT", modifier = Modifier.padding(horizontal = 13.dp, vertical = 7.dp),
                    color = Silver.copy(alpha = 0.78f), fontSize = 10.sp, letterSpacing = 1.5.sp)
            }
        }

        OutlinedTextField(
            value = searchQuery,
            onValueChange = { searchQuery = it },
            modifier = Modifier.fillMaxWidth(),
            singleLine = true,
            placeholder = { Text("Search apps", color = Silver.copy(alpha = 0.48f)) },
            leadingIcon = { Icon(Icons.Rounded.Search, contentDescription = null, tint = Silver.copy(alpha = 0.72f)) },
            trailingIcon = {
                if (searchQuery.isNotEmpty()) IconButton(onClick = { searchQuery = "" }) {
                    Icon(Icons.Rounded.Close, contentDescription = "Clear search", tint = Silver)
                }
            },
            shape = RoundedCornerShape(18.dp),
            colors = OutlinedTextFieldDefaults.colors(
                focusedTextColor = Silver, unfocusedTextColor = Silver,
                focusedBorderColor = Color(0x88FFFFFF), unfocusedBorderColor = Color(0x33FFFFFF),
                cursorColor = Silver, focusedContainerColor = Color(0x18FFFFFF),
                unfocusedContainerColor = Color(0x12FFFFFF)
            )
        )

        if (filteredApps.isEmpty()) {
            Box(modifier = Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                Column(horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Icon(Icons.Rounded.SearchOff, contentDescription = null,
                        tint = Silver.copy(alpha = 0.48f), modifier = Modifier.size(38.dp))
                    Text("No apps found", color = Silver, fontSize = 15.sp)
                    Text("Try another name", color = Silver.copy(alpha = 0.58f), fontSize = 12.sp)
                }
            }
        } else {
            BoxWithConstraints(modifier = Modifier.weight(1f).fillMaxWidth()) {
                val columns = luoAncientLauncherColumnCount(maxWidth.value)
                LazyVerticalGrid(
                    columns = GridCells.Fixed(columns),
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(top = 3.dp, bottom = 20.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    items(items = filteredApps, key = { it.stableKey }) { app ->
                        Column(
                            modifier = Modifier.fillMaxWidth().heightIn(min = 88.dp)
                                .combinedClickable(
                                    onClick = {
                                        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                        app.builtIn?.let(onOpen) ?: app.moduleId?.let(onOpenModule)
                                    },
                                    onLongClick = { selectedModule = modules.firstOrNull { it.id == app.moduleId } }
                                ).padding(horizontal = 2.dp, vertical = 3.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(5.dp)
                        ) {
                            AppOrb(app, 58.dp)
                            Text(app.title.removePrefix("Luo "), color = Silver.copy(alpha = 0.92f),
                                fontSize = 10.sp, lineHeight = 12.sp, maxLines = 2,
                                textAlign = TextAlign.Center,
                                overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                        }
                    }
                }
            }
        }
    }

    selectedModule?.let { module ->
        AlertDialog(onDismissRequest = { selectedModule = null }, title = { Text(module.name) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("Version " + module.version, color = MaterialTheme.colorScheme.primary)
                    if (module.description.isNotBlank()) Text(module.description)
                    Text("Installed inside Luo Apps. Long-press an app icon to manage it.",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            },
            confirmButton = { TextButton(onClick = { selectedModule = null; confirmUninstall = module }) {
                Text("Uninstall", color = MaterialTheme.colorScheme.error)
            } },
            dismissButton = { TextButton(onClick = { selectedModule = null }) { Text("Close") } })
    }
    confirmUninstall?.let { module ->
        AlertDialog(onDismissRequest = { confirmUninstall = null }, title = { Text("Uninstall " + module.name + "?") },
            text = { Text("This removes the installed copy from Luo Apps. Your original project files in Luo Code will not be deleted.") },
            confirmButton = { TextButton(onClick = {
                val id = module.id
                confirmUninstall = null
                onDeleteModule(id)
            }) { Text("Uninstall", color = MaterialTheme.colorScheme.error) } },
            dismissButton = { TextButton(onClick = { confirmUninstall = null }) { Text("Keep app") } })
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
