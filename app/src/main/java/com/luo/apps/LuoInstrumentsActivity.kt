package com.luo.apps

import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.media.SoundPool
import android.os.Bundle
import android.os.SystemClock
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ArrowBack
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.FileProvider
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.PI
import kotlin.math.sin

private val InstrumentInk = Color(0xFF080B11)
private val InstrumentPanel = Color(0xFF151C27)
private val InstrumentText = Color(0xFFEAF1FA)
private val InstrumentMuted = Color(0xFF8D9AAC)
private val InstrumentBlue = Color(0xFF82BFFF)

internal enum class InstrumentFamily(val label: String, val tint: Color) {
    KEYS("Keys", Color(0xFF8CBFFF)),
    STRINGS("Strings", Color(0xFFD6A6FF)),
    WINDS("Winds", Color(0xFF82D9C5)),
    PERCUSSION("Percussion", Color(0xFFFFB978)),
    ELECTRONIC("Electronic", Color(0xFF8EDCF5))
}

internal enum class InstrumentTone { PIANO, PLUCK, BOW, FLUTE, REED, BRASS, DRUM, SYNTH }

internal data class LuoInstrument(
    val id: String,
    val name: String,
    val family: InstrumentFamily,
    val description: String,
    val tone: InstrumentTone,
    val range: String,
    val accent: Color,
    val icon: String
)

internal val luoInstruments = listOf(
    LuoInstrument("grand-piano", "Grand Piano", InstrumentFamily.KEYS, "Expressive concert piano with a bright attack and warm decay.", InstrumentTone.PIANO, "A0 – C8", Color(0xFF9CC8FF), "PIANO"),
    LuoInstrument("upright-piano", "Upright Piano", InstrumentFamily.KEYS, "Intimate, rounded piano character for close arrangements.", InstrumentTone.PIANO, "A0 – C8", Color(0xFF8CB7E8), "UPRIGHT"),
    LuoInstrument("electric-piano", "Electric Piano", InstrumentFamily.KEYS, "Soft bell-like electric keys with a mellow sustain.", InstrumentTone.SYNTH, "E1 – G7", Color(0xFF91C9FF), "E-PIANO"),
    LuoInstrument("harpsichord", "Harpsichord", InstrumentFamily.KEYS, "Crisp plucked keyboard tone with a short, clear release.", InstrumentTone.PLUCK, "C2 – C7", Color(0xFFC3A8FF), "HARPSI"),
    LuoInstrument("acoustic-guitar", "Acoustic Guitar", InstrumentFamily.STRINGS, "Resonant steel-string character with a natural pluck.", InstrumentTone.PLUCK, "E2 – E6", Color(0xFFE6B58B), "ACOUSTIC"),
    LuoInstrument("electric-guitar", "Electric Guitar", InstrumentFamily.STRINGS, "Singing amplified tone with a controllable sustain.", InstrumentTone.SYNTH, "E2 – E6", Color(0xFFB9A4FF), "ELECTRIC"),
    LuoInstrument("bass-guitar", "Bass Guitar", InstrumentFamily.STRINGS, "Deep, focused low end for rhythm and groove.", InstrumentTone.PLUCK, "E1 – G4", Color(0xFFB6A2E8), "BASS"),
    LuoInstrument("violin", "Violin", InstrumentFamily.STRINGS, "Bright bowed voice with a smooth, sustained core.", InstrumentTone.BOW, "G3 – A7", Color(0xFFE2A2B0), "VIOLIN"),
    LuoInstrument("viola", "Viola", InstrumentFamily.STRINGS, "Warm, mellow bowed strings in the middle register.", InstrumentTone.BOW, "C3 – E6", Color(0xFFD9A4B7), "VIOLA"),
    LuoInstrument("cello", "Cello", InstrumentFamily.STRINGS, "Rich lower strings with a rounded orchestral body.", InstrumentTone.BOW, "C2 – A5", Color(0xFFC990A5), "CELLO"),
    LuoInstrument("harp", "Concert Harp", InstrumentFamily.STRINGS, "Shimmering plucked strings with a long natural tail.", InstrumentTone.PLUCK, "C1 – G7", Color(0xFFE3C18D), "HARP"),
    LuoInstrument("oud", "Oud", InstrumentFamily.STRINGS, "Expressive, woody plucked tone from the Middle East.", InstrumentTone.PLUCK, "C2 – C6", Color(0xFFD8A36F), "OUD"),
    LuoInstrument("sitar", "Sitar", InstrumentFamily.STRINGS, "Bright, buzzing plucked tone with a resonant character.", InstrumentTone.PLUCK, "C2 – C6", Color(0xFFE1B77C), "SITAR"),
    LuoInstrument("flute", "Concert Flute", InstrumentFamily.WINDS, "Pure, airy breath tone with a gentle attack.", InstrumentTone.FLUTE, "C4 – C7", Color(0xFF91DCCB), "FLUTE"),
    LuoInstrument("ney", "Ney", InstrumentFamily.WINDS, "Breathy reed-flute character with a soft, intimate edge.", InstrumentTone.FLUTE, "C4 – C7", Color(0xFF9AD8C3), "NEY"),
    LuoInstrument("clarinet", "Clarinet", InstrumentFamily.WINDS, "Focused woody reed tone with a rounded low register.", InstrumentTone.REED, "E3 – G6", Color(0xFF9CC9A8), "CLARINET"),
    LuoInstrument("saxophone", "Saxophone", InstrumentFamily.WINDS, "Expressive reed voice with a warm, brassy edge.", InstrumentTone.REED, "Bb2 – F6", Color(0xFFE2C17F), "SAX"),
    LuoInstrument("trumpet", "Trumpet", InstrumentFamily.WINDS, "Clear brass projection with a brilliant upper register.", InstrumentTone.BRASS, "F#3 – D6", Color(0xFFE8B36E), "TRUMPET"),
    LuoInstrument("drum-kit", "Drum Kit", InstrumentFamily.PERCUSSION, "A compact kit for kick, snare, hats and tom patterns.", InstrumentTone.DRUM, "Percussive", Color(0xFFE7A36E), "DRUMS"),
    LuoInstrument("tabla", "Tabla", InstrumentFamily.PERCUSSION, "Articulated hand-drum tones inspired by North Indian tabla.", InstrumentTone.DRUM, "Percussive", Color(0xFFE5B17D), "TABLA"),
    LuoInstrument("darbuka", "Darbuka", InstrumentFamily.PERCUSSION, "Punchy doum and tek hand-drum sounds.", InstrumentTone.DRUM, "Percussive", Color(0xFFE8A878), "DARBUKA"),
    LuoInstrument("marimba", "Marimba", InstrumentFamily.PERCUSSION, "Warm wooden mallet tone with a rounded resonance.", InstrumentTone.PLUCK, "C2 – C7", Color(0xFFC9B17D), "MARIMBA"),
    LuoInstrument("kalimba", "Kalimba", InstrumentFamily.PERCUSSION, "Gentle, sparkling thumb-piano notes.", InstrumentTone.PLUCK, "C4 – C6", Color(0xFFB7D6A0), "KALIMBA"),
    LuoInstrument("synthesizer", "Synthesizer", InstrumentFamily.ELECTRONIC, "A flexible electronic voice for modern sound design.", InstrumentTone.SYNTH, "C0 – C8", Color(0xFF86D9F5), "SYNTH"),
    LuoInstrument("drum-machine", "Drum Machine", InstrumentFamily.ELECTRONIC, "Electronic kick, clap, hat and percussion patterns.", InstrumentTone.DRUM, "Percussive", Color(0xFF89D4EE), "MACHINE")
)

class LuoInstrumentsActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent { LuoInstrumentsScreen(onClose = ::finish) }
    }
}

@Composable
private fun LuoInstrumentsScreen(onClose: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var selectedFamily by remember { mutableStateOf<InstrumentFamily?>(null) }
    var selected by remember { mutableStateOf(luoInstruments.first()) }
    var query by remember { mutableStateOf("") }
    var octave by remember { mutableIntStateOf(4) }
    var masterVolume by remember { mutableFloatStateOf(0.82f) }
    var reverbAmount by remember { mutableFloatStateOf(0.18f) }
    var chorusAmount by remember { mutableFloatStateOf(0.12f) }
    var brightness by remember { mutableFloatStateOf(0.55f) }
    var appliedReverb by remember { mutableFloatStateOf(0.18f) }
    var appliedChorus by remember { mutableFloatStateOf(0.12f) }
    var appliedBrightness by remember { mutableFloatStateOf(0.55f) }
    var metronome by remember { mutableStateOf(false) }
    var bpm by remember { mutableIntStateOf(96) }
    var showControls by remember { mutableStateOf(false) }
    var loaded by remember { mutableStateOf(false) }
    var activeNote by remember { mutableIntStateOf(-1) }
    var activeNoteGeneration by remember { mutableIntStateOf(0) }
    var isRecording by remember { mutableStateOf(false) }
    var recordingStartedAt by remember { mutableLongStateOf(0L) }
    val recordedNotes = remember { mutableStateListOf<LuoMidiNote>() }
    val audio = remember { LuoInstrumentAudio(context.applicationContext) }

    DisposableEffect(Unit) { onDispose { audio.release() } }
    LaunchedEffect(selected.id, appliedReverb, appliedChorus, appliedBrightness) {
        loaded = false
        withContext(Dispatchers.IO) { audio.prepare(selected, appliedReverb, appliedChorus, appliedBrightness) }
        kotlinx.coroutines.withTimeoutOrNull(8000L) {
            while (audio.readyCount() < 88) kotlinx.coroutines.delay(40)
        }
        loaded = audio.readyCount() > 0
    }
    LaunchedEffect(metronome, bpm, selected.id, masterVolume) {
        while (metronome) {
            audio.playMetronome(masterVolume)
            kotlinx.coroutines.delay(60_000L / bpm.coerceIn(40, 220))
        }
    }

    fun triggerNote(note: Int) {
        audio.play(note, masterVolume)
        if (isRecording) {
            val elapsed = (SystemClock.elapsedRealtime() - recordingStartedAt).coerceAtLeast(0L)
            recordedNotes.add(LuoMidiNote(note.coerceIn(0, 127), elapsed, 240L))
        }
        activeNote = note
        val generation = ++activeNoteGeneration
        scope.launch {
            kotlinx.coroutines.delay(160)
            if (activeNoteGeneration == generation) activeNote = -1
        }
    }

    val filtered = remember(selectedFamily, query) {
        luoInstruments.filter {
            (selectedFamily == null || it.family == selectedFamily) &&
                (query.isBlank() || it.name.contains(query, true) || it.description.contains(query, true))
        }
    }

    Column(
        Modifier.fillMaxSize().background(InstrumentInk)
            .windowInsetsPadding(WindowInsets.safeDrawing)
            .verticalScroll(rememberScrollState())
            .padding(start = 18.dp, end = 18.dp, top = 10.dp, bottom = 28.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onClose) {
                Icon(Icons.Rounded.ArrowBack, "Back", tint = InstrumentText)
            }
            Column(Modifier.weight(1f)) {
                Text("LUO INSTRUMENTS", color = InstrumentText, fontSize = 12.sp, fontWeight = FontWeight.Bold, letterSpacing = 2.4.sp)
                Text("A world of sound, at your fingertips", color = InstrumentMuted, fontSize = 11.sp)
            }
            Surface(
                onClick = { showControls = !showControls },
                shape = CircleShape,
                color = if (showControls) Color(0xFF263A52) else Color(0x221F2D40),
                border = androidx.compose.foundation.BorderStroke(1.dp, Color(0x447C9AB9))
            ) { Box(Modifier.size(42.dp), contentAlignment = Alignment.Center) { Icon(Icons.Rounded.Tune, "Studio controls", tint = InstrumentText) } }
        }

        Spacer(Modifier.height(22.dp))
        Text("FIND YOUR SOUND", color = InstrumentMuted, fontSize = 10.sp, letterSpacing = 2.sp)
        Spacer(Modifier.height(9.dp))
        OutlinedTextField(
            value = query, onValueChange = { query = it },
            modifier = Modifier.fillMaxWidth(),
            placeholder = { Text("Search instruments", color = InstrumentMuted) },
            leadingIcon = { Icon(Icons.Rounded.Search, null, tint = InstrumentMuted) },
            singleLine = true,
            shape = RoundedCornerShape(18.dp),
            colors = OutlinedTextFieldDefaults.colors(
                focusedBorderColor = InstrumentBlue,
                unfocusedBorderColor = Color(0x334F6279),
                focusedTextColor = InstrumentText,
                unfocusedTextColor = InstrumentText,
                cursorColor = InstrumentBlue
            )
        )
        Spacer(Modifier.height(12.dp))
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(selected = selectedFamily == null, onClick = { selectedFamily = null }, label = { Text("All") })
            InstrumentFamily.entries.forEach { family ->
                FilterChip(selected = selectedFamily == family, onClick = { selectedFamily = if (selectedFamily == family) null else family }, label = { Text(family.label) })
            }
        }
        Spacer(Modifier.height(14.dp))
        LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp), contentPadding = PaddingValues(end = 8.dp)) {
            items(filtered, key = { it.id }) { instrument ->
                InstrumentChoiceCard(instrument, selected.id == instrument.id) { selected = instrument }
            }
        }

        Spacer(Modifier.height(18.dp))
        LuoInstrumentStage(selected, loaded, activeNote, onNote = { note ->
            triggerNote(note)
        }, octave = octave)

        Spacer(Modifier.height(16.dp))
        when {
            selected.tone == InstrumentTone.DRUM -> DrumPadGrid(selected, onHit = ::triggerNote)
            selected.id in setOf("grand-piano", "upright-piano", "electric-piano", "harpsichord", "synthesizer") -> {
                PianoKeyboard(octave, activeNote, onNote = ::triggerNote)
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Text("OCTAVE", color = InstrumentMuted, fontSize = 10.sp, letterSpacing = 1.5.sp)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        TextButton(onClick = { octave = (octave - 1).coerceAtLeast(1) }) { Text("−") }
                        Text("C${octave}", color = InstrumentText, fontWeight = FontWeight.SemiBold)
                        TextButton(onClick = { octave = (octave + 1).coerceAtMost(6) }) { Text("+") }
                    }
                }
            }
            selected.family == InstrumentFamily.WINDS -> WindPlaySurface(selected, activeNote, onNote = ::triggerNote)
            selected.id == "marimba" || selected.id == "kalimba" -> MalletPlaySurface(selected, activeNote, onNote = ::triggerNote)
            else -> StringPlaySurface(selected, activeNote, onNote = ::triggerNote)
        }

        Spacer(Modifier.height(12.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Column {
                Text("PLAYING", color = InstrumentMuted, fontSize = 9.sp, letterSpacing = 1.8.sp)
                Text(selected.name, color = InstrumentText, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
            }
            Text(if (loaded) "SOUND READY" else "PREPARING SOUND…", color = if (loaded) Color(0xFF8BD8B6) else InstrumentMuted, fontSize = 9.sp, letterSpacing = 1.sp)
        }

        if (showControls) {
            Spacer(Modifier.height(16.dp))
            Surface(color = InstrumentPanel, shape = RoundedCornerShape(22.dp), border = androidx.compose.foundation.BorderStroke(1.dp, Color(0x334F6279))) {
                Column(Modifier.fillMaxWidth().padding(16.dp)) {
                    Text("STUDIO CONTROLS", color = InstrumentText, fontSize = 11.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.7.sp)
                    Spacer(Modifier.height(10.dp))
                    Text("Master volume", color = InstrumentMuted, fontSize = 12.sp)
                    Slider(value = masterVolume, onValueChange = { masterVolume = it }, valueRange = 0f..1f)
                    Spacer(Modifier.height(8.dp))
                    Text("REVERB", color = InstrumentMuted, fontSize = 10.sp, letterSpacing = 1.4.sp)
                    Slider(value = reverbAmount, onValueChange = { reverbAmount = it }, valueRange = 0f..1f)
                    Text("CHORUS", color = InstrumentMuted, fontSize = 10.sp, letterSpacing = 1.4.sp)
                    Slider(value = chorusAmount, onValueChange = { chorusAmount = it }, valueRange = 0f..1f)
                    Text("TONE · DARK TO BRIGHT", color = InstrumentMuted, fontSize = 10.sp, letterSpacing = 1.4.sp)
                    Slider(value = brightness, onValueChange = { brightness = it }, valueRange = 0f..1f)
                    OutlinedButton(
                        onClick = {
                            appliedReverb = reverbAmount
                            appliedChorus = chorusAmount
                            appliedBrightness = brightness
                        },
                        enabled = reverbAmount != appliedReverb || chorusAmount != appliedChorus || brightness != appliedBrightness
                    ) { Text("Apply sound shaping") }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("Metronome", color = InstrumentText, modifier = Modifier.weight(1f))
                        Switch(checked = metronome, onCheckedChange = { metronome = it })
                    }
                    if (metronome) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("TEMPO", color = InstrumentMuted, fontSize = 10.sp, letterSpacing = 1.5.sp, modifier = Modifier.weight(1f))
                            TextButton(onClick = { bpm = (bpm - 4).coerceAtLeast(40) }) { Text("−") }
                            Text("$bpm BPM", color = InstrumentText)
                            TextButton(onClick = { bpm = (bpm + 4).coerceAtMost(220) }) { Text("+") }
                        }
                    }
                    Spacer(Modifier.height(12.dp))
                    Text("PERFORMANCE CAPTURE", color = InstrumentMuted, fontSize = 10.sp, letterSpacing = 1.5.sp)
                    Spacer(Modifier.height(8.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                        Button(
                            onClick = {
                                if (isRecording) {
                                    isRecording = false
                                } else {
                                    recordedNotes.clear()
                                    recordingStartedAt = SystemClock.elapsedRealtime()
                                    isRecording = true
                                }
                            },
                            modifier = Modifier.weight(1f),
                            colors = ButtonDefaults.buttonColors(containerColor = if (isRecording) Color(0xFF8F3D4B) else Color(0xFF263F5A))
                        ) { Text(if (isRecording) "Stop recording" else "Record") }
                        OutlinedButton(
                            onClick = {
                                runCatching {
                                    val bytes = LuoMidiEncoder.encode(recordedNotes.toList(), bpm)
                                    val folder = context.cacheDir.resolve("instrument-exports").apply { mkdirs() }
                                    val file = folder.resolve("Luo-${selected.id}-${System.currentTimeMillis()}.mid")
                                    file.writeBytes(bytes)
                                    val uri = FileProvider.getUriForFile(context, "${context.packageName}.provider", file)
                                    val share = Intent(Intent.ACTION_SEND).apply {
                                        type = "audio/midi"
                                        putExtra(Intent.EXTRA_STREAM, uri)
                                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                    }
                                    context.startActivity(Intent.createChooser(share, "Export MIDI performance"))
                                }.onFailure {
                                    android.widget.Toast.makeText(context, "Could not export MIDI: ${it.message ?: "unknown error"}", android.widget.Toast.LENGTH_LONG).show()
                                }
                            },
                            modifier = Modifier.weight(1f),
                            enabled = recordedNotes.isNotEmpty() && !isRecording
                        ) { Text("Export MIDI · ${recordedNotes.size}") }
                    }
                    Text(
                        if (isRecording) "Recording note taps · stop to export your performance."
                        else "Record note taps, then export a standard MIDI file to another music app.",
                        color = InstrumentMuted, fontSize = 10.sp
                    )
                }
            }
        }
    }
}

@Composable
private fun InstrumentChoiceCard(item: LuoInstrument, selected: Boolean, onClick: () -> Unit) {
    Surface(
        onClick = onClick,
        color = if (selected) Color(0xFF1D2B3C) else InstrumentPanel,
        shape = RoundedCornerShape(18.dp),
        border = androidx.compose.foundation.BorderStroke(1.dp, if (selected) item.accent.copy(alpha = 0.8f) else Color(0x224F6279))
    ) {
        Column(Modifier.width(132.dp).padding(12.dp)) {
            Box(Modifier.fillMaxWidth().height(68.dp).clip(RoundedCornerShape(12.dp)).background(Brush.linearGradient(listOf(item.accent.copy(alpha = 0.24f), Color(0xFF111722)))), contentAlignment = Alignment.Center) {
                InstrumentMiniature(item, Modifier.fillMaxSize())
                Canvas(Modifier.fillMaxSize()) {
                    drawCircle(item.accent.copy(alpha = if (selected) 0.25f else 0.12f), size.minDimension * 0.43f, style = Stroke(1.2.dp.toPx()))
                }
            }
            Spacer(Modifier.height(9.dp))
            Text(item.name, color = InstrumentText, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(item.family.label, color = item.accent, fontSize = 10.sp)
        }
    }
}

@Composable
private fun InstrumentMiniature(item: LuoInstrument, modifier: Modifier = Modifier) {
    Canvas(modifier) {
        val w = size.width
        val h = size.height
        val ink = item.accent
        val line = 2.5.dp.toPx()
        when (item.id) {
            "grand-piano" -> {
                val body = Path().apply { moveTo(w*.18f,h*.64f); lineTo(w*.35f,h*.3f); lineTo(w*.82f,h*.3f); lineTo(w*.72f,h*.7f); close() }
                drawPath(body, ink.copy(alpha=.24f)); drawPath(body, ink, style=Stroke(line))
                drawLine(ink, Offset(w*.35f,h*.3f), Offset(w*.35f,h*.72f), line)
                drawRoundRect(Color(0xFFE9EEF5), Offset(w*.27f,h*.62f), androidx.compose.ui.geometry.Size(w*.48f,h*.1f), androidx.compose.ui.geometry.CornerRadius(3.dp.toPx()))
            }
            "upright-piano" -> {
                drawRoundRect(ink.copy(alpha=.22f), Offset(w*.25f,h*.22f), androidx.compose.ui.geometry.Size(w*.5f,h*.55f), androidx.compose.ui.geometry.CornerRadius(6.dp.toPx()))
                drawRoundRect(ink, Offset(w*.25f,h*.22f), androidx.compose.ui.geometry.Size(w*.5f,h*.55f), androidx.compose.ui.geometry.CornerRadius(6.dp.toPx()), style=Stroke(line))
                drawRect(Color(0xFFE9EEF5), Offset(w*.3f,h*.59f), androidx.compose.ui.geometry.Size(w*.4f,h*.1f))
            }
            "electric-piano", "synthesizer", "drum-machine" -> {
                drawRoundRect(ink.copy(alpha=.2f), Offset(w*.16f,h*.36f), androidx.compose.ui.geometry.Size(w*.68f,h*.32f), androidx.compose.ui.geometry.CornerRadius(8.dp.toPx()))
                drawRoundRect(ink, Offset(w*.16f,h*.36f), androidx.compose.ui.geometry.Size(w*.68f,h*.32f), androidx.compose.ui.geometry.CornerRadius(8.dp.toPx()), style=Stroke(line))
                for (i in 0..7) drawLine(Color(0xFFEAF0F7), Offset(w*(.22f+i*.08f),h*.43f), Offset(w*(.22f+i*.08f),h*.63f), 1.3.dp.toPx())
            }
            "harpsichord" -> {
                val p=Path().apply { moveTo(w*.2f,h*.68f); lineTo(w*.28f,h*.3f); lineTo(w*.82f,h*.3f); lineTo(w*.72f,h*.68f); close() }
                drawPath(p,ink.copy(alpha=.22f)); drawPath(p,ink,style=Stroke(line))
                for(i in 0..7) drawLine(ink,Offset(w*(.3f+i*.055f),h*.53f),Offset(w*(.3f+i*.055f),h*.68f),1.dp.toPx())
            }
            "harp" -> {
                val p=Path().apply { moveTo(w*.3f,h*.78f); cubicTo(w*.12f,h*.45f,w*.34f,h*.18f,w*.78f,h*.2f); lineTo(w*.68f,h*.78f); close() }
                drawPath(p,ink.copy(alpha=.16f)); drawPath(p,ink,style=Stroke(line))
                for(i in 0..7) drawLine(ink.copy(alpha=.8f),Offset(w*(.34f+i*.045f),h*.25f),Offset(w*(.68f-i*.008f),h*.75f),1.dp.toPx())
            }
            "violin", "viola", "cello" -> {
                val p=Path().apply { moveTo(w*.5f,h*.18f); cubicTo(w*.22f,h*.3f,w*.28f,h*.45f,w*.4f,h*.5f); cubicTo(w*.2f,h*.7f,w*.4f,h*.86f,w*.5f,h*.74f); cubicTo(w*.6f,h*.86f,w*.8f,h*.7f,w*.6f,h*.5f); cubicTo(w*.72f,h*.45f,w*.78f,h*.3f,w*.5f,h*.18f) }
                drawPath(p,ink.copy(alpha=.22f)); drawPath(p,ink,style=Stroke(line))
                drawLine(ink,Offset(w*.5f,h*.08f),Offset(w*.5f,h*.9f),1.8.dp.toPx())
            }
            "flute", "ney", "clarinet", "saxophone", "trumpet" -> {
                val y=h*.5f
                drawLine(ink,Offset(w*.15f,y),Offset(w*.78f,y),line,cap=StrokeCap.Round)
                for(i in 0..5) drawCircle(ink,2.2.dp.toPx(),Offset(w*(.28f+i*.085f),y))
                if(item.id=="trumpet" || item.id=="saxophone") {
                    val bell=Path().apply { moveTo(w*.76f,y-.05f*h); cubicTo(w*.82f,y-.1f*h,w*.9f,y-.2f*h,w*.88f,y); cubicTo(w*.9f,y+.2f*h,w*.82f,y+.1f*h,w*.76f,y+.05f*h) }
                    drawPath(bell,ink.copy(alpha=.25f)); drawPath(bell,ink,style=Stroke(line))
                }
            }
            "drum-kit", "tabla", "darbuka" -> {
                val count=if(item.id=="drum-kit") 3 else 1
                for(i in 0 until count) {
                    val x=if(count==1) w*.5f else w*(.25f+i*.25f)
                    drawRoundRect(ink.copy(alpha=.2f),Offset(x-w*.1f,h*.38f),androidx.compose.ui.geometry.Size(w*.2f,h*.32f),androidx.compose.ui.geometry.CornerRadius(12.dp.toPx()))
                    drawOval(ink,Offset(x-w*.1f,h*.32f),androidx.compose.ui.geometry.Size(w*.2f,h*.12f),style=Stroke(line))
                }
            }
            "marimba", "kalimba" -> {
                val bars=if(item.id=="marimba") 7 else 5
                for(i in 0 until bars) {
                    val x=w*(.2f+i*.1f)
                    val height=h*(.28f+(i%3)*.08f)
                    drawRoundRect(ink.copy(alpha=.72f),Offset(x,h*.68f-height),androidx.compose.ui.geometry.Size(w*.065f,height),androidx.compose.ui.geometry.CornerRadius(3.dp.toPx()))
                }
            }
            else -> {
                val p=Path().apply { moveTo(w*.5f,h*.12f); cubicTo(w*.12f,h*.32f,w*.16f,h*.76f,w*.5f,h*.82f); cubicTo(w*.84f,h*.76f,w*.88f,h*.32f,w*.5f,h*.12f) }
                drawPath(p,ink.copy(alpha=.2f)); drawPath(p,ink,style=Stroke(line))
                for(i in 0..5) drawLine(Color(0xFFECE5D9),Offset(w*(.43f+i*.025f),h*.15f),Offset(w*(.43f+i*.025f),h*.82f),1.dp.toPx())
            }
        }
    }
}

@Composable
private fun LuoInstrumentStage(
    item: LuoInstrument,
    loaded: Boolean,
    activeNote: Int,
    onNote: (Int) -> Unit,
    octave: Int
) {
    val transition = rememberInfiniteTransition(label = "instrumentMotion")
    val pulse by transition.animateFloat(0.2f, 1f, infiniteRepeatable(tween(1250)), label = "stringPulse")
    Surface(
        color = Color(0xFF111923),
        shape = RoundedCornerShape(26.dp),
        border = androidx.compose.foundation.BorderStroke(1.dp, Brush.linearGradient(listOf(item.accent.copy(alpha = 0.65f), Color(0x223F5369), Color(0x667A8EA6))))
    ) {
        Column(Modifier.fillMaxWidth().padding(17.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(item.family.label.uppercase(), color = item.accent, fontSize = 9.sp, letterSpacing = 2.sp)
                    Text(item.name, color = InstrumentText, fontSize = 21.sp, fontWeight = FontWeight.Light)
                }
                Surface(color = item.accent.copy(alpha = 0.14f), shape = CircleShape) {
                    Text(item.range, color = item.accent, fontSize = 10.sp, modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp))
                }
            }
            Spacer(Modifier.height(12.dp))
            Canvas(Modifier.fillMaxWidth().height(174.dp)) {
                val w = size.width
                val h = size.height
                val center = Offset(w / 2f, h / 2f)
                val glow = item.accent.copy(alpha = 0.10f + pulse * 0.07f)
                drawCircle(glow, size.minDimension * 0.43f, center)
                when (item.tone) {
                    InstrumentTone.PIANO, InstrumentTone.SYNTH -> {
                        val body = Path().apply {
                            moveTo(w * 0.12f, h * 0.48f); cubicTo(w * 0.2f, h * 0.25f, w * 0.72f, h * 0.2f, w * 0.88f, h * 0.45f)
                            lineTo(w * 0.82f, h * 0.75f); lineTo(w * 0.18f, h * 0.75f); close()
                        }
                        drawPath(body, Color(0xFF293646), style = Stroke(2.dp.toPx()))
                        drawRoundRect(Color(0xFF080B10), Offset(w * 0.18f, h * 0.49f), androidx.compose.ui.geometry.Size(w * 0.64f, h * 0.25f), androidx.compose.ui.geometry.CornerRadius(8.dp.toPx()))
                        for (i in 0..13) {
                            val x = w * 0.2f + i * w * 0.6f / 14f
                            drawLine(Color(0xFFE6ECF4), Offset(x, h * 0.51f), Offset(x, h * 0.72f), 1.4.dp.toPx())
                        }
                        for (i in 0..9) {
                            val x = w * 0.23f + i * w * 0.6f / 10f
                            if (i % 7 !in listOf(2, 6)) drawRoundRect(Color(0xFF11151D), Offset(x, h * 0.50f), androidx.compose.ui.geometry.Size(w * 0.035f, h * 0.13f), androidx.compose.ui.geometry.CornerRadius(2.dp.toPx()))
                        }
                    }
                    InstrumentTone.PLUCK, InstrumentTone.BOW -> {
                        val body = Path().apply {
                            moveTo(w * 0.38f, h * 0.22f); cubicTo(w * 0.08f, h * 0.29f, w * 0.12f, h * 0.79f, w * 0.39f, h * 0.82f)
                            cubicTo(w * 0.51f, h * 0.84f, w * 0.54f, h * 0.68f, w * 0.55f, h * 0.55f)
                            cubicTo(w * 0.59f, h * 0.85f, w * 0.9f, h * 0.8f, w * 0.88f, h * 0.51f)
                            cubicTo(w * 0.87f, h * 0.24f, w * 0.62f, h * 0.15f, w * 0.38f, h * 0.22f)
                        }
                        drawPath(body, Color(0xFF4A342B), style = Stroke(2.4.dp.toPx()))
                        drawLine(item.accent.copy(alpha = 0.8f), Offset(w * 0.49f, h * 0.1f), Offset(w * 0.49f, h * 0.9f), 4.dp.toPx(), cap = StrokeCap.Round)
                        for (i in 0..5) {
                            val x = w * (0.43f + i * 0.022f)
                            drawLine(Color(0xFFE8DCC8).copy(alpha = 0.55f + pulse * 0.35f), Offset(x, h * 0.15f), Offset(x, h * 0.86f), 1.dp.toPx())
                        }
                        drawCircle(item.accent.copy(alpha = 0.7f), 5.dp.toPx(), Offset(w * 0.49f, h * 0.55f))
                    }
                    InstrumentTone.FLUTE, InstrumentTone.REED, InstrumentTone.BRASS -> {
                        drawRoundRect(Color(0xFFB9A77E), Offset(w * 0.14f, h * 0.43f), androidx.compose.ui.geometry.Size(w * 0.72f, h * 0.15f), androidx.compose.ui.geometry.CornerRadius(20.dp.toPx()))
                        for (i in 0..6) {
                            val x = w * (0.25f + i * 0.085f)
                            drawCircle(Color(0xFF111923), 5.dp.toPx(), Offset(x, h * 0.49f))
                            drawCircle(item.accent.copy(alpha = pulse * 0.55f), 2.dp.toPx(), Offset(x, h * 0.49f))
                        }
                        drawLine(item.accent.copy(alpha = 0.7f), Offset(w * 0.14f, h * 0.64f), Offset(w * 0.86f, h * 0.64f), 1.dp.toPx())
                    }
                    InstrumentTone.DRUM -> {
                        for (i in 0..2) {
                            val x = w * (0.28f + i * 0.22f)
                            drawRoundRect(Color(0xFF694C3A), Offset(x - w * 0.09f, h * 0.36f), androidx.compose.ui.geometry.Size(w * 0.18f, h * 0.32f), androidx.compose.ui.geometry.CornerRadius(18.dp.toPx()))
                            drawOval(Color(0xFFE7D7BE), Offset(x - w * 0.09f, h * 0.32f), androidx.compose.ui.geometry.Size(w * 0.18f, h * 0.1f), style = Stroke(2.dp.toPx()))
                            drawOval(item.accent.copy(alpha = 0.2f + pulse * 0.15f), Offset(x - w * 0.09f, h * 0.32f), androidx.compose.ui.geometry.Size(w * 0.18f, h * 0.1f))
                        }
                    }
                }
            }
            Text(item.description, color = InstrumentMuted, fontSize = 12.sp, lineHeight = 17.sp)
            if (!loaded) {
                Spacer(Modifier.height(8.dp))
                LinearProgressIndicator(Modifier.fillMaxWidth(), color = item.accent, trackColor = Color(0x223F5369))
            }
        }
    }
}

@Composable
private fun PianoKeyboard(octave: Int, activeNote: Int, onNote: (Int) -> Unit) {
    val whiteNotes = listOf(0, 2, 4, 5, 7, 9, 11, 12, 14, 16, 17, 19, 21, 23)
    val blackNotes = listOf(1, 3, 6, 8, 10, 13, 15, 18, 20, 22)
    BoxWithConstraints(
        Modifier.fillMaxWidth().height(154.dp).clip(RoundedCornerShape(14.dp))
            .background(Color(0xFF080B10)).padding(4.dp)
    ) {
        val keyWidth = (maxWidth - 13.dp) / whiteNotes.size
        Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(1.dp)) {
            whiteNotes.forEach { semitone ->
                val note = (octave + 1) * 12 + semitone
                Box(
                    Modifier.weight(1f).fillMaxHeight()
                        .clip(RoundedCornerShape(bottomStart = 5.dp, bottomEnd = 5.dp))
                        .offset(y = if (activeNote == note) 4.dp else 0.dp)
                        .background(if (activeNote == note) InstrumentBlue else Color(0xFFE8EDF4))
                        .clickable { onNote(note) },
                    contentAlignment = Alignment.BottomCenter
                ) {
                    Text(if (semitone % 12 == 0) "C" else "", color = Color(0xFF263243), fontSize = 9.sp, modifier = Modifier.padding(bottom = 7.dp))
                }
            }
        }
        blackNotes.forEach { semitone ->
            val note = (octave + 1) * 12 + semitone
            val whiteIndex = when (semitone) {
                1 -> 0; 3 -> 1; 6 -> 3; 8 -> 4; 10 -> 5
                13 -> 7; 15 -> 8; 18 -> 10; 20 -> 11; else -> 12
            }
            Box(
                Modifier.align(Alignment.TopStart)
                    .offset(x = keyWidth * (whiteIndex + 0.68f), y = if (activeNote == note) 3.dp else 0.dp)
                    .width(keyWidth * 0.62f).height(maxHeight * 0.62f)
                    .clip(RoundedCornerShape(bottomStart = 5.dp, bottomEnd = 5.dp))
                    .background(if (activeNote == note) InstrumentBlue else Color(0xFF202A38))
                    .border(1.dp, Color(0xFF5B6B80), RoundedCornerShape(bottomStart = 5.dp, bottomEnd = 5.dp))
                    .clickable { onNote(note) }
            )
        }
    }
}

private fun instrumentStringNotes(item: LuoInstrument): List<Int> = when (item.id) {
    "acoustic-guitar", "electric-guitar" -> listOf(40, 45, 50, 55, 59, 64)
    "bass-guitar" -> listOf(28, 33, 38, 43, 47, 52)
    "violin" -> listOf(55, 62, 69, 76)
    "viola" -> listOf(48, 55, 62, 69)
    "cello" -> listOf(36, 43, 50, 57)
    "harp" -> listOf(48, 52, 55, 60, 64, 67)
    "oud" -> listOf(45, 50, 55, 60, 64, 69)
    "sitar" -> listOf(38, 45, 50, 55, 59, 62)
    else -> listOf(52, 54, 56, 58, 60, 62)
}

private fun instrumentNoteName(midi: Int): String {
    val names = listOf("C", "C♯", "D", "D♯", "E", "F", "F♯", "G", "G♯", "A", "A♯", "B")
    return names[Math.floorMod(midi, 12)] + (midi / 12 - 1)
}

@Composable
private fun StringPlaySurface(item: LuoInstrument, activeNote: Int, onNote: (Int) -> Unit) {
    val motion = rememberInfiniteTransition(label = "stringVibration")
    val wave by motion.animateFloat(0f, (2.0 * PI).toFloat(), infiniteRepeatable(tween(360)), label = "stringWave")
    val notes = remember(item.id) { instrumentStringNotes(item) }
    Column(verticalArrangement = Arrangement.spacedBy(7.dp)) {
        Text(if (item.tone == InstrumentTone.BOW) "TOUCH A STRING TO PLAY" else "PLUCK A STRING", color = InstrumentMuted, fontSize = 9.sp, letterSpacing = 1.5.sp)
        notes.forEachIndexed { index, note ->
            Box(Modifier.fillMaxWidth().height(36.dp).clip(RoundedCornerShape(10.dp))
                .background(Color(0xFF171F2B))
                .pointerInput(note) {
                    detectDragGestures(onDragStart = { onNote(note) }, onDrag = { change, _ -> change.consume() })
                }
                .clickable { onNote(note) }, contentAlignment = Alignment.Center) {
                Canvas(Modifier.fillMaxSize()) {
                    val y = size.height / 2f
                    val vibrating = activeNote == note
                    val path = Path().apply {
                        moveTo(14f, y)
                        for (step in 1..32) {
                            val x = 14f + (size.width - 28f) * step / 32f
                            val displacement = if (vibrating) sin(wave + step * 0.72f) * 4.2.dp.toPx() else 0f
                            lineTo(x, y + displacement)
                        }
                    }
                    drawPath(path, item.accent.copy(alpha = if (vibrating) 1f else 0.48f),
                        style = Stroke(width = if (vibrating) 2.6.dp.toPx() else 1.3.dp.toPx(), cap = StrokeCap.Round))
                    if (vibrating) drawCircle(item.accent.copy(alpha = 0.75f), 5.dp.toPx(), Offset(size.width * 0.52f, y))
                }
                Text("STRING ${index + 1}  ·  ${instrumentNoteName(note)}", color = InstrumentMuted, fontSize = 8.sp, modifier = Modifier.align(Alignment.CenterStart).padding(start = 16.dp))
            }
        }
        Text("Each string follows the instrument's tuning. Drag or tap to play.", color = InstrumentMuted, fontSize = 10.sp)
    }
}

@Composable
private fun WindPlaySurface(item: LuoInstrument, activeNote: Int, onNote: (Int) -> Unit) {
    val firstNote = when (item.id) {
        "clarinet" -> 64
        "saxophone", "trumpet" -> 58
        else -> 72
    }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("FINGER THE NOTES", color = InstrumentMuted, fontSize = 9.sp, letterSpacing = 1.5.sp)
        for (row in 0..1) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                for (column in 0..3) {
                    val index = row * 4 + column
                    val note = firstNote + index
                    Surface(
                        onClick = { onNote(note) },
                        modifier = Modifier.weight(1f).height(66.dp),
                        shape = RoundedCornerShape(16.dp),
                        color = if (activeNote == note) item.accent.copy(alpha = 0.24f) else InstrumentPanel,
                        border = androidx.compose.foundation.BorderStroke(1.dp, item.accent.copy(alpha = if (activeNote == note) 0.85f else 0.35f))
                    ) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                            Box(Modifier.size(17.dp).clip(CircleShape).background(if (activeNote == note) item.accent else Color(0xFF070B11))
                                .border(1.dp, item.accent.copy(alpha = 0.7f), CircleShape))
                            Spacer(Modifier.height(5.dp))
                            Text(instrumentNoteName(note), color = InstrumentText, fontSize = 9.sp)
                        }
                    }
                }
            }
        }
        Text("Tap a fingering pad to play a note in this instrument's register.", color = InstrumentMuted, fontSize = 10.sp)
    }
}

@Composable
private fun MalletPlaySurface(item: LuoInstrument, activeNote: Int, onNote: (Int) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(if (item.id == "kalimba") "PLAY THE TINES" else "PLAY THE BARS", color = InstrumentMuted, fontSize = 9.sp, letterSpacing = 1.5.sp)
        Row(Modifier.fillMaxWidth().height(116.dp), horizontalArrangement = Arrangement.spacedBy(5.dp), verticalAlignment = Alignment.Bottom) {
            (0..7).forEach { index ->
                val note = 60 + index * 2
                Surface(
                    onClick = { onNote(note) },
                    modifier = Modifier.weight(1f).fillMaxHeight(if (index % 3 == 1) 0.76f else 1f),
                    shape = RoundedCornerShape(8.dp),
                    color = if (activeNote == note) item.accent else Color(0xFF283647),
                    border = androidx.compose.foundation.BorderStroke(1.dp, item.accent.copy(alpha = 0.55f))
                ) {
                    Box(contentAlignment = Alignment.BottomCenter) {
                        Text(instrumentNoteName(note), color = InstrumentText, fontSize = 8.sp, modifier = Modifier.padding(bottom = 7.dp))
                    }
                }
            }
        }
    }
}


@Composable
private fun DrumPadGrid(item: LuoInstrument, onHit: (Int) -> Unit) {
    val pads = when (item.id) {
        "tabla" -> listOf("NA", "TIN", "GE", "KE")
        "darbuka" -> listOf("HIT 1", "HIT 2", "HIT 3", "HIT 4", "HIT 5")
        "drum-machine" -> listOf("KICK", "CLAP", "CLOSED HAT", "OPEN HAT")
        else -> listOf("KICK", "SNARE", "HI-HAT", "TOM")
    }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("TAP TO PLAY", color = InstrumentMuted, fontSize = 9.sp, letterSpacing = 1.5.sp)
        val rowCount = (pads.size + 1) / 2
        for (row in 0 until rowCount) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                for (col in 0..1) {
                    val index = row * 2 + col
                    if (index < pads.size) {
                        Surface(
                            onClick = { onHit(48 + index * 3) },
                            modifier = Modifier.weight(1f).height(82.dp),
                            color = InstrumentPanel,
                            shape = RoundedCornerShape(18.dp),
                            border = androidx.compose.foundation.BorderStroke(1.dp, item.accent.copy(alpha = 0.38f))
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Canvas(Modifier.fillMaxSize()) {
                                    drawCircle(item.accent.copy(alpha = 0.08f), size.minDimension * 0.44f)
                                    drawCircle(item.accent.copy(alpha = 0.42f), size.minDimension * 0.27f, style = Stroke(1.2.dp.toPx()))
                                }
                                Text(pads[index], color = InstrumentText, fontSize = 11.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.sp)
                            }
                        }
                    } else {
                        Spacer(Modifier.weight(1f).height(82.dp))
                    }
                }
            }
        }
    }
}

private class LuoInstrumentAudio(private val context: Context) {
    private data class SoundVariant(val id: Int, val rate: Float)

    private val cache = context.cacheDir.resolve("luo-instruments").apply { mkdirs() }
    private var pool: SoundPool? = null
    private val soundIds = mutableMapOf<Int, List<SoundVariant>>()
    private val roundRobinIndexes = mutableMapOf<Int, Int>()
    private val sampleOwners = mutableMapOf<Int, MutableSet<Int>>()
    private val readySamples = mutableSetOf<Int>()
    private val completedSamples = mutableSetOf<Int>()
    private val loadedAssets = mutableMapOf<String, Int>()
    private var metronomeSoundId = 0
    private var metronomeReady = false

    @Synchronized
    fun prepare(instrument: LuoInstrument, reverb: Float, chorus: Float, brightness: Float) {
        releasePool()
        val builder = SoundPool.Builder().setMaxStreams(24).setAudioAttributes(
            AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_GAME).setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build()
        )
        val next = builder.build()
        pool = next
        next.setOnLoadCompleteListener { _, sampleId, status ->
            synchronized(this) {
                if (pool === next && status == 0) {
                    when {
                        sampleOwners.containsKey(sampleId) -> readySamples.add(sampleId)
                        sampleId == metronomeSoundId && metronomeSoundId != 0 -> metronomeReady = true
                        else -> completedSamples.add(sampleId)
                    }
                }
            }
        }
        val factoryPack = when (instrument.id) {
            "grand-piano" -> "meta-piano"
            "acoustic-guitar" -> "meta-nylon-guitar"
            "electric-guitar" -> "meta-steel-guitar"
            "marimba" -> "vcsl-marimba"
            "darbuka" -> "vcsl-darbuka"
            else -> null
        }
        val sampleBank = factoryPack?.let { packId ->
            runCatching {
                context.assets.open("luo-instruments/$packId/map.sfz").bufferedReader().use {
                    LuoSfzSampleBank(LuoSfzParser.parse(it.readText()))
                }
            }.getOrNull()
        }
        for (note in 21..108) {
            val regions = if (instrument.id == "darbuka") {
                sampleBank?.regionsFor(note, 96).orEmpty()
            } else {
                listOfNotNull(sampleBank?.regionFor(note, 96))
            }
            val sampledVariants = regions.mapNotNull { region ->
                val relativeSample = LuoSfzParser.resolveAssetPath(region.sample, region.defaultPath)
                val assetPath = if (factoryPack != null && relativeSample != null) {
                    "luo-instruments/$factoryPack/$relativeSample"
                } else null
                val id = if (assetPath != null) {
                    loadedAssets[assetPath] ?: runCatching {
                        if (assetPath.endsWith(".wav", ignoreCase = true)) {
                            val cachedSample = cache.resolve(
                                "factory-${BuildConfig.VERSION_CODE}-${assetPath.replace('/', '_')}"
                            )
                            if (!cachedSample.isFile || cachedSample.length() == 0L) {
                                val temporary = cache.resolve(cachedSample.name + ".tmp")
                                context.assets.open(assetPath).use { input ->
                                    temporary.outputStream().use { output -> input.copyTo(output) }
                                }
                                if (!temporary.renameTo(cachedSample)) {
                                    temporary.copyTo(cachedSample, overwrite = true)
                                    temporary.delete()
                                }
                            }
                            next.load(cachedSample.absolutePath, 1)
                        } else {
                            context.assets.openFd(assetPath).use { descriptor -> next.load(descriptor, 1) }
                        }
                    }.getOrNull()?.takeIf { it != 0 }?.also { loadedAssets[assetPath] = it }
                } else null
                id?.let { SoundVariant(it, sampleBank?.playbackRate(note, region) ?: 1f) }
            }
            val variants = if (sampledVariants.isNotEmpty()) {
                sampledVariants
            } else {
                val file = cache.resolve("${instrument.id}-$note.wav")
                writeWave(file, synthesize(note, instrument, reverb, chorus, brightness))
                val id = loadedAssets[file.absolutePath] ?: next.load(file.absolutePath, 1).also {
                    if (it != 0) loadedAssets[file.absolutePath] = it
                }
                listOf(SoundVariant(id, 1f))
            }
            soundIds[note] = variants
            variants.forEach { variant ->
                sampleOwners.getOrPut(variant.id) { mutableSetOf() }.add(note)
                if (completedSamples.remove(variant.id)) readySamples.add(variant.id)
            }
        }
        val clickFile = cache.resolve("metronome-click.wav")
        if (!clickFile.exists()) writeWave(clickFile, synthesizeMetronomeClick())
        metronomeSoundId = next.load(clickFile.absolutePath, 1)
        if (completedSamples.remove(metronomeSoundId)) metronomeReady = true
    }

    @Synchronized
    fun readyCount(): Int = soundIds.count { (_, variants) -> variants.any { it.id in readySamples } }

    @Synchronized
    fun play(note: Int, volume: Float) {
        val safe = note.coerceIn(21, 108)
        val readyVariants = soundIds[safe].orEmpty().filter { it.id in readySamples }
        if (readyVariants.isEmpty()) return
        val index = roundRobinIndexes[safe] ?: 0
        val variant = readyVariants[index % readyVariants.size]
        roundRobinIndexes[safe] = index + 1
        val level = volume.coerceIn(0f, 1f)
        pool?.play(variant.id, level, level, 1, 0, variant.rate)
    }

    @Synchronized
    fun playMetronome(volume: Float) {
        if (metronomeReady && metronomeSoundId != 0) {
            val level = volume.coerceIn(0f, 1f)
            pool?.play(metronomeSoundId, level, level, 2, 0, 1f)
        }
    }

    @Synchronized
    fun release() = releasePool()

    private fun releasePool() {
        pool?.release()
        pool = null
        soundIds.clear()
        roundRobinIndexes.clear()
        sampleOwners.clear()
        readySamples.clear()
        completedSamples.clear()
        loadedAssets.clear()
        metronomeSoundId = 0
        metronomeReady = false
    }

    private fun synthesizeMetronomeClick(): ShortArray {
        val rate = 22050
        val count = (rate * 0.055).toInt()
        return ShortArray(count) { index ->
            val time = index.toDouble() / rate
            val envelope = kotlin.math.exp(-time * 88.0)
            val click = sin(2.0 * PI * 2100.0 * time) * 0.72 + sin(2.0 * PI * 3200.0 * time) * 0.28
            (click * envelope * 0.72 * Short.MAX_VALUE).toInt().toShort()
        }
    }

    private fun synthesize(midi: Int, instrument: LuoInstrument, reverb: Float, chorus: Float, brightness: Float): ShortArray {
        val tone = instrument.tone
        val rate = 22050
        val count = (rate * 0.95).toInt()
        val fundamental = 440.0 * 2.0.pow((midi - 69) / 12.0)
        val partials = when (instrument.id) {
            "electric-piano" -> doubleArrayOf(1.0, 0.28, 0.62, 0.24, 0.08)
            "harpsichord" -> doubleArrayOf(1.0, 0.82, 0.58, 0.34, 0.18)
            "acoustic-guitar" -> doubleArrayOf(1.0, 0.62, 0.31, 0.16, 0.08)
            "electric-guitar" -> doubleArrayOf(1.0, 0.9, 0.72, 0.48, 0.32)
            "bass-guitar" -> doubleArrayOf(1.0, 0.36, 0.12, 0.04)
            "violin" -> doubleArrayOf(0.9, 0.72, 0.52, 0.36, 0.24, 0.14)
            "cello" -> doubleArrayOf(1.0, 0.55, 0.32, 0.2, 0.12)
            "oud" -> doubleArrayOf(1.0, 0.76, 0.4, 0.2, 0.11)
            "sitar" -> doubleArrayOf(1.0, 0.84, 0.68, 0.42, 0.26, 0.16)
            "ney" -> doubleArrayOf(1.0, 0.09, 0.025, 0.008)
            "saxophone" -> doubleArrayOf(1.0, 0.68, 0.48, 0.3, 0.2)
            "trumpet" -> doubleArrayOf(0.85, 0.82, 0.7, 0.54, 0.4, 0.26)
            "tabla", "darbuka", "drum-kit", "drum-machine" -> doubleArrayOf(1.0, 0.3, 0.12, 0.05)
            "kalimba" -> doubleArrayOf(1.0, 0.2, 0.56, 0.18, 0.04)
            "marimba" -> doubleArrayOf(1.0, 0.42, 0.2, 0.08)
            else -> when (tone) {
            InstrumentTone.PIANO -> doubleArrayOf(1.0, 0.48, 0.22, 0.11, 0.055)
            InstrumentTone.PLUCK -> doubleArrayOf(1.0, 0.72, 0.42, 0.25, 0.12, 0.06)
            InstrumentTone.BOW -> doubleArrayOf(0.9, 0.65, 0.42, 0.28, 0.16, 0.1)
            InstrumentTone.FLUTE -> doubleArrayOf(1.0, 0.12, 0.035, 0.01)
            InstrumentTone.REED -> doubleArrayOf(1.0, 0.55, 0.32, 0.2, 0.12)
            InstrumentTone.BRASS -> doubleArrayOf(0.85, 0.75, 0.62, 0.45, 0.3, 0.18)
            InstrumentTone.DRUM -> doubleArrayOf(1.0, 0.35, 0.15, 0.08)
            InstrumentTone.SYNTH -> doubleArrayOf(1.0, 0.7, 0.5, 0.35, 0.25, 0.18, 0.1)
            }
        }
        val dry = ShortArray(count) { i ->
            val t = i.toDouble() / rate
            val attack = (t / if (tone == InstrumentTone.BOW || tone == InstrumentTone.FLUTE) 0.12 else 0.008).coerceIn(0.0, 1.0)
            val decay = when (tone) {
                InstrumentTone.PIANO -> kotlin.math.exp(-t * 2.3)
                InstrumentTone.PLUCK -> kotlin.math.exp(-t * 3.0)
                InstrumentTone.DRUM -> kotlin.math.exp(-t * 7.0)
                InstrumentTone.BOW, InstrumentTone.FLUTE, InstrumentTone.REED, InstrumentTone.BRASS -> (1.0 - t * 0.22).coerceAtLeast(0.0)
                InstrumentTone.SYNTH -> kotlin.math.exp(-t * 1.2)
            }
            var sample = 0.0
            partials.forEachIndexed { harmonic, gain ->
                sample += sin(2.0 * PI * fundamental * (harmonic + 1) * t) * gain
            }
            val vibrato = if (tone == InstrumentTone.BOW || tone == InstrumentTone.REED) 1.0 + 0.003 * sin(2.0 * PI * 5.2 * t) else 1.0
            val noise = if (tone == InstrumentTone.DRUM) sin(2.0 * PI * (fundamental * 3.71 + 913.0) * t) * 0.24 else 0.0
            val value = (sample / partials.sum() * attack * decay * vibrato + noise * decay) * 0.68
            (value.coerceIn(-1.0, 1.0) * Short.MAX_VALUE).toInt().toShort()
        }
        return applySoundShaping(dry, reverb, chorus, brightness, rate)
    }

    private fun applySoundShaping(
        input: ShortArray,
        reverb: Float,
        chorus: Float,
        brightness: Float,
        sampleRate: Int
    ): ShortArray {
        val reverbA = (sampleRate * 0.037).toInt()
        val reverbB = (sampleRate * 0.061).toInt()
        val reverbC = (sampleRate * 0.089).toInt()
        var lowPass = 0.0
        val cutoff = 650.0 + brightness.coerceIn(0f, 1f) * 11_500.0
        val lowPassAlpha = 1.0 - kotlin.math.exp(-2.0 * PI * cutoff / sampleRate)
        return ShortArray(input.size) { i ->
            val drySample = input[i].toDouble() / Short.MAX_VALUE
            lowPass += lowPassAlpha * (drySample - lowPass)
            val equalized = lowPass + (drySample - lowPass) * (0.25 + brightness.coerceIn(0f, 1f) * 1.5)
            val phase = 2.0 * PI * 0.23 * i / sampleRate
            val chorusDelay = (sampleRate * (0.017 + 0.004 * sin(phase))).toInt().coerceAtLeast(1)
            val chorusTap = if (i > chorusDelay) input[i - chorusDelay].toDouble() / Short.MAX_VALUE else 0.0
            val tapA = if (i > reverbA) input[i - reverbA].toDouble() / Short.MAX_VALUE else 0.0
            val tapB = if (i > reverbB) input[i - reverbB].toDouble() / Short.MAX_VALUE else 0.0
            val tapC = if (i > reverbC) input[i - reverbC].toDouble() / Short.MAX_VALUE else 0.0
            val wetReverb = tapA * 0.48 + tapB * 0.32 + tapC * 0.20
            val shaped = equalized * 0.88 + chorusTap * chorus.coerceIn(0f, 1f) * 0.28 +
                wetReverb * reverb.coerceIn(0f, 1f) * 0.42
            (shaped.coerceIn(-1.0, 1.0) * Short.MAX_VALUE).toInt().toShort()
        }
    }

    private fun writeWave(file: java.io.File, samples: ShortArray) {
        java.io.DataOutputStream(java.io.BufferedOutputStream(file.outputStream())).use { out ->
            val dataSize = samples.size * 2
            fun ascii(s: String) = s.forEach { out.writeByte(it.code) }
            fun le16(v: Int) { out.writeByte(v and 255); out.writeByte((v shr 8) and 255) }
            fun le32(v: Int) { le16(v and 65535); le16(v ushr 16) }
            ascii("RIFF"); le32(36 + dataSize); ascii("WAVE"); ascii("fmt "); le32(16)
            le16(1); le16(1); le32(22050); le32(44100); le16(2); le16(16)
            ascii("data"); le32(dataSize)
            samples.forEach { le16(it.toInt() and 65535) }
        }
    }

    private fun Double.pow(power: Double): Double = kotlin.math.exp(kotlin.math.ln(this) * power)
}
