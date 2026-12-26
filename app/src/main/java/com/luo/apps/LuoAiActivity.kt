package com.luo.apps

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.animation.core.*
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.withContext

class LuoAiActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            MaterialTheme(colorScheme = darkColorScheme(background = LuoPalette.background, surface = LuoPalette.surface, primary = LuoPalette.silverHighlight, onBackground = LuoPalette.text, onSurface = LuoPalette.text)) {
                LuoAiScreen(onBack = { finish() }, onOpen = { target ->
                    val activity = when (target) {
                        "Gallery" -> GalleryActivity::class.java
                        "Camera" -> CameraActivity::class.java
                        "Music" -> MusicActivity::class.java
                        "Files" -> FilesActivity::class.java
                        "Scanner" -> LuoScannerActivity::class.java
                        "Recorder" -> RecorderActivity::class.java
                        "Planner" -> PlannerActivity::class.java
                        "Network" -> NetworkActivity::class.java
                        "Notes" -> NotesActivity::class.java
                        "Vault" -> VaultActivity::class.java
                        "Browser" -> BrowserActivity::class.java
                        "Mail" -> MailActivity::class.java
                        "Paint" -> LuoPaintStudioActivity::class.java
                        else -> SettingsActivity::class.java
                    }
                    val requiresVaultLock = target == "Vault" && AppLockPrefs.hasPin(this)
                    if (target != "Settings" && (AppLockPrefs.isEnabled(this) || requiresVaultLock)) {
                        startActivity(Intent(this, AppLockActivity::class.java).putExtra(AppLockActivity.EXTRA_TARGET, activity.simpleName))
                    } else {
                        startActivity(Intent(this, activity))
                    }
                })
            }
        }
    }
}


@Composable
fun LuoAiAvatar(modifier: Modifier = Modifier) {
    val motion = rememberInfiniteTransition(label = "luoEye")
    val eyeScale by motion.animateFloat(
        initialValue = 1f, targetValue = 0.82f,
        animationSpec = infiniteRepeatable(tween(1800, easing = FastOutSlowInEasing), RepeatMode.Reverse),
        label = "eyeScale"
    )
    androidx.compose.foundation.Canvas(modifier) {
        val w = size.width
        val h = size.height
        val white = LuoThemeColor(Color(0xFFF4F8FF))
        val stroke = w * 0.075f
        // The L is Luo's body and silhouette.
        drawLine(white, androidx.compose.ui.geometry.Offset(w * .27f, h * .17f), androidx.compose.ui.geometry.Offset(w * .27f, h * .79f), stroke, cap = androidx.compose.ui.graphics.StrokeCap.Round)
        drawLine(white, androidx.compose.ui.geometry.Offset(w * .27f, h * .79f), androidx.compose.ui.geometry.Offset(w * .78f, h * .79f), stroke, cap = androidx.compose.ui.graphics.StrokeCap.Round)
        // The smaller U sits on the lower stroke as a friendly mouth.
        drawArc(white, 0f, 180f, false,
            topLeft = androidx.compose.ui.geometry.Offset(w * .40f, h * .43f),
            size = androidx.compose.ui.geometry.Size(w * .39f, h * .34f),
            style = androidx.compose.ui.graphics.drawscope.Stroke(width = stroke * .72f, cap = androidx.compose.ui.graphics.StrokeCap.Round))
        // O is the eye, with a soft breathing pupil.
        val center = androidx.compose.ui.geometry.Offset(w * .65f, h * .29f)
        drawCircle(white, radius = w * .115f, center = center, style = androidx.compose.ui.graphics.drawscope.Stroke(width = stroke * .72f))
        drawCircle(LuoThemeColor(Color(0xFFE2E4E8)), radius = w * .045f * eyeScale, center = center)
    }
}

private data class LuoAiAction(val title: String, val subtitle: String, val icon: androidx.compose.ui.graphics.vector.ImageVector, val target: String)

@Composable
private fun LuoAiScreen(onBack: () -> Unit, onOpen: (String) -> Unit) {
    val actions = listOf(
        LuoAiAction("Open Gallery", "Photos, videos and albums", Icons.Rounded.PhotoLibrary, "Gallery"),
        LuoAiAction("Open Camera", "Capture a photo or video", Icons.Rounded.CameraAlt, "Camera"),
        LuoAiAction("Browse files", "Find, preview and organize", Icons.Rounded.FolderOpen, "Files"),
        LuoAiAction("Search documents", "Ask questions about scanned pages", Icons.Rounded.DocumentScanner, "Scanner"),
        LuoAiAction("Play music", "Your local audio library", Icons.Rounded.GraphicEq, "Music"),
        LuoAiAction("Record audio", "Capture a voice note", Icons.Rounded.Mic, "Recorder"),
        LuoAiAction("Plan your day", "Tasks and calendar", Icons.Rounded.CalendarMonth, "Planner"),
        LuoAiAction("Check your network", "Connection and device health", Icons.Rounded.Wifi, "Network"),
        LuoAiAction("Write a note", "Save an idea quickly", Icons.Rounded.StickyNote2, "Notes"),
        LuoAiAction("App protection", "Password and fingerprint", Icons.Rounded.Security, "Settings"),
        LuoAiAction("Open private Vault", "Encrypted files, passwords and recovery", Icons.Rounded.Lock, "Vault"),
        LuoAiAction("Browse the web", "Private tabs and downloads", Icons.Rounded.Language, "Browser"),
        LuoAiAction("Open Luo Mail", "Drafts and attachments", Icons.Rounded.Email, "Mail"),
        LuoAiAction("Create artwork", "Digital drawing and painting", Icons.Rounded.Brush, "Paint")
    )
    val context = androidx.compose.ui.platform.LocalContext.current
    val linkedDocumentId = remember(context) { (context as? android.app.Activity)?.intent?.getStringExtra(LuoDocumentWorkspace.EXTRA_DOCUMENT_ID) }
    var linkedDocument by remember { mutableStateOf<LuoScannerDocument?>(null) }
    var documentQuestion by remember { mutableStateOf("") }
    var documentEvidence by remember { mutableStateOf<List<LuoDocumentWorkspace.Evidence>>(emptyList()) }
    var documentAnswer by remember { mutableStateOf<LuoDocumentWorkspace.Answer?>(null) }
    var commandText by remember { mutableStateOf("") }
    LaunchedEffect(linkedDocumentId) {
        linkedDocument = linkedDocumentId?.let { id -> withContext(kotlinx.coroutines.Dispatchers.IO) { LuoScannerLibrary.load(context).firstOrNull { it.id == id } } }
    }
    val commandMatches = remember(commandText) { LuoAiCommandRouter.matchingRoutes(commandText) }
    val directRoute = remember(commandText) { LuoAiCommandRouter.route(commandText) }
    val pulse = rememberInfiniteTransition(label = "luoAssistant")
    val breathing by pulse.animateFloat(0.96f, 1.04f, infiniteRepeatable(tween(1900, easing = FastOutSlowInEasing), RepeatMode.Reverse), label = "breathing")
    LuoGlassBackdrop {
        Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp)) {
            Row(Modifier.fillMaxWidth().padding(top = 10.dp, bottom = 18.dp), verticalAlignment = Alignment.CenterVertically) {
                LuoGlassIconButton(onClick = onBack) { Icon(Icons.Rounded.ArrowBack, "Back", tint = LuoThemeColor(Color(0xFFF2F6FC))) }
                Column(Modifier.weight(1f).padding(start = 12.dp)) {
                    Text("LUO AI", color = LuoThemeColor(Color(0xFFF2F6FC)), fontSize = 13.sp, fontWeight = FontWeight.Bold, letterSpacing = 2.sp)
                    Text("Your little on-device helper", color = LuoThemeColor(Color(0xFFA8B6C8)), fontSize = 11.sp)
                }
                Text("LOCAL", color = LuoThemeColor(Color(0xFF9FE5C1)), fontSize = 9.sp, fontWeight = FontWeight.Bold)
            }
            Spacer(Modifier.height(8.dp))
            LuoGlassPanel(Modifier.fillMaxWidth(), radius = 30.dp) {
                Column(Modifier.fillMaxWidth().padding(vertical = 25.dp, horizontal = 20.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    LuoAiAvatar(Modifier.size(118.dp).scale(breathing))
                    Text("Hey, I'm Luo.", color = LuoThemeColor(Color(0xFFF2F6FC)), fontSize = 26.sp, fontWeight = FontWeight.Light, modifier = Modifier.padding(top = 18.dp))
                    Text("Tap what you want to do. I'll take you there.", color = LuoThemeColor(Color(0xFFB8C5D5)), fontSize = 12.sp, modifier = Modifier.padding(top = 6.dp))
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 15.dp)) {
                        Box(Modifier.size(6.dp).background(LuoThemeColor(Color(0xFF91E5B8)), CircleShape))
                        Text("Works on this device · No LLM · No cloud chat", color = LuoThemeColor(Color(0xFFA8B6C8)), fontSize = 9.sp, modifier = Modifier.padding(start = 7.dp))
                    }
                }
            }
            if (linkedDocument != null) {
                val document = linkedDocument!!
                LuoGlassPanel(Modifier.fillMaxWidth().padding(top = 17.dp), radius = 21.dp, subtle = true) {
                    Column(Modifier.padding(15.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Rounded.Description, null, tint = LuoThemeColor(Color(0xFF9FCBFF)), modifier = Modifier.size(20.dp))
                            Column(Modifier.weight(1f).padding(start = 9.dp)) {
                                Text("ASK YOUR DOCUMENT", color = LuoThemeColor(Color(0xFF9FCBFF)), fontSize = 10.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.2.sp)
                                Text(document.title, color = LuoThemeColor(Color(0xFFF2F6FC)), fontSize = 15.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
                            }
                            Text(document.pages.size.toString() + " pages", color = LuoThemeColor(Color(0xFFA8B6C8)), fontSize = 10.sp)
                        }
                        Text("Answers are extracted only from this document. Every result points to a page when the OCR text includes page headings.", color = LuoThemeColor(Color(0xFFA8B6C8)), fontSize = 10.sp, lineHeight = 15.sp, modifier = Modifier.padding(top = 8.dp))
                        OutlinedTextField(
                            value = documentQuestion,
                            onValueChange = { documentQuestion = it; documentEvidence = emptyList(); documentAnswer = null },
                            modifier = Modifier.fillMaxWidth().padding(top = 9.dp),
                            placeholder = { Text("e.g. What is the payment deadline?", fontSize = 11.sp) },
                            singleLine = true,
                            colors = OutlinedTextFieldDefaults.colors(focusedTextColor = LuoThemeColor(Color(0xFFF2F6FC)), unfocusedTextColor = LuoThemeColor(Color(0xFFF2F6FC)), focusedBorderColor = LuoThemeColor(Color(0xFF83B9F4)), unfocusedBorderColor = LuoThemeColor(Color(0x336D7179)))
                        )
                        Button(onClick = {
                            documentAnswer = LuoDocumentWorkspace.answerFromDocument(document.markdown, documentQuestion)
                            documentEvidence = documentAnswer?.sources.orEmpty()
                        }, enabled = documentQuestion.isNotBlank(), modifier = Modifier.fillMaxWidth().padding(top = 8.dp)) {
                            Icon(Icons.Rounded.Search, null)
                            Text("Answer from source pages")
                        }
                        documentAnswer?.let { answer ->
                            Surface(color = LuoThemeColor(Color(0x6630445D)), shape = RoundedCornerShape(12.dp), modifier = Modifier.fillMaxWidth().padding(top = 8.dp)) {
                                Column(Modifier.padding(11.dp)) {
                                    Text(if (answer.isSummary) "EXTRACTIVE SUMMARY" else "SOURCE-BASED ANSWER", color = LuoThemeColor(Color(0xFF9FCBFF)), fontSize = 9.sp, fontWeight = FontWeight.Bold)
                                    Text(answer.text, color = LuoThemeColor(Color(0xFFF2F6FC)), fontSize = 12.sp, lineHeight = 18.sp, modifier = Modifier.padding(top = 5.dp))
                                    Text("Heuristic match strength: ${answer.confidence}% · ${answer.sources.size} cited passage(s). This is not a calibrated probability.", color = LuoThemeColor(Color(0xFFA8B6C8)), fontSize = 9.sp, modifier = Modifier.padding(top = 6.dp))
                                }
                            }
                        }
                        if (documentQuestion.isNotBlank() && documentEvidence.isEmpty()) {
                            Text("No answer has been verified yet. Run a search to see matching source passages.", color = LuoThemeColor(Color(0xFFA8B6C8)), fontSize = 10.sp, modifier = Modifier.padding(top = 6.dp))
                        }
                        documentEvidence.forEach { evidence ->
                            Surface(
                                color = LuoThemeColor(Color(0x55232F40)),
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier.fillMaxWidth().padding(top = 7.dp)
                                    .clickable(enabled = evidence.page != null) {
                                        evidence.page?.let { pageNumber ->
                                            context.startActivity(LuoDocumentWorkspace.openInScanner(context, document.id, pageNumber))
                                        }
                                    }
                            ) {
                                Column(Modifier.padding(10.dp)) {
                                    Text(evidence.page?.let { "SOURCE · PAGE " + it } ?: "SOURCE · OCR LINE " + evidence.line, color = LuoThemeColor(Color(0xFF9FCBFF)), fontSize = 9.sp, fontWeight = FontWeight.Bold)
                                    Text(evidence.text, color = LuoThemeColor(Color(0xFFE6EDF7)), fontSize = 11.sp, lineHeight = 16.sp, modifier = Modifier.padding(top = 4.dp))
                                }
                            }
                        }
                        if (documentEvidence.isNotEmpty()) Text("These are source excerpts, not generated conclusions. Verify dates, totals and legal details against the scan.", color = LuoThemeColor(Color(0xFFFFD78A)), fontSize = 10.sp, modifier = Modifier.padding(top = 8.dp))
                    }
                }
            }
            LuoGlassPanel(Modifier.fillMaxWidth().padding(top = 17.dp), radius = 21.dp, subtle = true) {
                Column(Modifier.padding(13.dp)) {
                    Text("TELL LUO WHAT TO OPEN", color = LuoThemeColor(Color(0xFFCFD9E7)), fontSize = 9.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.3.sp)
                    OutlinedTextField(
                        value = commandText,
                        onValueChange = { commandText = it },
                        modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                        singleLine = true,
                        placeholder = { Text("e.g. open Gallery, check battery, افتح الملفات", color = LuoThemeColor(Color(0xFFA8B6C8)), fontSize = 11.sp) },
                        leadingIcon = { Icon(Icons.Rounded.Search, null, tint = LuoThemeColor(Color(0xFFA8B6C8))) },
                        trailingIcon = { if (commandText.isNotBlank()) IconButton(onClick = { commandText = "" }) { Icon(Icons.Rounded.Close, "Clear", tint = LuoThemeColor(Color(0xFFA8B6C8))) } },
                        colors = OutlinedTextFieldDefaults.colors(focusedTextColor = LuoThemeColor(Color(0xFFF2F6FC)), unfocusedTextColor = LuoThemeColor(Color(0xFFF2F6FC)), focusedBorderColor = LuoThemeColor(Color(0x88DDE8F5)), unfocusedBorderColor = LuoThemeColor(Color(0x336D7179)), cursorColor = LuoThemeColor(Color(0xFFF2F6FC)))
                    )
                    if (commandText.isNotBlank()) {
                        when {
                            directRoute != null -> Button(onClick = { onOpen(directRoute.target) }, modifier = Modifier.fillMaxWidth().padding(top = 8.dp)) { Text(directRoute.title) }
                            commandMatches.isNotEmpty() -> Text("I found more than one match. Choose one:", color = LuoThemeColor(Color(0xFFFFD78A)), fontSize = 10.sp, modifier = Modifier.padding(top = 8.dp))
                            else -> Text("I can open Luo apps and device tools. Try a different command.", color = LuoThemeColor(Color(0xFFA8B6C8)), fontSize = 10.sp, modifier = Modifier.padding(top = 8.dp))
                        }
                        if (directRoute == null) {
                            commandMatches.forEach { route ->
                                TextButton(onClick = { onOpen(route.target) }, modifier = Modifier.fillMaxWidth()) { Text(route.title, color = LuoThemeColor(Color(0xFFE5EFFB))) }
                            }
                        }
                    }
                }
            }
            Text("QUICK ACTIONS", color = LuoThemeColor(Color(0xFFCFD9E7)), fontSize = 10.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.6.sp, modifier = Modifier.padding(top = 25.dp, bottom = 11.dp))
            actions.chunked(2).forEach { pair ->
                Row(Modifier.fillMaxWidth().padding(bottom = 10.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    pair.forEach { action ->
                        LuoGlassPanel(Modifier.weight(1f).height(105.dp), radius = 19.dp, subtle = true) {
                            Column(Modifier.fillMaxSize().clickable { onOpen(action.target) }.padding(13.dp), verticalArrangement = Arrangement.Center) {
                                Icon(action.icon, null, tint = LuoThemeColor(Color(0xFFE5EFFB)), modifier = Modifier.size(21.dp))
                                Text(action.title, color = LuoThemeColor(Color(0xFFF2F6FC)), fontSize = 12.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(top = 8.dp))
                                Text(action.subtitle, color = LuoThemeColor(Color(0xFFA8B6C8)), fontSize = 9.sp, maxLines = 1)
                            }
                        }
                    }
                }
            }
            Spacer(Modifier.weight(1f))
            LuoGlassPanel(Modifier.fillMaxWidth(), radius = 17.dp, subtle = true) {
                Row(Modifier.padding(13.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Rounded.Lightbulb, null, tint = LuoThemeColor(Color(0xFFDCE9F8)), modifier = Modifier.size(18.dp))
                    Text("Luo helps you navigate and use your apps. It doesn't pretend to be a general-purpose AI chatbot.", color = LuoThemeColor(Color(0xFFB8C5D5)), fontSize = 10.sp, lineHeight = 15.sp, modifier = Modifier.padding(start = 9.dp))
                }
            }
            Spacer(Modifier.height(12.dp))
        }
    }
}
