package com.luo.apps

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.ui.input.pointer.pointerInput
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
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.animateFloat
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

private val Ink = Color(0xFF08090C)
private val Silver = Color(0xFFF0F1F4)
private val Muted = Color(0xFF9299A4)
private val UpperInk = Color(0xFF11141A)
private val OrbGraphite = Color(0xFF555B64)
private val SilverEdge = Color(0xFF858C96)
private val SilverHighlight = Color(0xFFAEB4BD)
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
        colorScheme = darkColorScheme(background = Ink, surface = Color(0xFF15191F),
            primary = SilverHighlight, onBackground = Silver, onSurface = Silver),
        typography = Typography(
            headlineMedium = androidx.compose.ui.text.TextStyle(fontFamily = ManropeFamily, fontWeight = FontWeight.Medium, letterSpacing = 3.sp),
            titleMedium = androidx.compose.ui.text.TextStyle(fontFamily = FontFamily.SansSerif, fontWeight = FontWeight.Medium),
            bodyMedium = androidx.compose.ui.text.TextStyle(fontFamily = FontFamily.SansSerif, fontWeight = FontWeight.Normal),
            bodySmall = androidx.compose.ui.text.TextStyle(fontFamily = FontFamily.SansSerif, fontWeight = FontWeight.Normal)
        ), content = content
    )
}

@Composable
private fun OdinBlackness(modifier: Modifier = Modifier) {
    val motion = rememberInfiniteTransition(label = "odin-current")
    val phase by motion.animateFloat(0f, 1f, infiniteRepeatable(tween(14000)), label = "storm")
    Canvas(modifier) {
        drawRect(Brush.verticalGradient(listOf(UpperInk, Ink, Color(0xFF050609))))
        val w = size.width; val h = size.height
        repeat(6) { i ->
            val left = i % 2 == 0
            val edge = if (left) 0f else w
            val sign = if (left) 1f else -1f
            val y = h * (0.08f + i * 0.145f)
            val drift = (phase + i * 0.19f) % 1f
            val path = Path().apply {
                moveTo(edge, y)
                cubicTo(edge + sign*w*0.10f, y+h*0.055f,
                    edge + sign*w*(0.025f+drift*0.045f), y+h*0.18f,
                    edge + sign*w*(0.13f+drift*0.07f), y+h*0.26f)
            }
            val currentAlpha = 0.028f + drift * 0.045f
            // Odinforce: a deep amber corona under a concentrated golden electrical filament.
            drawPath(path, Color(0xFFFF7900).copy(alpha=currentAlpha * 0.52f),
                style=Stroke(width=8.dp.toPx()))
            drawPath(path, Color(0xFFFFB52E).copy(alpha=currentAlpha * 0.72f),
                style=Stroke(width=3.dp.toPx()))
            drawPath(path, Color(0xFFFFE3A0).copy(alpha=currentAlpha * 0.92f),
                style=Stroke(width=0.9.dp.toPx()))
            // Uneven forked discharges branch off the main current at different angles.
            repeat(3) { forkIndex ->
                val forkY = y + h * (0.105f + forkIndex * 0.052f)
                val fork = Path().apply {
                    moveTo(edge + sign*w*(0.035f + forkIndex*0.018f), forkY)
                    lineTo(edge + sign*w*(0.085f + drift*0.025f), forkY + h*0.018f)
                    lineTo(edge + sign*w*(0.066f + forkIndex*0.012f), forkY + h*0.047f)
                    lineTo(edge + sign*w*(0.112f + drift*0.02f), forkY + h*0.071f)
                }
                drawPath(fork, Color(0xFFFF9B1A).copy(alpha=currentAlpha*0.76f),
                    style=Stroke(width=1.05.dp.toPx()))
                drawPath(fork, Color(0xFFFFE6B0).copy(alpha=currentAlpha*0.28f),
                    style=Stroke(width=0.45.dp.toPx()))
            }
            // A broken, angular pulse travels along the side current; it never crosses the app grid.
            val pulseY = y + h * (0.13f + drift * 0.10f)
            val pulse = Path().apply {
                moveTo(edge + sign*w*0.018f, pulseY)
                lineTo(edge + sign*w*0.052f, pulseY + h*0.012f)
                lineTo(edge + sign*w*0.039f, pulseY + h*0.029f)
                lineTo(edge + sign*w*0.092f, pulseY + h*0.044f)
                lineTo(edge + sign*w*0.074f, pulseY + h*0.061f)
            }
            drawPath(pulse, Color(0xFFFFC24B).copy(alpha=currentAlpha*0.92f),
                style=Stroke(width=1.15.dp.toPx()))
            // Brief bright nodes make the current feel charged, not like a static wallpaper.
            val nodeX = edge + sign*w*(0.074f + drift*0.045f)
            drawCircle(Color(0xFFFFD98A).copy(alpha=currentAlpha*0.65f),
                radius=1.25.dp.toPx(), center=Offset(nodeX,pulseY+h*0.061f))
        }
        drawRect(Brush.horizontalGradient(listOf(Color.Black.copy(alpha=.32f), Color.Transparent, Color.Black.copy(alpha=.32f))))
    }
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
    val apps = remember(modules, context) {
        LuoApp.entries.map { LuoLauncherItem(it.title, it.icon, builtIn=it, stableKey="builtin:${it.name}") } +
            modules.sortedBy { it.name.lowercase(java.util.Locale.ROOT) }.map {
                LuoLauncherItem(it.name, Icons.Rounded.Apps, moduleId=it.id,
                    moduleIconFile=LuoAppModuleStore.iconFile(context,it), stableKey="module:${it.id}")
            }
    }
    val filtered = remember(apps,searchQuery) {
        val q=searchQuery.trim().lowercase(java.util.Locale.ROOT)
        if(q.isEmpty()) apps else apps.filter { it.title.lowercase(java.util.Locale.ROOT).contains(q) }
    }
    Box(Modifier.fillMaxSize()) {
        OdinBlackness(Modifier.fillMaxSize())
        Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing)
            .padding(horizontal=16.dp, vertical=12.dp), verticalArrangement=Arrangement.spacedBy(10.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment=Alignment.CenterVertically) {
                Column(Modifier.weight(1f), verticalArrangement=Arrangement.spacedBy(0.dp)) {
                    Text("LUO", color=Silver, fontSize=25.sp, letterSpacing=5.sp,
                        fontFamily=FontFamily.SansSerif, fontWeight=FontWeight.Medium)
                    Text("${apps.size} apps", color=Muted, fontSize=11.sp)
                }
            }
            Surface(Modifier.fillMaxWidth(), shape=RoundedCornerShape(17.dp),
                color=Color(0xFF11151B).copy(alpha=.96f),
                border=BorderStroke(.7.dp, Color(0xFF4B535E).copy(alpha=.48f)), shadowElevation=2.dp) {
                Row(Modifier.height(53.dp).padding(horizontal=14.dp),
                    verticalAlignment=Alignment.CenterVertically, horizontalArrangement=Arrangement.spacedBy(11.dp)) {
                    Icon(Icons.Rounded.Search, null, tint=Muted, modifier=Modifier.size(21.dp))
                    androidx.compose.foundation.text.BasicTextField(
                        value=searchQuery, onValueChange={searchQuery=it}, modifier=Modifier.weight(1f),
                        singleLine=true, textStyle=androidx.compose.ui.text.TextStyle(color=Silver,fontSize=15.sp,fontFamily=FontFamily.SansSerif),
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
                        var menu by remember(app.stableKey) { mutableStateOf(false) }
                        val itemInteraction = remember(app.stableKey) { MutableInteractionSource() }
                        Column(Modifier.fillMaxWidth().heightIn(min=80.dp)
                            .combinedClickable(interactionSource=itemInteraction, indication=null,
                                onClick={app.builtIn?.let(onOpen) ?: app.moduleId?.let(onOpenModule)},
                                onLongClick={menu=true}).padding(vertical=2.dp),
                            horizontalAlignment=Alignment.CenterHorizontally,verticalArrangement=Arrangement.spacedBy(4.dp)) {
                            Box {
                                AppOrb(app,56.dp,itemInteraction)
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
private fun AppOrb(app: LuoLauncherItem, size: androidx.compose.ui.unit.Dp, interaction: MutableInteractionSource) {
    val pressed by interaction.collectIsPressedAsState()
    val scale by animateFloatAsState(if(pressed) .955f else 1f, spring(dampingRatio=.48f,stiffness=520f),label="orb-press")
    var tiltX by remember(app.stableKey) { mutableFloatStateOf(0f) }
    var tiltY by remember(app.stableKey) { mutableFloatStateOf(0f) }
    val rotateX by animateFloatAsState(tiltX, spring(dampingRatio=.55f,stiffness=380f), label="orb-tilt-x")
    val rotateY by animateFloatAsState(tiltY, spring(dampingRatio=.55f,stiffness=380f), label="orb-tilt-y")
    Box(Modifier.size(size).graphicsLayer {
        scaleX=scale; scaleY=scale; rotationX=rotateX; rotationY=rotateY; cameraDistance=12f*density
    }.pointerInput(app.stableKey) {
        detectDragGestures(onDragEnd={tiltX=0f;tiltY=0f},onDragCancel={tiltX=0f;tiltY=0f}) { change, drag ->
            change.consume()
            tiltY=(tiltY+drag.x*.18f).coerceIn(-4.5f,4.5f)
            tiltX=(tiltX-drag.y*.18f).coerceIn(-4.5f,4.5f)
        }
    }, contentAlignment=Alignment.Center) {
        Box(Modifier.fillMaxSize().shadow(11.dp,CircleShape,ambientColor=Color.Black,spotColor=Color.Black)
            .clip(CircleShape).background(Brush.verticalGradient(listOf(SilverHighlight,SilverEdge,Color(0xFF303640),Color(0xFF15191F))))) {
            Box(Modifier.fillMaxSize().padding(1.4.dp).clip(CircleShape)
                .background(Brush.verticalGradient(listOf(Color(0xFF747C86),OrbGraphite,Color(0xFF414750),Color(0xFF242930))))) {
                Box(Modifier.fillMaxSize().padding(1.dp).clip(CircleShape)
                    .background(Brush.linearGradient(listOf(Color(0xFF68707A),OrbGraphite,Color(0xFF383E47))))) {
                    Box(Modifier.fillMaxWidth().fillMaxHeight(.36f).align(Alignment.TopCenter)
                        .background(Brush.verticalGradient(listOf(Color.White.copy(alpha=.16f),Color.Transparent))))
                    if(app.moduleIconFile?.exists()==true) AsyncImage(model=app.moduleIconFile,contentDescription=app.title,
                        contentScale=ContentScale.Fit,modifier=Modifier.align(Alignment.Center).size(size*.48f))
                    else {
                        Icon(app.icon,app.title,tint=Color(0xFF252A31),
                            modifier=Modifier.align(Alignment.Center).offset(x=.7.dp,y=1.4.dp).size(size*.40f))
                        Icon(app.icon,app.title,tint=Color(0xFFE5E9EE),
                            modifier=Modifier.align(Alignment.Center).offset(x=(-.3).dp,y=(-.5).dp).size(size*.40f))
                    }
                }
            }
        }
        Box(Modifier.fillMaxSize().padding(2.dp).clip(CircleShape)
            .background(Brush.verticalGradient(listOf(Color.White.copy(alpha=.10f),Color.Transparent,Color.Black.copy(alpha=.13f)))))
    }
}
