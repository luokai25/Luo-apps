package com.luo.apps

import android.content.ContentValues
import android.media.MediaPlayer
import android.media.MediaRecorder
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.provider.MediaStore
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.runtime.getValue
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.result.contract.ActivityResultContracts
import kotlinx.coroutines.delay
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private val RecorderBg get() = LuoPalette.background
private val RecorderText get() = LuoPalette.text
private val RecorderMuted get() = LuoPalette.muted
private data class RecordingItem(val uri: android.net.Uri, val title: String, val date: Long, val duration: Long)

class RecorderActivity : ComponentActivity() {
    private var recorder: MediaRecorder? = null
    private var activeUri: android.net.Uri? = null
    private var activeDescriptor: android.os.ParcelFileDescriptor? = null
    private var startedAt = 0L
    private var player: MediaPlayer? = null
    private var recording by mutableStateOf(false)
    private var paused by mutableStateOf(false)
    private var pauseStartedAt = 0L
    private var pausedDurationMs = 0L
    private var elapsed by mutableLongStateOf(0L)
    private var waveform by mutableStateOf<List<Float>>(emptyList())
    private var recordings by mutableStateOf<List<RecordingItem>>(emptyList())
    private var playingUri by mutableStateOf<android.net.Uri?>(null)
    private var activePlayerUri by mutableStateOf<android.net.Uri?>(null)
    private var preparingUri by mutableStateOf<android.net.Uri?>(null)
    private val permission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) startRecording() else Toast.makeText(this, "Microphone permission is required to record.", Toast.LENGTH_LONG).show()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        loadRecordings()
        setContent {
            MaterialTheme(colorScheme = darkColorScheme(background = RecorderBg, surface = LuoPalette.surface, primary = RecorderText)) {
                LuoRecorderScreen(recording, paused, elapsed, waveform, recordings, playingUri, preparingUri,
                    onBack = { finish() },
                    onTick = {
                        elapsed = recorderElapsedMillis(startedAt, android.os.SystemClock.elapsedRealtime(), pausedDurationMs)
                        val amplitude = runCatching { recorder?.maxAmplitude ?: 0 }.getOrDefault(0)
                        waveform = (waveform + normalizeRecorderAmplitude(amplitude)).takeLast(64)
                    },
                    onPauseResume = ::togglePauseResume,
                    onRecord = {
                        if (recording) stopRecording()
                        else if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) startRecording()
                        else permission.launch(Manifest.permission.RECORD_AUDIO)
                    },
                    onPlay = ::playRecording,
                    onDelete = ::deleteRecording,
                    onRename = ::renameRecording,
                    onShare = { item ->
                        if (!LuoShare.shareUris(this, listOf(item.uri), "audio/mp4", "Share recording")) {
                            Toast.makeText(this, "Couldn't share this recording.", Toast.LENGTH_LONG).show()
                        }
                    }
                )
            }
        }
    }

    private fun startRecording() {
        if (recording) return
        var createdUri: android.net.Uri? = null
        var createdDescriptor: android.os.ParcelFileDescriptor? = null
        var createdRecorder: MediaRecorder? = null
        runCatching {
            val now = System.currentTimeMillis()
            val name = "Luo Recording " + SimpleDateFormat("yyyy-MM-dd HH-mm-ss", Locale.getDefault()).format(Date(now)) + ".m4a"
            val values = ContentValues().apply {
                put(MediaStore.Audio.Media.DISPLAY_NAME, name)
                put(MediaStore.Audio.Media.MIME_TYPE, "audio/mp4")
                if (Build.VERSION.SDK_INT >= 29) {
                    put(MediaStore.Audio.Media.RELATIVE_PATH, Environment.DIRECTORY_MUSIC + "/Luo Recorder")
                    put(MediaStore.Audio.Media.IS_PENDING, 1)
                }
            }
            val uri = contentResolver.insert(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, values)
                ?: error("Couldn't create recording file")
            createdUri = uri
            activeUri = uri
            val descriptor = contentResolver.openFileDescriptor(uri, "w")
                ?: error("Couldn't open recording file")
            createdDescriptor = descriptor
            activeDescriptor = descriptor
            val next = if (Build.VERSION.SDK_INT >= 31) MediaRecorder(this)
                else @Suppress("DEPRECATION") MediaRecorder()
            createdRecorder = next
            recorder = next
            next.setAudioSource(MediaRecorder.AudioSource.MIC)
            next.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
            next.setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
            next.setAudioEncodingBitRate(128000)
            next.setAudioSamplingRate(44100)
            next.setOutputFile(descriptor.fileDescriptor)
            next.prepare()
            next.start()
            startedAt = android.os.SystemClock.elapsedRealtime()
            pauseStartedAt = 0L
            pausedDurationMs = 0L
            elapsed = 0L
            waveform = emptyList()
            paused = false
            recording = true
        }.onFailure {
            runCatching { createdRecorder?.release() }
            runCatching { createdDescriptor?.close() }
            createdUri?.let { runCatching { contentResolver.delete(it, null, null) } }
            recorder = null
            activeUri = null
            activeDescriptor = null
            recording = false
            paused = false
            pauseStartedAt = 0L
            pausedDurationMs = 0L
            Toast.makeText(this, "Couldn't start recording: " + (it.localizedMessage ?: "unknown error"), Toast.LENGTH_LONG).show()
        }
    }

    private fun togglePauseResume() {
        if (!recording) return
        val active = recorder ?: return
        val now = android.os.SystemClock.elapsedRealtime()
        runCatching {
            if (paused) active.resume() else active.pause()
        }.onSuccess {
            if (paused) {
                pausedDurationMs += (now - pauseStartedAt).coerceAtLeast(0L)
                pauseStartedAt = 0L
                paused = false
            } else {
                pauseStartedAt = now
                paused = true
                elapsed = recorderElapsedMillis(startedAt, now, pausedDurationMs)
            }
        }.onFailure {
            Toast.makeText(this, if (paused) "Couldn't resume recording." else "Couldn't pause recording.", Toast.LENGTH_SHORT).show()
        }
    }

    private fun stopRecording() {
        val uri = activeUri
        val stopNow = android.os.SystemClock.elapsedRealtime()
        elapsed = recorderElapsedMillis(startedAt, stopNow, pausedDurationMs, pauseStartedAt.takeIf { paused })
        val stopResult = runCatching { recorder?.stop() }
        runCatching { recorder?.release() }
        recorder = null
        runCatching { activeDescriptor?.close() }
        activeDescriptor = null
        recording = false
        paused = false
        pauseStartedAt = 0L
        pausedDurationMs = 0L
        if (stopResult.isFailure || uri == null) {
            uri?.let { runCatching { contentResolver.delete(it, null, null) } }
            Toast.makeText(this, "The recording was too short or couldn't be saved.", Toast.LENGTH_SHORT).show()
        } else {
            runCatching {
                val values = ContentValues()
                if (Build.VERSION.SDK_INT >= 29) values.put(MediaStore.Audio.Media.IS_PENDING, 0)
                contentResolver.update(uri, values, null, null)
            }.onFailure {
                runCatching { contentResolver.delete(uri, null, null) }
                Toast.makeText(this, "Couldn't finish saving the recording.", Toast.LENGTH_SHORT).show()
            }
        }
        activeUri = null
        loadRecordings()
    }

    private fun loadRecordings() {
        val result = mutableListOf<RecordingItem>()
        val projection = arrayOf(MediaStore.Audio.Media._ID, MediaStore.Audio.Media.DISPLAY_NAME, MediaStore.Audio.Media.DATE_ADDED, MediaStore.Audio.Media.DURATION, MediaStore.Audio.Media.RELATIVE_PATH)
        runCatching {
            contentResolver.query(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, projection, null, null, MediaStore.Audio.Media.DATE_ADDED + " DESC")?.use { cursor ->
                val idCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media._ID)
                val nameCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.DISPLAY_NAME)
                val dateCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.DATE_ADDED)
                val durationCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.DURATION)
                val pathCol = cursor.getColumnIndex(MediaStore.Audio.Media.RELATIVE_PATH)
                while (cursor.moveToNext()) {
                    val path = if (pathCol >= 0) cursor.getString(pathCol).orEmpty() else ""
                    if (path.contains("Luo Recorder", true)) {
                        val uri = android.content.ContentUris.withAppendedId(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, cursor.getLong(idCol))
                        result += RecordingItem(uri, cursor.getString(nameCol) ?: "Recording", cursor.getLong(dateCol) * 1000, cursor.getLong(durationCol))
                    }
                }
            }
        }
        recordings = result
    }

    private fun playRecording(item: RecordingItem) {
        if (preparingUri == item.uri) return
        if (activePlayerUri == item.uri) {
            val active = player ?: return
            runCatching {
                if (active.isPlaying) {
                    active.pause()
                    playingUri = null
                } else {
                    active.start()
                    playingUri = item.uri
                }
            }.onFailure {
                playingUri = null
                runCatching { active.release() }
                player = null
                Toast.makeText(this, "Couldn't resume this recording.", Toast.LENGTH_SHORT).show()
            }
            return
        }
        runCatching {
            player?.release()
            player = null
            playingUri = null
            activePlayerUri = null
            preparingUri = item.uri
            val next = MediaPlayer()
            player = next
            next.setDataSource(this, item.uri)
            next.setOnPreparedListener { media ->
                if (player === media) {
                    preparingUri = null
                    runCatching {
                        media.start()
                        activePlayerUri = item.uri
                        playingUri = item.uri
                    }.onFailure {
                        playingUri = null
                        activePlayerUri = null
                        runCatching { media.release() }
                        if (player === media) player = null
                        Toast.makeText(this, "Couldn't play this recording.", Toast.LENGTH_SHORT).show()
                    }
                } else {
                    runCatching { media.release() }
                }
            }
            next.setOnCompletionListener { media ->
                if (player === media) {
                    playingUri = null
                    activePlayerUri = null
                    preparingUri = null
                    player = null
                }
                runCatching { media.release() }
            }
            next.setOnErrorListener { media, _, _ ->
                if (player === media) {
                    playingUri = null
                    preparingUri = null
                    player = null
                }
                runCatching { media.release() }
                Toast.makeText(this, "This recording couldn't be played.", Toast.LENGTH_SHORT).show()
                true
            }
            next.prepareAsync()
        }.onFailure {
            runCatching { player?.release() }
            player = null
            playingUri = null
            activePlayerUri = null
            preparingUri = null
            Toast.makeText(this, "Couldn't play this recording.", Toast.LENGTH_SHORT).show()
        }
    }

    private fun deleteRecording(item: RecordingItem) {
        if (playingUri == item.uri || activePlayerUri == item.uri || preparingUri == item.uri) { player?.release(); player = null; playingUri = null; activePlayerUri = null; preparingUri = null }
        contentResolver.delete(item.uri, null, null)
        loadRecordings()
    }

    private fun renameRecording(item: RecordingItem, name: String) {
        val clean = name.trim().ifBlank { return }
        contentResolver.update(item.uri, ContentValues().apply { put(MediaStore.Audio.Media.DISPLAY_NAME, if (clean.endsWith(".m4a", true)) clean else "$clean.m4a") }, null, null)
        loadRecordings()
    }

    override fun onDestroy() {
        if (recording) stopRecording()
        player?.release()
        player = null
        playingUri = null
        activePlayerUri = null
        preparingUri = null
        super.onDestroy()
    }
}

@Composable
private fun LuoRecorderScreen(recording: Boolean, paused: Boolean, elapsed: Long, waveform: List<Float>, recordings: List<RecordingItem>, playing: android.net.Uri?, preparing: android.net.Uri?,
    onBack: () -> Unit, onTick: () -> Unit, onPauseResume: () -> Unit, onRecord: () -> Unit, onPlay: (RecordingItem) -> Unit, onDelete: (RecordingItem) -> Unit, onRename: (RecordingItem, String) -> Unit, onShare: (RecordingItem) -> Unit) {
    var renameItem by remember { mutableStateOf<RecordingItem?>(null) }
    var renameText by remember { mutableStateOf("") }
    var swipedRecordingKey by remember { mutableStateOf<String?>(null) }
    val pulse = rememberInfiniteTransition(label = "recorderPulse")
    val pulseScale by pulse.animateFloat(1f, 1.055f, infiniteRepeatable(tween(1050), RepeatMode.Reverse), label = "recordingPulse")
    LaunchedEffect(recording, paused) { while (recording && !paused) { delay(250); onTick() } }
    LuoGlassBackdrop {
        Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().imePadding().padding(horizontal = 20.dp)) {
            Row(Modifier.fillMaxWidth().padding(top = 12.dp, bottom = 24.dp), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onBack) { Icon(Icons.Rounded.ArrowBack, "Back", tint = RecorderText) }
                Column(Modifier.weight(1f).padding(start = 8.dp)) {
                    Text("LUO RECORDER", color = RecorderText, fontSize = 13.sp, fontWeight = FontWeight.Bold, letterSpacing = 2.sp)
                    Text("Capture ideas. Keep every detail.", color = RecorderMuted, fontSize = 11.sp)
                }
            }
            LuoGlassPanel(Modifier.fillMaxWidth(), radius = 28.dp) {
                Column(Modifier.fillMaxWidth().padding(vertical = 30.dp, horizontal = 22.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Box(Modifier.size(184.dp).then(if (recording && !paused) Modifier.scale(pulseScale) else Modifier).background(if (recording && !paused) LuoThemeColor(Color(0x33FF5A64)) else if (paused) LuoThemeColor(Color(0x33E6B75B)) else LuoThemeColor(Color(0x1CFFFFFF)), CircleShape), contentAlignment = Alignment.Center) {
                        Box(Modifier.size(142.dp).then(if (recording && !paused) Modifier.scale(2f - pulseScale) else Modifier).background(if (recording && !paused) LuoThemeColor(Color(0x22FF5A64)) else if (paused) LuoThemeColor(Color(0x22E6B75B)) else LuoThemeColor(Color(0x14FFFFFF)), CircleShape), contentAlignment = Alignment.Center) {
                            Icon(Icons.Rounded.Mic, null, tint = if (recording && !paused) LuoThemeColor(Color(0xFFFF737B)) else if (paused) LuoThemeColor(Color(0xFFE6B75B)) else RecorderText, modifier = Modifier.size(58.dp))
                        }
                    }
                    Text(if (paused) "PAUSED" else if (recording) "RECORDING" else "READY TO RECORD", color = if (recording && !paused) LuoThemeColor(Color(0xFFFF858C)) else if (paused) LuoThemeColor(Color(0xFFE6B75B)) else RecorderMuted, fontSize = 11.sp, letterSpacing = 2.sp, modifier = Modifier.padding(top = 22.dp))
                    Text(formatRecordingTime(elapsed), color = RecorderText, fontSize = 38.sp, fontWeight = FontWeight.Light, modifier = Modifier.padding(top = 6.dp))
                    androidx.compose.foundation.Canvas(Modifier.fillMaxWidth().height(48.dp).padding(top = 8.dp)) {
                        val count = waveform.size.coerceAtLeast(1)
                        val slot = size.width / count
                        waveform.forEachIndexed { index, level ->
                            val barHeight = (size.height * level.coerceIn(0f, 1f)).coerceAtLeast(2.dp.toPx())
                            val x = slot * index + slot / 2f
                            drawLine(
                                color = if (recording && !paused) LuoThemeColor(Color(0xFFFF737B)) else if (paused) LuoThemeColor(Color(0xFFE6B75B)) else LuoThemeColor(Color(0xFF9BAFC6)),
                                start = androidx.compose.ui.geometry.Offset(x, (size.height - barHeight) / 2f),
                                end = androidx.compose.ui.geometry.Offset(x, (size.height + barHeight) / 2f),
                                strokeWidth = (slot * 0.55f).coerceAtLeast(2.dp.toPx()),
                                cap = androidx.compose.ui.graphics.StrokeCap.Round
                            )
                        }
                    }
                    Row(Modifier.fillMaxWidth().padding(top = 22.dp), horizontalArrangement = Arrangement.spacedBy(9.dp)) {
                        Button(onClick = onRecord, modifier = Modifier.weight(1f).height(54.dp), shape = RoundedCornerShape(18.dp), colors = ButtonDefaults.buttonColors(containerColor = if (recording) LuoThemeColor(Color(0xFFFF737B)) else RecorderText, contentColor = RecorderBg)) {
                            Icon(if (recording) Icons.Rounded.Stop else Icons.Rounded.FiberManualRecord, null)
                            Spacer(Modifier.width(7.dp))
                            Text(if (recording) "Finish" else "Record", fontWeight = FontWeight.SemiBold)
                        }
                        if (recording) {
                            OutlinedButton(onClick = onPauseResume, modifier = Modifier.weight(1f).height(54.dp), shape = RoundedCornerShape(18.dp), border = BorderStroke(1.dp, LuoThemeColor(Color(0x66FFFFFF)))) {
                                Icon(if (paused) Icons.Rounded.PlayArrow else Icons.Rounded.Pause, null)
                                Spacer(Modifier.width(6.dp))
                                Text(if (paused) "Resume" else "Pause", color = RecorderText)
                            }
                        }
                    }
                    Text(if (paused) "Recording is safely paused. Resume whenever you're ready." else if (recording) "Pause or finish your recording at any time." else "Saved directly to Music / Luo Recorder", color = RecorderMuted, fontSize = 10.sp, modifier = Modifier.padding(top = 10.dp))
                }
            }
            Row(Modifier.fillMaxWidth().padding(top = 25.dp, bottom = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("YOUR RECORDINGS", color = RecorderText, fontSize = 12.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.5.sp)
                Spacer(Modifier.weight(1f))
                Text(recordings.size.toString() + " files", color = RecorderMuted, fontSize = 11.sp)
            }
            LazyColumn(verticalArrangement = Arrangement.spacedBy(9.dp), contentPadding = PaddingValues(bottom = 24.dp)) {
                items(recordings, key = { it.uri.toString() }) { item ->
                    LuoGlassPanel(Modifier.fillMaxWidth(), radius = 17.dp, subtle = true) {
                        Row(
                            Modifier.fillMaxWidth()
                                .luoMotionGestures(
                                    swipeDirections = setOf(LuoMotionSwipe.LEFT, LuoMotionSwipe.RIGHT),
                                    onSwipe = { direction ->
                                        swipedRecordingKey = if (direction == LuoMotionSwipe.LEFT) item.uri.toString() else null
                                    },
                                    onLongPress = { onShare(item) }
                                )
                                .padding(horizontal = 12.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            IconButton(onClick = { onPlay(item) }) {
                                if (preparing == item.uri) CircularProgressIndicator(Modifier.size(25.dp), strokeWidth = 2.dp, color = RecorderText)
                                else Icon(if (playing == item.uri) Icons.Rounded.PauseCircle else Icons.Rounded.PlayCircle, "Play", tint = RecorderText, modifier = Modifier.size(30.dp))
                            }
                            Column(Modifier.weight(1f).padding(start = 5.dp)) {
                                Text(item.title, color = RecorderText, fontWeight = FontWeight.Medium, maxLines = 1)
                                Text(SimpleDateFormat("d MMM · HH:mm", Locale.getDefault()).format(Date(item.date)) + " · " + formatRecordingTime(item.duration), color = RecorderMuted, fontSize = 10.sp, modifier = Modifier.padding(top = 4.dp))
                            }
                            if (swipedRecordingKey == item.uri.toString()) {
                                IconButton(onClick = { onShare(item); swipedRecordingKey = null }) {
                                    Icon(Icons.Rounded.Share, "Share recording", tint = RecorderText)
                                }
                                IconButton(onClick = {
                                    renameItem = item
                                    renameText = item.title.removeSuffix(".m4a")
                                    swipedRecordingKey = null
                                }) { Icon(Icons.Rounded.Edit, "Rename", tint = RecorderMuted) }
                                IconButton(onClick = { onDelete(item); swipedRecordingKey = null }) {
                                    Icon(Icons.Rounded.DeleteOutline, "Delete", tint = RecorderMuted)
                                }
                                IconButton(onClick = { swipedRecordingKey = null }) {
                                    Icon(Icons.Rounded.Close, "Close recording actions", tint = RecorderMuted)
                                }
                            } else {
                                IconButton(onClick = { swipedRecordingKey = item.uri.toString() }) {
                                    Icon(Icons.Rounded.MoreHoriz, "Recording actions", tint = RecorderMuted)
                                }
                            }
                        }
                    }
                }
                if (recordings.isEmpty()) item { Text("Your recordings will appear here.", color = RecorderMuted, modifier = Modifier.fillMaxWidth().padding(25.dp)) }
            }
        }
    }
    renameItem?.let { item ->
        AlertDialog(onDismissRequest = { renameItem = null }, title = { Text("Rename recording") }, text = { OutlinedTextField(renameText, { renameText = it }, singleLine = true) },
            confirmButton = { TextButton(onClick = { onRename(item, renameText); renameItem = null }) { Text("Save") } },
            dismissButton = { TextButton(onClick = { renameItem = null }) { Text("Cancel") } })
    }
}

private fun formatRecordingTime(ms: Long): String {
    val seconds = (ms / 1000).coerceAtLeast(0)
    return "%02d:%02d".format(seconds / 60, seconds % 60)
}
