package com.luo.apps

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.compose.animation.core.animateFloat
import androidx.activity.compose.setContent
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

class LuoAiActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            MaterialTheme(colorScheme = darkColorScheme(background = Color(0xFF090B10), surface = Color(0xFF171B22), primary = Color(0xFFE9EDF4))) {
                LuoAiScreen(onBack = { finish() }, onOpen = { target ->
                    val activity = when (target) { "Files" -> FilesActivity::class.java; "Notes" -> NotesActivity::class.java; "Planner" -> PlannerActivity::class.java; else -> SettingsActivity::class.java }
                    startActivity(Intent(this, activity))
                })
            }
        }
    }
}

@Composable
private fun LuoAiScreen(onBack: () -> Unit, onOpen: (String) -> Unit) {
    var prompt by remember { mutableStateOf("") }
    var answer by remember { mutableStateOf("I'm Luo. I can help you find the right tool, organize a task, or guide you through your apps — privately, on this device.") }
    val quick = listOf("Find a file" to Icons.Rounded.FolderOpen, "Plan my day" to Icons.Rounded.CalendarMonth, "Create a note" to Icons.Rounded.StickyNote2, "Device settings" to Icons.Rounded.Tune)
    Box(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(Color(0xFF263244), Color(0xFF090B10), Color(0xFF08090C))))) {
        Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().padding(horizontal = 20.dp)) {
            Row(Modifier.fillMaxWidth().padding(top = 12.dp, bottom = 30.dp), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onBack) { Icon(Icons.Rounded.ArrowBack, "Back", tint = Color(0xFFE9EDF4)) }
                Column(Modifier.weight(1f).padding(start = 8.dp)) {
                    Text("LUO AI", color = Color(0xFFE9EDF4), fontSize = 13.sp, fontWeight = FontWeight.Bold, letterSpacing = 2.sp)
                    Text("Your on-device smart companion", color = Color(0xFFA3ADBA), fontSize = 11.sp)
                }
                LuoAiAvatar(Modifier.size(46.dp))
            }
            LuoAiAvatar(Modifier.align(Alignment.CenterHorizontally).size(116.dp))
            Text("How can I help?", color = Color(0xFFE9EDF4), fontSize = 27.sp, fontWeight = FontWeight.Light, modifier = Modifier.padding(top = 20.dp))
            Text("No cloud AI or LLM. Luo uses fast local rules and app integrations.", color = Color(0xFFA3ADBA), fontSize = 12.sp, modifier = Modifier.padding(top = 6.dp, bottom = 18.dp))
            quick.forEach { (label, icon) ->
                Surface(Modifier.fillMaxWidth().padding(bottom = 9.dp).clickable {
                    when (label) {
                        "Find a file" -> { answer = "I'll take you to Luo Files, where you can search and browse your device."; onOpen("Files") }
                        "Plan my day" -> { answer = "Let's organize your tasks and dates in Luo Planner."; onOpen("Planner") }
                        "Create a note" -> { answer = "Luo Notes is ready for your ideas."; onOpen("Notes") }
                        else -> { answer = "Open Luo Settings to manage permissions, updates, and app protection."; onOpen("Settings") }
                    }
                }, shape = RoundedCornerShape(16.dp), color = Color(0x99171B22), border = BorderStroke(1.dp, Color(0x20FFFFFF))) {
                    Row(Modifier.padding(15.dp), verticalAlignment = Alignment.CenterVertically) {
                        Icon(icon, null, tint = Color(0xFFD5DFEA))
                        Text(label, color = Color(0xFFE9EDF4), modifier = Modifier.weight(1f).padding(start = 12.dp), fontSize = 13.sp)
                        Icon(Icons.Rounded.ChevronRight, null, tint = Color(0xFFA3ADBA))
                    }
                }
            }
            Spacer(Modifier.weight(1f))
            Surface(Modifier.fillMaxWidth(), shape = RoundedCornerShape(20.dp), color = Color(0xAA171B22), border = BorderStroke(1.dp, Color(0x33FFFFFF))) {
                Column(Modifier.padding(14.dp)) {
                    Text(answer, color = Color(0xFFD8E0EA), fontSize = 12.sp, lineHeight = 19.sp)
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 12.dp)) {
                        OutlinedTextField(prompt, { prompt = it }, modifier = Modifier.weight(1f), placeholder = { Text("Ask Luo…") }, singleLine = true, shape = RoundedCornerShape(14.dp))
                        IconButton(onClick = {
                            answer = localLuoResponse(prompt)
                            prompt = ""
                        }, enabled = prompt.isNotBlank()) { Icon(Icons.Rounded.Send, "Send", tint = Color(0xFFE9EDF4)) }
                    }
                }
            }
            Text("Luo AI is an early smart assistant. It doesn't generate open-ended answers or run actions without your tap.", color = Color(0xFF7F8998), fontSize = 9.sp, modifier = Modifier.padding(vertical = 10.dp))
        }
    }
}

@Composable
fun LuoAiAvatar(modifier: Modifier = Modifier) {
    val motion = androidx.compose.animation.core.rememberInfiniteTransition(label = "luoAiMotion")
    val eyePulse by motion.animateFloat(initialValue = 1f, targetValue = 0.68f, animationSpec = androidx.compose.animation.core.infiniteRepeatable(animation = androidx.compose.animation.core.tween(2200), repeatMode = androidx.compose.animation.core.RepeatMode.Reverse), label = "eyePulse")
    androidx.compose.foundation.Canvas(modifier) {
        val w = size.width; val h = size.height
        drawCircle(Color(0xFF1B2430), radius = w * .48f)
        drawCircle(Color(0xFF687B91), radius = w * .48f, style = androidx.compose.ui.graphics.drawscope.Stroke(width = w * .018f))
        val stroke = w * .075f
        drawLine(Color(0xFFE9EDF4), androidx.compose.ui.geometry.Offset(w*.27f,h*.18f), androidx.compose.ui.geometry.Offset(w*.27f,h*.78f), stroke, cap = androidx.compose.ui.graphics.StrokeCap.Round)
        drawLine(Color(0xFFE9EDF4), androidx.compose.ui.geometry.Offset(w*.27f,h*.78f), androidx.compose.ui.geometry.Offset(w*.78f,h*.78f), stroke, cap = androidx.compose.ui.graphics.StrokeCap.Round)
        drawCircle(Color(0xFFE9EDF4), radius = w*.12f * eyePulse, center = androidx.compose.ui.geometry.Offset(w*.64f,h*.30f))
        drawCircle(Color(0xFF1B2430), radius = w*.065f * eyePulse, center = androidx.compose.ui.geometry.Offset(w*.64f,h*.30f))
        val mouth = androidx.compose.ui.graphics.Path().apply {
            moveTo(w*.43f,h*.49f); lineTo(w*.43f,h*.57f)
            quadraticTo(w*.55f,h*.72f,w*.68f,h*.57f); lineTo(w*.68f,h*.49f)
        }
        drawPath(mouth, Color(0xFFE9EDF4), style = androidx.compose.ui.graphics.drawscope.Stroke(width = stroke*.55f, cap = androidx.compose.ui.graphics.StrokeCap.Round))
    }
}

private fun localLuoResponse(input: String): String {
    val q = input.trim().lowercase()
    return when {
        q.isBlank() -> "Tell me what you want to do and I'll point you to the right Luo tool."
        listOf("file", "download", "pdf", "document").any { it in q } -> "Luo Files can browse your phone, preview supported documents, and organize files. Open Files to get started."
        listOf("task", "plan", "calendar", "remind", "schedule").any { it in q } -> "Use Luo Planner to manage tasks and dates together. Add a task and choose its due date."
        listOf("note", "write", "idea").any { it in q } -> "Luo Notes is the best place to capture that. You can create and organize notes there."
        listOf("setting", "permission", "update", "protect", "fingerprint").any { it in q } -> "Luo Settings is where you'll manage permissions, updates, and app protection."
        listOf("record", "voice", "audio").any { it in q } -> "Luo Recorder captures voice notes and saves them in Music / Luo Recorder."
        listOf("wifi", "internet", "network", "battery", "memory", "ram").any { it in q } -> "Luo Network shows your connection, live traffic counters, battery, memory, and Android thermal status."
        else -> "I can help you navigate Luo Apps and explain its built-in tools. I don't use a language model, so my suggestions are based on local rules."
    }
}
