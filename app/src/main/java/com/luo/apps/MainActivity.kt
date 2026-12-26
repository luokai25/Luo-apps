package com.luo.apps

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.clickable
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
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.zIndex
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontWeight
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

private val Ink get() = LuoPalette.background
private val Silver get() = LuoPalette.text
private val Muted get() = LuoPalette.muted
private val UpperInk get() = LuoPalette.upper
private val OrbGraphite get() = LuoPalette.surfaceRaised
private val SilverEdge get() = LuoPalette.silverBorder
private val SilverHighlight get() = LuoPalette.silverHighlight
private val ManropeFamily = FontFamily(Font(R.font.manrope, FontWeight.Normal))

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

/** Moves an item to a grid target without ever inserting beyond the final valid index. */
internal fun luoLauncherMoveItem(keys: List<String>, movingKey: String, targetKey: String, emptyTarget: Boolean = false): List<String> {
    val from = keys.indexOf(movingKey)
    if (from < 0 || movingKey == targetKey) return keys
    // An empty cell is a real destination at the end of the populated grid.
    // A stale/nonexistent app target must be ignored rather than silently appending.
    val targetIndex = if (emptyTarget) keys.size else keys.indexOf(targetKey)
    if (targetIndex < 0) return keys
    val result = keys.toMutableList()
    result.removeAt(from)
    // Dropping on an app means taking that app's exact slot. Account for the
    // source removal when it was positioned before the destination.
    val insertionIndex = if (emptyTarget) result.size else targetIndex - if (from < targetIndex) 1 else 0
    result.add(insertionIndex.coerceIn(0, result.size), movingKey)
    return result
}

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
    Word("Luo Word", Icons.Rounded.Description)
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
    LuoApp.Word -> LuoWordActivity::class.java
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
    val context = LocalContext.current
    LuoThemePrefs.refresh(context)
    MaterialTheme(
        colorScheme = if (LuoThemePrefs.isLight) lightColorScheme(
            background = LuoPalette.background, surface = LuoPalette.surface,
            primary = LuoPalette.silverHighlight, onBackground = LuoPalette.text, onSurface = LuoPalette.text
        ) else darkColorScheme(
            background = LuoPalette.background, surface = LuoPalette.surface,
            primary = LuoPalette.silverHighlight, onBackground = LuoPalette.text, onSurface = LuoPalette.text
        ),
        typography = Typography(
            headlineMedium = androidx.compose.ui.text.TextStyle(fontFamily = ManropeFamily, fontWeight = FontWeight.Medium, letterSpacing = 3.sp),
            titleMedium = androidx.compose.ui.text.TextStyle(fontFamily = FontFamily.SansSerif, fontWeight = FontWeight.Medium),
            bodyMedium = androidx.compose.ui.text.TextStyle(fontFamily = FontFamily.SansSerif, fontWeight = FontWeight.Normal),
            bodySmall = androidx.compose.ui.text.TextStyle(fontFamily = FontFamily.SansSerif, fontWeight = FontWeight.Normal)
        ), content = content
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
    val context = LocalContext.current
    var selectedModule by remember { mutableStateOf<LuoAppModuleManifest?>(null) }
    var confirmUninstall by remember { mutableStateOf<LuoAppModuleManifest?>(null) }
    var searchQuery by remember { mutableStateOf("") }
    val haptic = LocalHapticFeedback.current
    val defaultOrder = remember {
        listOf("Camera","Files","Gallery","Music","Notes","Recorder","Planner","Paint",
            "Network","Browser","Mail","Share","Word","Code","Ai","Calculator","Settings")
            .map { "builtin:$it" }
    }
    val orderPrefs = remember(context) {
        context.getSharedPreferences("luo_launcher_layout", android.content.Context.MODE_PRIVATE)
    }
    var orderedKeys by remember(context) {
        mutableStateOf(orderPrefs.getString("order", null)?.split("\n")?.filter { it.isNotBlank() } ?: defaultOrder)
    }
    val itemBounds = remember { mutableStateMapOf<String, Rect>() }
    var draggingKey by remember { mutableStateOf<String?>(null) }
    var hoveredKey by remember { mutableStateOf<String?>(null) }
    val apps = remember(modules, context) {
        LuoApp.entries.map { LuoLauncherItem(it.title, it.icon, builtIn=it, stableKey="builtin:${it.name}") } +
            modules.sortedBy { it.name.lowercase(java.util.Locale.ROOT) }.map {
                LuoLauncherItem(it.name, Icons.Rounded.Apps, moduleId=it.id,
                    moduleIconFile=LuoAppModuleStore.iconFile(context,it), stableKey="module:${it.id}")
            }
    }
    val orderedApps = remember(apps, orderedKeys) {
        val byKey = apps.associateBy { it.stableKey }
        (orderedKeys.mapNotNull { byKey[it] } + apps.filter { it.stableKey !in orderedKeys })
    }
    val filtered = remember(orderedApps,searchQuery) {
        val q=searchQuery.trim().lowercase(java.util.Locale.ROOT)
        if(q.isEmpty()) orderedApps else orderedApps.filter { it.title.lowercase(java.util.Locale.ROOT).contains(q) }
    }
    Box(Modifier.fillMaxSize()) {
        LuoGlassBackdrop {}
        Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing)
            .padding(horizontal=16.dp, vertical=10.dp), verticalArrangement=Arrangement.spacedBy(9.dp)) {
            Surface(Modifier.fillMaxWidth(), shape=RoundedCornerShape(17.dp),
                color=LuoThemeColor(Color(0xFF11151B)).copy(alpha=.96f),
                border=BorderStroke(.7.dp, LuoThemeColor(Color(0xFF4B535E)).copy(alpha=.48f)), shadowElevation=2.dp) {
                Row(Modifier.height(53.dp).padding(horizontal=14.dp),
                    verticalAlignment=Alignment.CenterVertically, horizontalArrangement=Arrangement.spacedBy(11.dp)) {
                    Icon(Icons.Rounded.Search, null, tint=Muted, modifier=Modifier.size(21.dp))
                    androidx.compose.foundation.text.BasicTextField(
                        value=searchQuery, onValueChange={searchQuery=it}, modifier=Modifier.weight(1f),
                        singleLine=true, textStyle=androidx.compose.ui.text.TextStyle(color=Silver,fontSize=15.sp,fontFamily=ManropeFamily),
                        cursorBrush=Brush.verticalGradient(listOf(SilverHighlight,SilverEdge)),
                        decorationBox={ inner -> Box { if(searchQuery.isEmpty()) Text("Search apps",color=Muted,fontSize=15.sp); inner() } }
                    )
                    if(searchQuery.isNotEmpty()) IconButton(onClick={searchQuery=""},modifier=Modifier.size(28.dp)) {
                        Icon(Icons.Rounded.Close,"Clear search",tint=Muted,modifier=Modifier.size(18.dp))
                    }
                }
            }
            if(filtered.isEmpty()) {
                Box(Modifier.weight(1f).fillMaxWidth(),contentAlignment=Alignment.Center) {
                    Column(horizontalAlignment=Alignment.CenterHorizontally) {
                        Icon(Icons.Rounded.SearchOff,null,tint=Muted,modifier=Modifier.size(34.dp))
                        Text("No apps found",color=Silver,fontSize=14.sp)
                        Text("Try another name",color=Muted,fontSize=11.sp)
                    }
                }
            } else BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
                val cols=if(maxWidth<430.dp) 4 else luoAncientLauncherColumnCount(maxWidth.value,82f,12f)
                LazyVerticalGrid(columns=GridCells.Fixed(cols),modifier=Modifier.fillMaxSize(),
                    contentPadding=PaddingValues(top=6.dp,bottom=16.dp),
                    horizontalArrangement=Arrangement.spacedBy(9.dp),verticalArrangement=Arrangement.spacedBy(8.dp)) {
                    items(items=filtered,key={it.stableKey}) { app ->
                        DisposableEffect(app.stableKey) {
                            onDispose { itemBounds.remove(app.stableKey) }
                        }
                        var menu by remember(app.stableKey) { mutableStateOf(false) }
                        val itemInteraction = remember(app.stableKey) { MutableInteractionSource() }
                        var dragOffset by remember(app.stableKey) { mutableStateOf(Offset.Zero) }
                        var dragStartCenter by remember(app.stableKey) { mutableStateOf(Offset.Zero) }
                        val isDragging = draggingKey == app.stableKey
                        val liftScale by animateFloatAsState(
                            targetValue = if (isDragging) 1.12f else 1f,
                            animationSpec = spring(dampingRatio = .62f, stiffness = 420f),
                            label = "launcher-lift"
                        )
                        val liftShadow by animateFloatAsState(
                            targetValue = if (isDragging) 26f else 0f,
                            animationSpec = spring(dampingRatio = .72f, stiffness = 360f),
                            label = "launcher-shadow"
                        )
                        val isDropTarget = hoveredKey == app.stableKey
                        val targetScale by animateFloatAsState(
                            targetValue = if (isDropTarget && !isDragging) 1.045f else 1f,
                            animationSpec = spring(dampingRatio = .68f, stiffness = 520f),
                            label = "launcher-drop-target"
                        )
                        Column(Modifier.fillMaxWidth().heightIn(min=80.dp)
                            .animateItem()
                            .zIndex(if (isDragging) 2f else 0f)
                            .onGloballyPositioned { itemBounds[app.stableKey] = it.boundsInRoot() }
                            .graphicsLayer {
                                translationX = if(isDragging) dragOffset.x else 0f
                                translationY = if(isDragging) dragOffset.y else 0f
                                scaleX = if (isDragging) liftScale else targetScale
                                scaleY = if (isDragging) liftScale else targetScale
                                shadowElevation = if (isDragging) liftShadow else if (isDropTarget) 8f else 0f
                            }
                            .pointerInput(app.stableKey, searchQuery, orderedApps) {
                                if (searchQuery.isEmpty()) {
                                    detectDragGesturesAfterLongPress(
                                        onDragStart = {
                                            draggingKey = app.stableKey
                                            hoveredKey = app.stableKey
                                            dragStartCenter = itemBounds[app.stableKey]?.center ?: Offset.Zero
                                            dragOffset = Offset.Zero
                                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                        },
                                        onDragEnd = {
                                            val center = dragStartCenter + dragOffset
                                            val target = itemBounds.entries.firstOrNull { (key, rect) -> key != app.stableKey && rect.contains(center) }?.key
                                            if (target != null) {
                                                val keys = orderedApps.map { it.stableKey }
                                                val moved = luoLauncherMoveItem(
                                                    keys = keys,
                                                    movingKey = app.stableKey,
                                                    targetKey = target,
                                                    emptyTarget = target.startsWith("empty-slot-")
                                                )
                                                if (moved != keys) {
                                                    orderedKeys = moved
                                                    orderPrefs.edit().putString("order", moved.joinToString("\n")).apply()
                                                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                                }
                                            } else if (dragOffset.getDistance() < 12.dp.toPx()) {
                                                menu = true
                                            }
                                            draggingKey = null
                                            hoveredKey = null
                                            dragOffset = Offset.Zero
                                        },
                                        onDragCancel = {
                                            draggingKey = null
                                            hoveredKey = null
                                            dragOffset = Offset.Zero
                                        },
                                        onDrag = { change, amount ->
                                            change.consume()
                                            dragOffset += amount
                                            val center = dragStartCenter + dragOffset
                                            hoveredKey = itemBounds.entries.firstOrNull { (key, rect) -> key != app.stableKey && rect.contains(center) }?.key
                                        }
                                    )
                                }
                            }
                            .clickable(interactionSource=itemInteraction, indication=null) {
                                app.builtIn?.let(onOpen) ?: app.moduleId?.let(onOpenModule)
                            }
                            .padding(vertical=2.dp),
                            horizontalAlignment=Alignment.CenterHorizontally,verticalArrangement=Arrangement.spacedBy(4.dp)) {
                            Box {
                                AppOrb(app,56.dp,itemInteraction, enableTilt = false)
                                if (hoveredKey == app.stableKey) Box(Modifier.matchParentSize().clip(CircleShape).background(SilverHighlight.copy(alpha=.12f)))
                                DropdownMenu(expanded=menu,onDismissRequest={menu=false}) {
                                    DropdownMenuItem(text={Text("Open app")},onClick={
                                        menu=false; app.builtIn?.let(onOpen) ?: app.moduleId?.let(onOpenModule)
                                    })
                                    if(app.moduleId!=null) DropdownMenuItem(text={Text("App details")},onClick={
                                        menu=false; selectedModule=modules.firstOrNull{it.id==app.moduleId}
                                    })
                                }
                            }
                            Text(app.title.removePrefix("Luo "),color=Silver.copy(alpha=.94f),fontSize=12.sp,
                                lineHeight=14.sp,fontWeight=FontWeight.Medium,maxLines=2,textAlign=TextAlign.Center,
                                overflow=androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                        }
                    }
                    if (searchQuery.isEmpty()) {
                        items(
                            count = (cols - (filtered.size % cols)) % cols,
                            key = { slot -> "empty-slot-$slot" }
                        ) { slot ->
                            val emptyKey = "empty-slot-$slot"
                            DisposableEffect(emptyKey) {
                                onDispose { itemBounds.remove(emptyKey) }
                            }
                            Box(
                                Modifier.fillMaxWidth().heightIn(min = 80.dp)
                                    .animateItemPlacement(animationSpec = spring(dampingRatio = .82f, stiffness = 430f))
                                    .onGloballyPositioned { itemBounds[emptyKey] = it.boundsInRoot() }
                                    .clip(RoundedCornerShape(16.dp))
                                    .background(
                                        if (hoveredKey == emptyKey) SilverHighlight.copy(alpha = .18f)
                                        else Color.Transparent
                                    )
                                    .then(
                                        if (hoveredKey == emptyKey) Modifier.border(
                                            1.dp, SilverHighlight.copy(alpha = .72f), RoundedCornerShape(16.dp)
                                        ) else Modifier
                                    )
                            )
                        }
                    }
                }
            }
        }
    }
    selectedModule?.let { module ->
        AlertDialog(onDismissRequest={selectedModule=null},title={Text(module.name)},
            text={Column(verticalArrangement=Arrangement.spacedBy(6.dp)){
                Text("Version "+module.version,color=MaterialTheme.colorScheme.primary)
                if(module.description.isNotBlank()) Text(module.description)
                Text("Installed inside Luo Apps. Long-press an app icon to manage it.",
                    style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
            }},
            confirmButton={TextButton(onClick={selectedModule=null;confirmUninstall=module}){
                Text("Uninstall",color=MaterialTheme.colorScheme.error)}},
            dismissButton={TextButton(onClick={selectedModule=null}){Text("Close")}})
    }
    confirmUninstall?.let { module ->
        AlertDialog(onDismissRequest={confirmUninstall=null},title={Text("Uninstall "+module.name+"?")},
            text={Text("This removes the installed copy from Luo Apps. Your original project files in Luo Code will not be deleted.")},
            confirmButton={TextButton(onClick={val id=module.id;confirmUninstall=null;onDeleteModule(id)}){
                Text("Uninstall",color=MaterialTheme.colorScheme.error)}},
            dismissButton={TextButton(onClick={confirmUninstall=null}){Text("Keep app")}})
    }
}

@Composable
private fun AppOrb(app: LuoLauncherItem, size: androidx.compose.ui.unit.Dp, interaction: MutableInteractionSource, enableTilt: Boolean = true) {
    val pressed by interaction.collectIsPressedAsState()
    val scale by animateFloatAsState(if(pressed) .955f else 1f, spring(dampingRatio=.48f,stiffness=520f),label="orb-press")
    var tiltX by remember(app.stableKey) { mutableFloatStateOf(0f) }
    var tiltY by remember(app.stableKey) { mutableFloatStateOf(0f) }
    val rotateX by animateFloatAsState(tiltX, spring(dampingRatio=.55f,stiffness=380f), label="orb-tilt-x")
    val rotateY by animateFloatAsState(tiltY, spring(dampingRatio=.55f,stiffness=380f), label="orb-tilt-y")
    Box(Modifier.size(size).graphicsLayer {
        scaleX=scale; scaleY=scale; rotationX=rotateX; rotationY=rotateY; cameraDistance=12f*density
    }.pointerInput(app.stableKey, enableTilt) {
        if (enableTilt) detectDragGestures(onDragEnd={tiltX=0f;tiltY=0f},onDragCancel={tiltX=0f;tiltY=0f}) { change, drag ->
            change.consume()
            tiltY=(tiltY+drag.x*.18f).coerceIn(-4.5f,4.5f)
            tiltX=(tiltX-drag.y*.18f).coerceIn(-4.5f,4.5f)
        }
    }, contentAlignment=Alignment.Center) {
        Box(Modifier.fillMaxSize().shadow(11.dp,CircleShape,ambientColor=Color.Black,spotColor=Color.Black)
            .clip(CircleShape).background(Brush.verticalGradient(listOf(LuoThemeColor(Color(0xFFAEB4BD)),SilverEdge,LuoThemeColor(Color(0xFF303640)),LuoThemeColor(Color(0xFF090B0F)))))) {
            Box(Modifier.fillMaxSize().padding(1.4.dp).clip(CircleShape)
                .background(Brush.verticalGradient(listOf(LuoThemeColor(Color(0xFF343B45)),LuoThemeColor(Color(0xFF10141A)),LuoThemeColor(Color(0xFF07090D)),LuoThemeColor(Color(0xFF030406)))))) {
                Box(Modifier.fillMaxSize().padding(1.dp).clip(CircleShape)
                    .background(Brush.linearGradient(listOf(LuoThemeColor(Color(0xFF07090C)),LuoThemeColor(Color(0xFF030406)),LuoThemeColor(Color(0xFF010203)))))) {
                    Box(Modifier.fillMaxWidth().fillMaxHeight(.36f).align(Alignment.TopCenter)
                        .background(Brush.verticalGradient(listOf(Color.White.copy(alpha=.075f),Color.Transparent))))
                    if(app.moduleIconFile?.exists()==true) AsyncImage(model=app.moduleIconFile,contentDescription=app.title,
                        contentScale=ContentScale.Fit,modifier=Modifier.align(Alignment.Center).size(size*.48f))
                    else {
                        Icon(app.icon,app.title,tint=LuoThemeColor(Color(0xFF252A31)),
                            modifier=Modifier.align(Alignment.Center).offset(x=.7.dp,y=1.4.dp).size(size*.40f))
                        Icon(app.icon,app.title,tint=LuoThemeColor(Color(0xFFE5E9EE)),
                            modifier=Modifier.align(Alignment.Center).offset(x=(-.3).dp,y=(-.5).dp).size(size*.40f))
                    }
                }
            }
        }
        Box(Modifier.fillMaxSize().padding(2.dp).clip(CircleShape)
            .background(Brush.verticalGradient(listOf(Color.White.copy(alpha=.10f),Color.Transparent,Color.Black.copy(alpha=.13f)))))
    }
}
