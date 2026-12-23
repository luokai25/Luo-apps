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
    Scanner("Luo Word", Icons.Rounded.Description)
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
    val phase by motion.animateFloat(0f, 1f, infiniteRepeatable(tween(10500)), label = "storm")
    Canvas(modifier) {
        drawRect(Brush.verticalGradient(listOf(UpperInk, Ink, Color(0xFF030407))))
        val w = size.width
        val h = size.height
        repeat(6) { index ->
            val left = index % 2 == 0
            val sign = if (left) 1f else -1f
            val edge = if (left) -w * .025f else w * 1.025f
            val drift = (phase + index * .173f) % 1f
            val y = h * (.025f + index * .158f)
            val reach = w * (.19f + .085f * kotlin.math.abs(kotlin.math.sin((drift + index) * 3.14f)))
            val bolt = Path().apply {
                moveTo(edge, y)
                lineTo(edge + sign * reach * .22f, y + h * .035f)
                lineTo(edge + sign * reach * .13f, y + h * .078f)
                lineTo(edge + sign * reach * .48f, y + h * .115f)
                lineTo(edge + sign * reach * .36f, y + h * .158f)
                lineTo(edge + sign * reach * .78f, y + h * .205f)
                lineTo(edge + sign * reach * .63f, y + h * .252f)
                lineTo(edge + sign * reach, y + h * .30f)
            }
            val charge = .20f + .18f * (0.5f + 0.5f * kotlin.math.sin((phase * 6.283f) + index))
            drawPath(bolt, Color(0xFFFF7900).copy(alpha = charge * .62f), style = Stroke(width = 25.dp.toPx()))
            drawPath(bolt, Color(0xFFFF9E19).copy(alpha = charge * .94f), style = Stroke(width = 9.dp.toPx()))
            drawPath(bolt, Color(0xFFFFC247).copy(alpha = charge), style = Stroke(width = 4.dp.toPx()))
            drawPath(bolt, Color(0xFFFFE9B5).copy(alpha = (.58f + charge * .8f).coerceAtMost(1f)), style = Stroke(width = 1.35.dp.toPx()))
            repeat(4) { branchIndex ->
                val branchY = y + h * (.055f + branchIndex * .061f)
                val startX = edge + sign * reach * (.12f + branchIndex * .17f)
                val branchReach = w * (.065f + .035f * ((branchIndex + index) % 3))
                val branch = Path().apply {
                    moveTo(startX, branchY)
                    lineTo(startX + sign * branchReach * .48f, branchY + h * .018f)
                    lineTo(startX + sign * branchReach * .31f, branchY + h * .052f)
                    lineTo(startX + sign * branchReach, branchY + h * .084f)
                }
                drawPath(branch, Color(0xFFFF7900).copy(alpha = charge * .46f), style = Stroke(width = 9.dp.toPx()))
                drawPath(branch, Color(0xFFFFB52E).copy(alpha = charge * .96f), style = Stroke(width = 3.dp.toPx()))
                drawPath(branch, Color(0xFFFFE6B0).copy(alpha = charge * .88f), style = Stroke(width = .85.dp.toPx()))
            }
            val flashX = edge + sign * reach * (.55f + drift * .25f)
            val flashY = y + h * (.13f + drift * .12f)
            drawCircle(Color(0xFFFFD98A).copy(alpha = charge), radius = 3.2.dp.toPx(), center = Offset(flashX, flashY))
            drawCircle(Color(0xFFFF9E19).copy(alpha = charge * .35f), radius = 13.dp.toPx(), center = Offset(flashX, flashY))
        }
        drawRect(Brush.horizontalGradient(listOf(Color.Black.copy(alpha = .18f), Color.Transparent, Color.Black.copy(alpha = .18f))))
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
                    Canvas(Modifier.size(width = 44.dp, height = 42.dp)) {
                        val cx = size.width * .5f
                        val cy = size.height * .5f
                        val unit = size.minDimension / 100f
                        drawCircle(Color(0xFF9CA5B0), radius = 43f * unit,
                            center = Offset(cx, cy), style = Stroke(width = 5f * unit))
                        drawCircle(Color(0xFF303741), radius = 38f * unit,
                            center = Offset(cx, cy), style = Stroke(width = 1.2f * unit))
                        val l = Path().apply {
                            moveTo(cx - 25f*unit, cy - 29f*unit)
                            lineTo(cx - 15f*unit, cy - 29f*unit)
                            lineTo(cx - 15f*unit, cy + 18f*unit)
                            lineTo(cx + 8f*unit, cy + 18f*unit)
                            lineTo(cx + 15f*unit, cy + 27f*unit)
                            lineTo(cx - 25f*unit, cy + 27f*unit)
                            close()
                        }
                        drawPath(l, Brush.linearGradient(listOf(SilverHighlight, Silver, SilverEdge),
                            start = Offset(cx - 24f*unit, cy - 28f*unit), end = Offset(cx + 12f*unit, cy + 28f*unit)))
                        val u = Path().apply {
                            moveTo(cx - 5f*unit, cy - 20f*unit)
                            lineTo(cx - 5f*unit, cy + 8f*unit)
                            quadraticTo(cx - 5f*unit, cy + 25f*unit, cx + 13f*unit, cy + 25f*unit)
                            quadraticTo(cx + 29f*unit, cy + 25f*unit, cx + 29f*unit, cy + 8f*unit)
                            lineTo(cx + 29f*unit, cy - 20f*unit)
                        }
                        drawPath(u, Color(0xFFB8C0CA), style = Stroke(width = 7f*unit))
                        drawCircle(Color(0xFFE0E5EB), radius = 13f*unit, center = Offset(cx + 13f*unit, cy - 8f*unit),
                            style = Stroke(width = 7f*unit))
                    }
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
            .clip(CircleShape).background(Brush.verticalGradient(listOf(Color(0xFFAEB4BD),SilverEdge,Color(0xFF303640),Color(0xFF090B0F))))) {
            Box(Modifier.fillMaxSize().padding(1.4.dp).clip(CircleShape)
                .background(Brush.verticalGradient(listOf(Color(0xFF343B45),Color(0xFF10141A),Color(0xFF07090D),Color(0xFF030406))))) {
                Box(Modifier.fillMaxSize().padding(1.dp).clip(CircleShape)
                    .background(Brush.linearGradient(listOf(Color(0xFF171D25),Color(0xFF090C11),Color(0xFF030406))))) {
                    Box(Modifier.fillMaxWidth().fillMaxHeight(.36f).align(Alignment.TopCenter)
                        .background(Brush.verticalGradient(listOf(Color.White.copy(alpha=.075f),Color.Transparent))))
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
