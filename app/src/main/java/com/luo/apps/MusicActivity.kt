package com.luo.apps

import android.media.MediaPlayer
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay

private val MusicBg = Color(0xFF090B10)
private val MusicSilver = Color(0xFFE9EDF4)
private val MusicMuted = Color(0xFFA3ADBA)

class MusicActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            MaterialTheme(colorScheme = darkColorScheme(background = MusicBg, surface = Color(0xFF171B22), primary = MusicSilver)) {
                LuoMusicScreen(onClose = { finish() })
            }
        }
    }
}

@Composable
private fun LuoMusicScreen(onClose: () -> Unit) {
    val context = androidx.compose.ui.platform.LocalContext.current
    var track by remember { mutableStateOf<Uri?>(null) }
    var player by remember { mutableStateOf<MediaPlayer?>(null) }
    var playing by remember { mutableStateOf(false) }
    var prepared by remember { mutableStateOf(false) }
    var duration by remember { mutableIntStateOf(0) }
    var position by remember { mutableIntStateOf(0) }
    var error by remember { mutableStateOf<String?>(null) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            runCatching { context.contentResolver.takePersistableUriPermission(uri, android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION) }
            player?.release()
            player = null
            track = uri
            playing = false
            prepared = false
            position = 0
            duration = 0
            error = null
            runCatching {
                val next = MediaPlayer()
                player = next
                next.setDataSource(context, uri)
                next.setOnPreparedListener {
                    prepared = true
                    duration = it.duration.coerceAtLeast(0)
                    it.start()
                    playing = true
                }
                next.setOnCompletionListener {
                    playing = false
                    position = duration
                }
                next.setOnErrorListener { _, _, _ ->
                    error = "This audio file could not be played."
                    playing = false
                    true
                }
                next.prepareAsync()
            }.onFailure { error = it.localizedMessage ?: "Unable to open this track." }
        }
    }

    DisposableEffect(Unit) {
        onDispose { player?.release(); player = null }
    }
    LaunchedEffect(playing, prepared) {
        while (playing && prepared) {
            player?.let { position = runCatching { it.currentPosition }.getOrDefault(position) }
            delay(250)
        }
    }

    val trackName = track?.lastPathSegment?.substringAfterLast('/')?.substringAfterLast(':') ?: "Nothing playing"
    Box(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(Color(0xFF252D3A), MusicBg, Color(0xFF08090C))))) {
        Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().padding(horizontal = 24.dp)) {
            Row(Modifier.fillMaxWidth().padding(top = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                MusicIcon(Icons.Rounded.ArrowBack, "Back", onClose)
                Spacer(Modifier.weight(1f))
                Text("LUO MUSIC", color = MusicSilver, fontSize = 12.sp, letterSpacing = 3.sp)
                Spacer(Modifier.weight(1f))
                MusicIcon(Icons.Rounded.MoreHoriz, "More") {}
            }
            Spacer(Modifier.height(28.dp))
            Text("YOUR SOUNDSPACE", color = MusicMuted, fontSize = 10.sp, letterSpacing = 2.5.sp)
            Text("Listen beyond.", color = MusicSilver, fontSize = 30.sp, modifier = Modifier.padding(top = 6.dp))
            Spacer(Modifier.weight(1f))
            Box(Modifier.fillMaxWidth().aspectRatio(1f).clip(RoundedCornerShape(34.dp))
                .background(Brush.linearGradient(listOf(Color(0xFF687B91), Color(0xFF252F40), Color(0xFF121720))))
                .border(1.dp, Color(0x55FFFFFF), RoundedCornerShape(34.dp)), contentAlignment = Alignment.Center) {
                Box(Modifier.fillMaxSize().padding(28.dp).clip(CircleShape).background(Brush.radialGradient(listOf(Color(0x667D91A8), Color(0x11101720), Color.Transparent))))
                Icon(Icons.Rounded.GraphicEq, null, tint = MusicSilver, modifier = Modifier.size(104.dp))
            }
            Spacer(Modifier.height(28.dp))
            Text(trackName, color = MusicSilver, fontSize = 20.sp, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth())
            Text(if (prepared) "LOCAL AUDIO" else if (track != null) "LOADING TRACK…" else "YOUR PERSONAL MUSIC LIBRARY", color = MusicMuted, fontSize = 10.sp, letterSpacing = 2.sp, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth().padding(top = 6.dp))
            Slider(
                value = if (duration > 0) position.coerceIn(0, duration).toFloat() else 0f,
                onValueChange = { position = it.toInt() },
                onValueChangeFinished = { if (prepared) player?.seekTo(position) },
                valueRange = 0f..duration.coerceAtLeast(1).toFloat(),
                enabled = prepared
            )
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text(timeLabel(position), color = MusicMuted, fontSize = 10.sp)
                Text(timeLabel(duration), color = MusicMuted, fontSize = 10.sp)
            }
            Row(Modifier.fillMaxWidth().padding(vertical = 22.dp), horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
                MusicIcon(Icons.Rounded.Replay10, "Back ten seconds") { if (prepared) player?.seekTo((position - 10000).coerceAtLeast(0)) }
                Spacer(Modifier.width(24.dp))
                Surface(Modifier.size(76.dp).clickable(enabled = prepared) {
                    val p = player ?: return@clickable
                    if (p.isPlaying) { p.pause(); playing = false } else { p.start(); playing = true }
                }, shape = CircleShape, color = MusicSilver) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(if (playing) Icons.Rounded.Pause else Icons.Rounded.PlayArrow, null, tint = MusicBg, modifier = Modifier.size(38.dp))
                    }
                }
                Spacer(Modifier.width(24.dp))
                MusicIcon(Icons.Rounded.Forward10, "Forward ten seconds") { if (prepared) player?.seekTo((position + 10000).coerceAtMost(duration)) }
            }
            Button(onClick = { picker.launch(arrayOf("audio/*")) }, modifier = Modifier.fillMaxWidth().height(54.dp), shape = RoundedCornerShape(18.dp),
                colors = ButtonDefaults.buttonColors(containerColor = Color(0x22FFFFFF), contentColor = MusicSilver)) {
                Icon(Icons.Rounded.LibraryMusic, null)
                Spacer(Modifier.width(10.dp))
                Text(if (track == null) "Choose music from device" else "Choose another track")
            }
            if (error != null) Text(error!!, color = Color(0xFFFFB4AB), fontSize = 12.sp, modifier = Modifier.padding(top = 10.dp))
            Spacer(Modifier.height(24.dp))
        }
    }
}

private fun timeLabel(milliseconds: Int): String {
    val seconds = (milliseconds / 1000).coerceAtLeast(0)
    return "%d:%02d".format(seconds / 60, seconds % 60)
}

@Composable
private fun MusicIcon(icon: androidx.compose.ui.graphics.vector.ImageVector, description: String, onClick: () -> Unit) {
    Surface(Modifier.size(42.dp).clickable(onClick = onClick), shape = CircleShape, color = Color(0x22FFFFFF),
        border = androidx.compose.foundation.BorderStroke(1.dp, Color(0x44FFFFFF))) {
        Box(contentAlignment = Alignment.Center) { Icon(icon, description, tint = MusicSilver, modifier = Modifier.size(20.dp)) }
    }
}
