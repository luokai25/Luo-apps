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

private val RecorderBg = Color(0xFF090B10)
private val RecorderText = Color(0xFFE9EDF4)
private val RecorderMuted = Color(0xFFA3ADBA)
private data class RecordingItem(val uri: android.net.Uri, val title: String, val date: Long, val duration: Long)

class RecorderActivity : ComponentActivity() {
    private var recorder: MediaRecorder? = null
    private var activeUri: android.net.Uri? = null
    private var activeDescriptor: android.os.ParcelFileDescriptor? = null
    private var startedAt = 0L
    private var player: MediaPlayer? = null
    private var recording by mutableStateOf(false)
    private var elapsed by mutableLongStateOf(0L)
    private var recordings by mutableStateOf<List<RecordingItem>>(emptyList())
    private var playingUri by mutableStateOf<android.net.Uri?>(null)
    private val permission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) startRecording() else Toast.makeText(this, "Microphone permission is required to record.", Toast.LENGTH_LONG).show()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        loadRecordings()
        setContent {
            MaterialTheme(colorScheme = darkColorScheme(background = RecorderBg, surface = Color(0xFF171B22), primary = RecorderText)) {
                LuoRecorderScreen(recording, elapsed, recordings, playingUri,
                    onBack = { finish() },
                    onTick = { elapsed += 250L },
                    onRecord = {
                        if (recording) stopRecording()
                        else if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) startRecording()
                        else permission.launch(Manifest.permission.RECORD_AUDIO)
                    },
                    onPlay = ::playRecording,
                    onDelete = ::deleteRecording,
                    onRename = ::renameRecording
                )
            }
        }
    }

    private fun startRecording() {
        if (recording) return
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
            val uri = contentResolver.insert(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, values) ?: error("Couldn't create recording file")
            val descriptor = contentResolver.openFileDescriptor(uri, "w") ?: error("Couldn't open recording file")
            val next = if (Build.VERSION.SDK_INT >= 31) MediaRecorder(this) else @Suppress("DEPRECATION") MediaRecorder()
            next.setAudioSource(MediaRecorder.AudioSource.MIC)
            next.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
            next.setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
            next.setAudioEncodingBitRate(128000)
            next.setAudioSamplingRate(44100)
            next.setOutputFile(descriptor.fileDescriptor)
            next.prepare()
            next.start()
            recorder = next
            activeUri = uri
            activeDescriptor = descriptor
            startedAt = System.currentTimeMillis()
            elapsed = 0
            recording = true
        }.onFailure {
            activeUri?.let { contentResolver.delete(it, null, null) }
            activeDescriptor?.close()
            activeUri = null
            activeDescriptor = null
            Toast.makeText(this, "Couldn't start recording: " + (it.localizedMessage ?: "unknown error"), Toast.LENGTH_LONG).show()
        }
    }

    private fun stopRecording() {
        val uri = activeUri
        runCatching { recorder?.stop() }.onFailure {
            uri?.let { contentResolver.delete(it, null, null) }
            Toast.makeText(this, "The recording was too short and couldn't be saved.", Toast.LENGTH_SHORT).show()
        }
        runCatching { recorder?.release() }
        recorder = null
        runCatching { activeDescriptor?.close() }
        activeDescriptor = null
        recording = false
        uri?.let {
            val values = ContentValues()
            if (Build.VERSION.SDK_INT >= 29) values.put(MediaStore.Audio.Media.IS_PENDING, 0)
            contentResolver.update(it, values, null, null)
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
        if (playingUri == item.uri) {
            player?.let { runCatching { if (it.isPlaying) it.pause() else it.start() } }
            playingUri = null
            return
        }
        runCatching {
            player?.release()
            player = MediaPlayer().apply {
                setDataSource(this@RecorderActivity, item.uri)
                setOnCompletionListener { playingUri = null; it.release(); player = null }
                prepare()
                start()
            }
            playingUri = item.uri
        }.onFailure { Toast.makeText(this, "Couldn't play this recording.", Toast.LENGTH_SHORT).show() }
    }

    private fun deleteRecording(item: RecordingItem) {
        if (playingUri == item.uri) { player?.release(); player = null; playingUri = null }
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
        super.onDestroy()
    }
}

@Composable
private fun LuoRecorderScreen(recording: Boolean, elapsed: Long, recordings: List<RecordingItem>, playing: android.net.Uri?,
    onBack: () -> Unit, onTick: () -> Unit, onRecord: () -> Unit, onPlay: (RecordingItem) -> Unit, onDelete: (RecordingItem) -> Unit, onRename: (RecordingItem, String) -> Unit) {
    var renameItem by remember { mutableStateOf<RecordingItem?>(null) }
    var renameText by remember { mutableStateOf("") }
    LaunchedEffect(recording) { while (recording) { delay(250); onTick() } }
    Box(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(Color(0xFF273243), RecorderBg, Color(0xFF08090C))))) {
        Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().padding(horizontal = 20.dp)) {
            Row(Modifier.fillMaxWidth().padding(top = 12.dp, bottom = 24.dp), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onBack) { Icon(Icons.Rounded.ArrowBack, "Back", tint = RecorderText) }
                Column(Modifier.weight(1f).padding(start = 8.dp)) {
                    Text("LUO RECORDER", color = RecorderText, fontSize = 13.sp, fontWeight = FontWeight.Bold, letterSpacing = 2.sp)
                    Text("Capture ideas. Keep every detail.", color = RecorderMuted, fontSize = 11.sp)
                }
            }
            Surface(Modifier.fillMaxWidth(), color = Color(0xAA171B22), shape = RoundedCornerShape(28.dp), border = BorderStroke(1.dp, Color(0x22FFFFFF))) {
                Column(Modifier.fillMaxWidth().padding(vertical = 30.dp, horizontal = 22.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Box(Modifier.size(184.dp).background(if (recording) Color(0x33FF5A64) else Color(0x1CFFFFFF), CircleShape), contentAlignment = Alignment.Center) {
                        Box(Modifier.size(142.dp).background(if (recording) Color(0x22FF5A64) else Color(0x14FFFFFF), CircleShape), contentAlignment = Alignment.Center) {
                            Icon(Icons.Rounded.Mic, null, tint = if (recording) Color(0xFFFF737B) else RecorderText, modifier = Modifier.size(58.dp))
                        }
                    }
                    Text(if (recording) "RECORDING" else "READY TO RECORD", color = if (recording) Color(0xFFFF858C) else RecorderMuted, fontSize = 11.sp, letterSpacing = 2.sp, modifier = Modifier.padding(top = 22.dp))
                    Text(formatRecordingTime(elapsed), color = RecorderText, fontSize = 38.sp, fontWeight = FontWeight.Light, modifier = Modifier.padding(top = 6.dp))
                    Button(onClick = onRecord, modifier = Modifier.fillMaxWidth().padding(top = 22.dp).height(54.dp), shape = RoundedCornerShape(18.dp), colors = ButtonDefaults.buttonColors(containerColor = if (recording) Color(0xFFFF737B) else RecorderText, contentColor = RecorderBg)) {
                        Icon(if (recording) Icons.Rounded.Stop else Icons.Rounded.FiberManualRecord, null)
                        Spacer(Modifier.width(9.dp))
                        Text(if (recording) "Finish recording" else "Start recording", fontWeight = FontWeight.SemiBold)
                    }
                    Text(if (recording) "Keep Luo Recorder open while capturing audio." else "Saved directly to Music / Luo Recorder", color = RecorderMuted, fontSize = 10.sp, modifier = Modifier.padding(top = 10.dp))
                }
            }
            Row(Modifier.fillMaxWidth().padding(top = 25.dp, bottom = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("YOUR RECORDINGS", color = RecorderText, fontSize = 12.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.5.sp)
                Spacer(Modifier.weight(1f))
                Text(recordings.size.toString() + " files", color = RecorderMuted, fontSize = 11.sp)
            }
            LazyColumn(verticalArrangement = Arrangement.spacedBy(9.dp), contentPadding = PaddingValues(bottom = 24.dp)) {
                items(recordings, key = { it.uri.toString() }) { item ->
                    Surface(Modifier.fillMaxWidth(), shape = RoundedCornerShape(17.dp), color = Color(0x99171B22), border = BorderStroke(1.dp, Color(0x20FFFFFF))) {
                        Row(Modifier.padding(horizontal = 12.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                            IconButton(onClick = { onPlay(item) }) { Icon(if (playing == item.uri) Icons.Rounded.PauseCircle else Icons.Rounded.PlayCircle, "Play", tint = RecorderText, modifier = Modifier.size(30.dp)) }
                            Column(Modifier.weight(1f).padding(start = 5.dp)) {
                                Text(item.title, color = RecorderText, fontWeight = FontWeight.Medium, maxLines = 1)
                                Text(SimpleDateFormat("d MMM · HH:mm", Locale.getDefault()).format(Date(item.date)) + " · " + formatRecordingTime(item.duration), color = RecorderMuted, fontSize = 10.sp, modifier = Modifier.padding(top = 4.dp))
                            }
                            IconButton(onClick = { renameItem = item; renameText = item.title.removeSuffix(".m4a") }) { Icon(Icons.Rounded.Edit, "Rename", tint = RecorderMuted) }
                            IconButton(onClick = { onDelete(item) }) { Icon(Icons.Rounded.DeleteOutline, "Delete", tint = RecorderMuted) }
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
