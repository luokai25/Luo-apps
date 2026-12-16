package com.luo.apps

import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.media.SoundPool
import java.util.zip.GZIPInputStream
import java.util.concurrent.Executors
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
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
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
    KEYS("Piano", Color(0xFF8CBFFF)),
    STRINGS("Guitar", Color(0xFFD6A6FF))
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
    LuoInstrument("acoustic-guitar", "Acoustic Guitar", InstrumentFamily.STRINGS, "Resonant nylon-string character with a natural pluck.", InstrumentTone.PLUCK, "E2 – E5", Color(0xFFE6B58B), "GUITAR")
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
    var selected by remember { mutableStateOf(luoInstruments.first()) }
    var octave by remember { mutableIntStateOf(4) }
    var volume by remember { mutableFloatStateOf(.82f) }
    var reverb by remember { mutableFloatStateOf(.18f) }
    var chorus by remember { mutableFloatStateOf(.12f) }
    var brightness by remember { mutableFloatStateOf(.55f) }
    var appliedReverb by remember { mutableFloatStateOf(.18f) }
    var appliedChorus by remember { mutableFloatStateOf(.12f) }
    var appliedBrightness by remember { mutableFloatStateOf(.55f) }
    var metronome by remember { mutableStateOf(false) }
    var bpm by remember { mutableIntStateOf(96) }
    var controls by remember { mutableStateOf(false) }
    var loaded by remember { mutableStateOf(false) }
    var active by remember { mutableIntStateOf(-1) }
    var generation by remember { mutableIntStateOf(0) }
    var recording by remember { mutableStateOf(false) }
    var startedAt by remember { mutableLongStateOf(0L) }
    val notes = remember { mutableStateListOf<LuoMidiNote>() }
    val audio = remember { LuoInstrumentAudio(context.applicationContext) }
    val palette = instrumentRoomPalette(selected.id)

    DisposableEffect(Unit) { onDispose { audio.release() } }
    LaunchedEffect(selected.id, appliedReverb, appliedChorus, appliedBrightness) {
        loaded = false
        withContext(Dispatchers.IO) { audio.prepare(selected, appliedReverb, appliedChorus, appliedBrightness) }
        kotlinx.coroutines.withTimeoutOrNull(8000L) { while (audio.readyCount() == 0) kotlinx.coroutines.delay(40) }
        loaded = audio.readyCount() > 0
    }
    LaunchedEffect(metronome, bpm, selected.id, volume) {
        var nextBeatAt = SystemClock.elapsedRealtime()
        while (metronome) {
            audio.playMetronome(volume)
            nextBeatAt += 60_000L / bpm.coerceIn(40, 220)
            val remaining = nextBeatAt - SystemClock.elapsedRealtime()
            kotlinx.coroutines.delay(remaining.coerceAtLeast(1L))
        }
    }
    val heldNoteStarts = remember { mutableMapOf<Int, Pair<Long, Int>>() }
    fun play(note: Int, channel: Int = 1) {
        audio.play(note, volume, channel = channel)
        if (recording) notes.add(LuoMidiNote(note.coerceIn(0,127), (SystemClock.elapsedRealtime()-startedAt).coerceAtLeast(0L), 240L))
        active = note
        val token = ++generation
        scope.launch { kotlinx.coroutines.delay(180); if (generation == token) active = -1 }
    }
    fun pressPianoKey(note: Int, rawPressure: Float) {
        val pressure = rawPressure.takeIf { it.isFinite() && it > 0f }?.coerceIn(0.15f, 1f) ?: 0.72f
        val velocity = (40f + pressure * 87f).toInt().coerceIn(1, 127)
        audio.play(note, volume * (0.42f + pressure * 0.58f), velocity)
        if (recording) heldNoteStarts[note] = SystemClock.elapsedRealtime() to velocity
        active = note
        ++generation
    }
    fun releasePianoKey(note: Int) {
        val held = heldNoteStarts.remove(note)
        if (held != null) {
            val now = SystemClock.elapsedRealtime()
            notes.add(LuoMidiNote(
                note.coerceIn(0,127),
                (held.first - startedAt).coerceAtLeast(0L),
                (now - held.first).coerceAtLeast(1L),
                held.second
            ))
        }
        if (active == note) active = -1
    }
    fun finishHeldPianoNotes() {
        val now = SystemClock.elapsedRealtime()
        heldNoteStarts.toMap().forEach { (note, held) ->
            notes.add(LuoMidiNote(
                note.coerceIn(0,127),
                (held.first - startedAt).coerceAtLeast(0L),
                (now - held.first).coerceAtLeast(1L),
                held.second
            ))
        }
        heldNoteStarts.clear()
    }

    Column(Modifier.fillMaxSize().background(Color(0xFF090909)).windowInsetsPadding(WindowInsets.safeDrawing).verticalScroll(rememberScrollState()).padding(horizontal=13.dp, vertical=7.dp)) {
        Row(verticalAlignment=Alignment.CenterVertically) {
            IconButton(onClick=onClose,modifier=Modifier.size(40.dp)) { Icon(Icons.Rounded.ArrowBack,"Back",tint=Color(0xFFE8DDC9)) }
            Column(Modifier.weight(1f)) {
                Text("LUO INSTRUMENTS",color=Color(0xFFB9A477),fontSize=9.sp,fontWeight=FontWeight.Bold,letterSpacing=2.sp)
                Text(selected.name,color=Color(0xFFF0E8DA),fontSize=18.sp,fontWeight=FontWeight.SemiBold,maxLines=1)
            }
            Surface(onClick={controls=!controls},color=if(controls) Color(0xFF5A4228) else Color(0xFF211F1B),shape=CircleShape,border=androidx.compose.foundation.BorderStroke(1.dp,Color(0xFF65543A))) {
                Box(Modifier.size(36.dp),contentAlignment=Alignment.Center) { Icon(Icons.Rounded.Tune,"Controls",tint=Color(0xFFE4D5B9)) }
            }
        }
        Spacer(Modifier.height(8.dp))
        LazyRow(horizontalArrangement=Arrangement.spacedBy(7.dp),contentPadding=PaddingValues(end=4.dp),modifier=Modifier.height(59.dp)) {
            items(luoInstruments,key={it.id}) { item -> InstrumentRoomSelector(item,selected.id==item.id) { selected=item } }
        }
        Spacer(Modifier.height(8.dp))
        InstrumentHero(selected,loaded,active,palette)
        Spacer(Modifier.height(10.dp))
        when {
            selected.id == "grand-piano" -> {
                PianoKeyboard(octave,active,::pressPianoKey,::releasePianoKey)
                Row(verticalAlignment=Alignment.CenterVertically) {
                    Text("OCTAVE",color=Color(0xFF9B8E78),fontSize=9.sp,letterSpacing=1.2.sp,modifier=Modifier.weight(1f))
                    TextButton(onClick={octave=(octave-1).coerceAtLeast(0)}) { Text("−",color=palette.trim) }
                    Text(instrumentNoteName(pianoKeyPitch(octave,0)),color=Color(0xFFE9DDC9),fontSize=11.sp)
                    TextButton(onClick={octave=(octave+1).coerceAtMost(6)}) { Text("+",color=palette.trim) }
                }
            }
            else -> RealStringBoard(selected,active,::play)
        }
        Spacer(Modifier.height(5.dp))
        Row(verticalAlignment=Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(if(recording) "● RECORDING" else "PERFORMANCE",color=if(recording) Color(0xFFE27661) else Color(0xFFAA9878),fontSize=8.sp,letterSpacing=1.3.sp)
                Text(if(loaded) "Instrument samples ready · "+selected.range else "Preparing instrument samples…",color=Color(0xFFBDB19E),fontSize=9.sp)
            }
            TextButton(onClick={
                if(recording) { finishHeldPianoNotes(); recording=false } else { heldNoteStarts.clear(); notes.clear(); startedAt=SystemClock.elapsedRealtime(); recording=true }
            }) { Text(if(recording) "STOP" else "● REC",color=Color(0xFFD8B77C),fontSize=9.sp) }
            TextButton(enabled=notes.isNotEmpty()&&!recording,onClick={
                runCatching {
                    val folder=context.cacheDir.resolve("instrument-exports").apply { mkdirs() }
                    val file=folder.resolve("Luo-"+selected.id+"-"+System.currentTimeMillis()+".mid")
                    file.writeBytes(LuoMidiEncoder.encode(notes.toList(),bpm))
                    val uri=FileProvider.getUriForFile(context,context.packageName+".provider",file)
                    val send=Intent(Intent.ACTION_SEND).apply { type="audio/midi"; putExtra(Intent.EXTRA_STREAM,uri); addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION) }
                    context.startActivity(Intent.createChooser(send,"Export MIDI performance"))
                }.onFailure { android.widget.Toast.makeText(context,"MIDI export failed: "+(it.message?:"unknown error"),android.widget.Toast.LENGTH_LONG).show() }
            }) { Text("MIDI",color=Color(0xFFD8B77C),fontSize=9.sp) }
        }
        if(controls) {
            Surface(color=Color(0xFF191815),shape=RoundedCornerShape(14.dp),border=androidx.compose.foundation.BorderStroke(1.dp,Color(0xFF574A35))) {
                Column(Modifier.fillMaxWidth().padding(horizontal=11.dp,vertical=7.dp)) {
                    listOf("MASTER" to volume,"REVERB" to reverb,"CHORUS" to chorus,"TONE" to brightness).forEach { pair ->
                        Row(verticalAlignment=Alignment.CenterVertically) {
                            Text(pair.first,color=Color(0xFFB9A98C),fontSize=8.sp,modifier=Modifier.width(57.dp))
                            Slider(value=pair.second,onValueChange={v->when(pair.first){"MASTER"->volume=v;"REVERB"->reverb=v;"CHORUS"->chorus=v;else->brightness=v}},modifier=Modifier.weight(1f))
                        }
                    }
                    Row(verticalAlignment=Alignment.CenterVertically) {
                        Text("METRONOME",color=Color(0xFFB9A98C),fontSize=8.sp,modifier=Modifier.weight(1f))
                        Switch(checked=metronome,onCheckedChange={metronome=it})
                        TextButton(onClick={bpm=(bpm-2).coerceAtLeast(40)}) { Text("−",color=palette.trim) }
                        Text(bpm.toString()+" BPM",color=Color(0xFFE8DDC9),fontSize=9.sp)
                        TextButton(onClick={bpm=(bpm+2).coerceAtMost(220)}) { Text("+",color=palette.trim) }
                    }
                    Button(onClick={appliedReverb=reverb;appliedChorus=chorus;appliedBrightness=brightness},
                        enabled=reverb!=appliedReverb||chorus!=appliedChorus||brightness!=appliedBrightness,
                        modifier=Modifier.fillMaxWidth(),colors=ButtonDefaults.buttonColors(containerColor=Color(0xFF654A2D))) {
                        Text("Apply sound settings",color=Color(0xFFF1E5D0))
                    }
                }
            }
        }
    }
}

private data class InstrumentRoomColors(val body:Color,val trim:Color,val dark:Color,val surface:Color)
private fun instrumentRoomPalette(id:String):InstrumentRoomColors = when(id) {
    "grand-piano","upright-piano","harpsichord" -> InstrumentRoomColors(Color(0xFF242220),Color(0xFFD6B87C),Color(0xFF080808),Color(0xFF302D28))
    "electric-piano","synthesizer","drum-machine" -> InstrumentRoomColors(Color(0xFF34312B),Color(0xFFBCA16B),Color(0xFF101111),Color(0xFF37332B))
    "acoustic-guitar","harp","marimba","kalimba" -> InstrumentRoomColors(Color(0xFF92552F),Color(0xFFE0BE84),Color(0xFF2B190F),Color(0xFF50301D))
    "electric-guitar","bass-guitar" -> InstrumentRoomColors(Color(0xFF3A302A),Color(0xFFD0B37B),Color(0xFF111012),Color(0xFF2D2722))
    "violin","viola","cello" -> InstrumentRoomColors(Color(0xFF87492D),Color(0xFFD9B77A),Color(0xFF29160F),Color(0xFF4C2B1A))
    "oud","sitar" -> InstrumentRoomColors(Color(0xFFA06438),Color(0xFFE8C68E),Color(0xFF2D1B10),Color(0xFF59351F))
    "darbuka","tabla","drum-kit" -> InstrumentRoomColors(Color(0xFF76513B),Color(0xFFD9C6A0),Color(0xFF211812),Color(0xFF493427))
    "flute","ney","clarinet","saxophone","trumpet" -> InstrumentRoomColors(Color(0xFF9B9A91),Color(0xFFE0C17D),Color(0xFF17191A),Color(0xFF393A36))
    else -> InstrumentRoomColors(Color(0xFF393631),Color(0xFFB9A06D),Color(0xFF101112),Color(0xFF2D2A25))
}

@Composable
private fun InstrumentRoomSelector(item:LuoInstrument,selected:Boolean,onClick:()->Unit) {
    val p=instrumentRoomPalette(item.id)
    Surface(onClick=onClick,color=if(selected)p.surface else Color(0xFF171716),shape=RoundedCornerShape(10.dp),
        border=androidx.compose.foundation.BorderStroke(1.dp,if(selected)p.trim else Color(0xFF38342E))) {
        Row(Modifier.widthIn(min=90.dp,max=126.dp).fillMaxHeight().padding(horizontal=8.dp,vertical=6.dp),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(6.dp)) {
            Canvas(Modifier.size(28.dp)) { drawCircle(p.body,size.minDimension*.48f);drawCircle(p.trim,size.minDimension*.48f,style=Stroke(1.dp.toPx()));drawCircle(p.dark,size.minDimension*.23f) }
            Column {
                Text(item.name,color=Color(0xFFE9E0D1),fontSize=9.sp,fontWeight=FontWeight.SemiBold,maxLines=1,overflow=TextOverflow.Ellipsis)
                Text(item.family.label.uppercase(),color=p.trim,fontSize=7.sp,letterSpacing=.7.sp)
            }
        }
    }
}

@Composable
private fun InstrumentHero(item:LuoInstrument,loaded:Boolean,active:Int,p:InstrumentRoomColors) {
    val motion=rememberInfiniteTransition(label="heroMotion")
    val glow by motion.animateFloat(.10f,.28f,infiniteRepeatable(tween(1500)),label="heroGlow")
    Surface(color=p.dark,shape=RoundedCornerShape(17.dp),border=androidx.compose.foundation.BorderStroke(1.dp,p.trim.copy(alpha=.75f))) {
        Column(Modifier.fillMaxWidth().padding(11.dp)) {
            Row(verticalAlignment=Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(item.family.label.uppercase(),color=p.trim,fontSize=8.sp,letterSpacing=1.7.sp)
                    Text(item.name,color=Color(0xFFF1E8D9),fontSize=18.sp,fontWeight=FontWeight.Light)
                    Text(item.description,color=Color(0xFFBEB3A1),fontSize=8.sp,maxLines=2,overflow=TextOverflow.Ellipsis)
                }
                Column(horizontalAlignment=Alignment.End) {
                    Text(if(loaded)"SAMPLES READY" else "LOADING",color=if(loaded)Color(0xFF9EC99F) else p.trim,fontSize=7.sp)
                    Text(item.range,color=Color(0xFFBDB09A),fontSize=8.sp)
                }
            }
            Canvas(Modifier.fillMaxWidth().height(104.dp)) {
                val w=size.width;val h=size.height;val trim=p.trim
                when(item.id) {
                    "grand-piano" -> {
                        when(item.id) {
                            "upright-piano" -> {
                                drawRoundRect(Brush.verticalGradient(listOf(Color(0xFF3D3933),Color(0xFF090909))),Offset(w*.22f,h*.10f),androidx.compose.ui.geometry.Size(w*.56f,h*.70f),androidx.compose.ui.geometry.CornerRadius(5.dp.toPx()))
                                drawRoundRect(trim,Offset(w*.22f,h*.10f),androidx.compose.ui.geometry.Size(w*.56f,h*.70f),androidx.compose.ui.geometry.CornerRadius(5.dp.toPx()),style=Stroke(1.3.dp.toPx()))
                                drawRoundRect(Color(0xFF080808),Offset(w*.28f,h*.45f),androidx.compose.ui.geometry.Size(w*.44f,h*.27f),androidx.compose.ui.geometry.CornerRadius(3.dp.toPx()))
                                for(i in 0..20) drawLine(Color(0xFFECE4D4),Offset(w*(.30f+i*.019f),h*.48f),Offset(w*(.30f+i*.019f),h*.70f),1.dp.toPx())
                                drawLine(trim,Offset(w*.29f,h*.27f),Offset(w*.71f,h*.27f),1.dp.toPx())
                                drawLine(Color(0xFF5B4934),Offset(w*.30f,h*.80f),Offset(w*.27f,h*.98f),3.dp.toPx())
                                drawLine(Color(0xFF5B4934),Offset(w*.70f,h*.80f),Offset(w*.73f,h*.98f),3.dp.toPx())
                            }
                            "electric-piano" -> {
                                drawRoundRect(Brush.verticalGradient(listOf(Color(0xFF45413A),Color(0xFF171615))),Offset(w*.09f,h*.28f),androidx.compose.ui.geometry.Size(w*.82f,h*.48f),androidx.compose.ui.geometry.CornerRadius(7.dp.toPx()))
                                drawRoundRect(trim,Offset(w*.09f,h*.28f),androidx.compose.ui.geometry.Size(w*.82f,h*.48f),androidx.compose.ui.geometry.CornerRadius(7.dp.toPx()),style=Stroke(1.2.dp.toPx()))
                                for(i in 0..25) drawLine(Color(0xFFECE4D4),Offset(w*(.14f+i*.027f),h*.43f),Offset(w*(.14f+i*.027f),h*.68f),1.dp.toPx())
                                for(i in 0..5) drawCircle(trim,3.dp.toPx(),Offset(w*(.20f+i*.105f),h*.35f))
                                drawRoundRect(Color(0xFF111211),Offset(w*.15f,h*.75f),androidx.compose.ui.geometry.Size(w*.70f,h*.06f),androidx.compose.ui.geometry.CornerRadius(3.dp.toPx()))
                            }
                            "harpsichord" -> {
                                val case=Path().apply{moveTo(w*.12f,h*.63f);lineTo(w*.25f,h*.20f);lineTo(w*.88f,h*.28f);lineTo(w*.78f,h*.68f);close()}
                                drawPath(case,Brush.verticalGradient(listOf(Color(0xFF9C633A),Color(0xFF3B2114))))
                                drawPath(case,trim,style=Stroke(1.5.dp.toPx()))
                                drawLine(trim,Offset(w*.24f,h*.19f),Offset(w*.78f,h*.12f),2.dp.toPx())
                                for(i in 0..19) drawLine(Color(0xFFE4D3B2),Offset(w*(.28f+i*.024f),h*.42f),Offset(w*(.28f+i*.024f),h*.64f),.8.dp.toPx())
                                drawRoundRect(Color(0xFF090909),Offset(w*.23f,h*.59f),androidx.compose.ui.geometry.Size(w*.57f,h*.12f),androidx.compose.ui.geometry.CornerRadius(2.dp.toPx()))
                            }
                            else -> {
                                val body=Path().apply{moveTo(w*.07f,h*.58f);quadraticTo(w*.1f,h*.08f,w*.42f,h*.12f);lineTo(w*.91f,h*.2f);lineTo(w*.9f,h*.68f);lineTo(w*.08f,h*.72f);close()}
                                drawPath(body,Brush.verticalGradient(listOf(Color(0xFF48443D),Color(0xFF090909))))
                                drawPath(body,trim,style=Stroke(1.4.dp.toPx()))
                                drawRoundRect(Color(0xFF050505),Offset(w*.13f,h*.49f),androidx.compose.ui.geometry.Size(w*.74f,h*.32f),androidx.compose.ui.geometry.CornerRadius(4.dp.toPx()))
                                val kw=w*.74f/28f
                                for(i in 0..27)drawRoundRect(Color(0xFFECE4D4),Offset(w*.13f+i*kw,h*.51f),androidx.compose.ui.geometry.Size(kw*.94f,h*.28f),androidx.compose.ui.geometry.CornerRadius(1.dp.toPx()))
                                for(i in 0..26)if(i%7 !in listOf(2,6))drawRoundRect(Color(0xFF191817),Offset(w*.13f+(i+.68f)*kw,h*.51f),androidx.compose.ui.geometry.Size(kw*.58f,h*.18f),androidx.compose.ui.geometry.CornerRadius(1.dp.toPx()))
                            }
                        }
                    }
                    "acoustic-guitar" -> {
                        when(item.id) {
                            "harp" -> {
                                val frame=Path().apply{moveTo(w*.18f,h*.90f);lineTo(w*.24f,h*.12f);quadraticTo(w*.55f,h*.02f,w*.82f,h*.14f);lineTo(w*.76f,h*.90f);close()}
                                drawPath(frame,Brush.verticalGradient(listOf(p.body,Color(0xFF3A2114))))
                                drawPath(frame,trim,style=Stroke(3.dp.toPx()))
                                for(i in 0..13)drawLine(Color(0xFFE7D7B8),Offset(w*(.27f+i*.035f),h*(.18f+i*.004f)),Offset(w*(.30f+i*.034f),h*.88f),.8.dp.toPx())
                                drawLine(trim,Offset(w*.18f,h*.90f),Offset(w*.76f,h*.90f),3.dp.toPx())
                            }
                            "oud" -> {
                                val bowl=Path().apply{moveTo(w*.5f,h*.30f);cubicTo(w*.20f,h*.25f,w*.13f,h*.57f,w*.27f,h*.82f);cubicTo(w*.39f,h*.99f,w*.62f,h*.99f,w*.74f,h*.82f);cubicTo(w*.88f,h*.57f,w*.80f,h*.25f,w*.5f,h*.30f)}
                                drawPath(bowl,Brush.verticalGradient(listOf(Color(0xFFC18A54),Color(0xFF593019))))
                                drawPath(bowl,trim,style=Stroke(1.5.dp.toPx()))
                                drawRoundRect(Color(0xFF28170F),Offset(w*.45f,h*.02f),androidx.compose.ui.geometry.Size(w*.10f,h*.50f),androidx.compose.ui.geometry.CornerRadius(3.dp.toPx()))
                                for(i in 0..10)drawLine(Color(0xFFE8D9BD),Offset(w*(.455f+i*.009f),h*.03f),Offset(w*(.455f+i*.009f),h*.84f),.65.dp.toPx())
                                drawCircle(Color(0xFF321E12),w*.09f,Offset(w*.5f,h*.67f))
                                for(i in 0..7)drawCircle(trim,1.4.dp.toPx(),Offset(w*(.45f+(i%4)*.03f),h*(.62f+(i/4)*.08f)))
                            }
                            "sitar" -> {
                                val gourd=Path().apply{moveTo(w*.49f,h*.46f);cubicTo(w*.16f,h*.36f,w*.17f,h*.82f,w*.49f,h*.91f);cubicTo(w*.81f,h*.82f,w*.82f,h*.36f,w*.49f,h*.46f)}
                                drawPath(gourd,Brush.verticalGradient(listOf(Color(0xFFC28B50),Color(0xFF60351D))))
                                drawPath(gourd,trim,style=Stroke(1.5.dp.toPx()))
                                drawRoundRect(Color(0xFF392317),Offset(w*.44f,h*.02f),androidx.compose.ui.geometry.Size(w*.12f,h*.58f),androidx.compose.ui.geometry.CornerRadius(4.dp.toPx()))
                                for(i in 0..6)drawLine(Color(0xFFE9D7B7),Offset(w*(.46f+i*.012f),h*.03f),Offset(w*(.46f+i*.012f),h*.88f),.7.dp.toPx())
                                for(i in 0..4)drawLine(trim,Offset(w*.40f,h*(.17f+i*.075f)),Offset(w*.60f,h*(.17f+i*.075f)),2.dp.toPx())
                            }
                            else -> {
                                val electric=item.id=="electric-guitar"
                                val bass=item.id=="bass-guitar"
                                val body=Path().apply{
                                    if(electric){moveTo(w*.46f,h*.28f);lineTo(w*.32f,h*.18f);lineTo(w*.23f,h*.27f);lineTo(w*.31f,h*.48f);lineTo(w*.22f,h*.70f);quadraticTo(w*.50f,h*.95f,w*.72f,h*.70f);lineTo(w*.65f,h*.48f);lineTo(w*.76f,h*.27f);lineTo(w*.64f,h*.18f);lineTo(w*.54f,h*.28f);close()}
                                    else{moveTo(w*.5f,h*.08f);cubicTo(w*.18f,h*.13f,w*.22f,h*.43f,w*.36f,h*.5f);cubicTo(w*.14f,h*.73f,w*.32f,h*.97f,w*.5f,h*.82f);cubicTo(w*.68f,h*.97f,w*.86f,h*.73f,w*.64f,h*.5f);cubicTo(w*.78f,h*.43f,w*.82f,h*.13f,w*.5f,h*.08f)}
                                }
                                drawPath(body,Brush.verticalGradient(listOf(p.body,Color(0xFF3B2114))))
                                drawPath(body,trim,style=Stroke(1.5.dp.toPx()))
                                drawRoundRect(Color(0xFF2A1C13),Offset(w*(if(bass).46f else .45f),h*.02f),androidx.compose.ui.geometry.Size(w*(if(bass).08f else .10f),h*.72f),androidx.compose.ui.geometry.CornerRadius(3.dp.toPx()))
                                val stringCount=if(bass)4 else 6
                                for(i in 0 until stringCount)drawLine(Color(0xFFE8D9BD),Offset(w*(.46f+i*(if(bass).018f else .016f)),h*.02f),Offset(w*(.46f+i*(if(bass).018f else .016f)),h*.84f),if(bass)1.1.dp.toPx() else .8.dp.toPx())
                                if(electric){
                                    drawRoundRect(Color(0xFF171615),Offset(w*.40f,h*.54f),androidx.compose.ui.geometry.Size(w*.20f,h*.045f),androidx.compose.ui.geometry.CornerRadius(2.dp.toPx()))
                                    drawRoundRect(Color(0xFF171615),Offset(w*.40f,h*.66f),androidx.compose.ui.geometry.Size(w*.20f,h*.045f),androidx.compose.ui.geometry.CornerRadius(2.dp.toPx()))
                                }else{
                                    drawCircle(Color(0xFF21150E),w*.08f,Offset(w*.5f,h*.61f))
                                    drawCircle(trim,w*.08f,Offset(w*.5f,h*.61f),style=Stroke(1.dp.toPx()))
                                }
                            }
                        }
                    }
                    "violin","viola","cello" -> {
                        // Shared violin-family construction, with body proportions scaled per instrument.
                        val bodyWidth=when(item.id){"violin"->.34f;"viola"->.43f;else->.61f}
                        val bodyTop=when(item.id){"violin"->.12f;"viola"->.08f;else->.025f}
                        val bodyBottom=when(item.id){"violin"->.86f;"viola"->.91f;else->.99f}
                        val left=.5f-bodyWidth*.5f
                        val right=.5f+bodyWidth*.5f
                        val shoulder=bodyTop+(bodyBottom-bodyTop)*.34f
                        val waist=bodyTop+(bodyBottom-bodyTop)*.59f
                        val body=Path().apply {
                            moveTo(w*.5f,h*bodyTop)
                            cubicTo(w*(.5f-bodyWidth*.72f),h*(bodyTop+.02f),w*(left+.01f),h*(shoulder-.03f),w*(left+bodyWidth*.19f),h*waist)
                            cubicTo(w*(left-.02f),h*(waist+.10f),w*(left+bodyWidth*.08f),h*bodyBottom,w*.5f,h*bodyBottom)
                            cubicTo(w*(right-bodyWidth*.08f),h*bodyBottom,w*(right+.02f),h*(waist+.10f),w*(right-bodyWidth*.19f),h*waist)
                            cubicTo(w*(right-.01f),h*(shoulder-.03f),w*(.5f+bodyWidth*.72f),h*(bodyTop+.02f),w*.5f,h*bodyTop)
                            close()
                        }
                        drawPath(body,Brush.verticalGradient(listOf(p.body,Color(0xFF3B2114))))
                        drawPath(body,trim,style=Stroke(1.3.dp.toPx()))
                        val neckWidth=if(item.id=="cello").075f else .065f
                        drawRoundRect(Color(0xFF251A14),Offset(w*(.5f-neckWidth*.5f),h*.015f),
                            androidx.compose.ui.geometry.Size(w*neckWidth,h*(bodyTop+.27f)),androidx.compose.ui.geometry.CornerRadius(2.dp.toPx()))
                        for(i in 0..3) {
                            val x=w*(.5f-neckWidth*.34f+i*neckWidth*.22f)
                            drawLine(Color(0xFFE8D9BD),Offset(x,h*.015f),Offset(x,h*(bodyBottom-.06f)),.8.dp.toPx())
                        }
                        val bridgeY=waist+.10f
                        drawRoundRect(trim,Offset(w*(.5f-bodyWidth*.34f),h*bridgeY),
                            androidx.compose.ui.geometry.Size(w*bodyWidth*.68f,h*.025f),androidx.compose.ui.geometry.CornerRadius(2.dp.toPx()))
                        // F-holes and tailpiece distinguish the carved acoustic body.
                        for(side in listOf(-1f,1f)) {
                            val x=w*(.5f+side*bodyWidth*.23f)
                            drawLine(Color(0xFF24160F),Offset(x,h*(waist-.12f)),Offset(x+side*w*.008f,h*(waist+.035f)),2.dp.toPx(),cap=StrokeCap.Round)
                            drawCircle(Color(0xFF24160F),1.7.dp.toPx(),Offset(x,h*(waist-.12f)))
                        }
                        drawRoundRect(Color(0xFF2A1A10),Offset(w*.47f,h*(bodyBottom-.12f)),
                            androidx.compose.ui.geometry.Size(w*.06f,h*.10f),androidx.compose.ui.geometry.CornerRadius(2.dp.toPx()))
                        drawLine(trim,Offset(w*(.5f-bodyWidth*.66f),h*(bodyTop+.20f)),
                            Offset(w*(.5f+bodyWidth*.66f),h*(bodyTop+.20f)),1.3.dp.toPx())
                    }
                    "darbuka","tabla","drum-kit" -> {
                        if(item.id=="drum-kit") {
                            // A recognizable compact acoustic kit: kick, snare, mounted toms and cymbals.
                            val kick=Offset(w*.50f,h*.68f)
                            drawOval(Brush.verticalGradient(listOf(Color(0xFFB58A55),Color(0xFF392317))),
                                Offset(w*.34f,h*.49f),androidx.compose.ui.geometry.Size(w*.32f,h*.40f))
                            drawOval(Color(0xFFE8DDC9),Offset(w*.34f,h*.49f),androidx.compose.ui.geometry.Size(w*.32f,h*.40f),style=Stroke(2.dp.toPx()))
                            drawCircle(Color(0xFF39291D),w*.055f,kick)
                            drawCircle(trim,w*.055f,kick,style=Stroke(1.dp.toPx()))
                            for(i in 0..1) {
                                val x=w*(.34f+i*.32f)
                                drawRoundRect(Brush.verticalGradient(listOf(p.body,Color(0xFF2B1C13))),
                                    Offset(x-w*.105f,h*.32f),androidx.compose.ui.geometry.Size(w*.21f,h*.23f),androidx.compose.ui.geometry.CornerRadius(8.dp.toPx()))
                                drawOval(Color(0xFFE7DCC6),Offset(x-w*.105f,h*.29f),androidx.compose.ui.geometry.Size(w*.21f,h*.075f))
                                drawOval(trim,Offset(x-w*.105f,h*.29f),androidx.compose.ui.geometry.Size(w*.21f,h*.075f),style=Stroke(1.2.dp.toPx()))
                            }
                            drawLine(Color(0xFFB7A98E),Offset(w*.18f,h*.25f),Offset(w*.18f,h*.88f),1.5.dp.toPx())
                            drawLine(Color(0xFFB7A98E),Offset(w*.82f,h*.25f),Offset(w*.82f,h*.88f),1.5.dp.toPx())
                            drawOval(Color(0xFFD7B66F),Offset(w*.07f,h*.10f),androidx.compose.ui.geometry.Size(w*.22f,h*.12f))
                            drawOval(trim,Offset(w*.07f,h*.10f),androidx.compose.ui.geometry.Size(w*.22f,h*.12f),style=Stroke(1.4.dp.toPx()))
                            drawOval(Color(0xFFD7B66F),Offset(w*.71f,h*.12f),androidx.compose.ui.geometry.Size(w*.22f,h*.12f))
                            drawOval(trim,Offset(w*.71f,h*.12f),androidx.compose.ui.geometry.Size(w*.22f,h*.12f),style=Stroke(1.4.dp.toPx()))
                            drawLine(trim,Offset(w*.18f,h*.16f),Offset(w*.18f,h*.88f),1.dp.toPx())
                            drawLine(trim,Offset(w*.82f,h*.18f),Offset(w*.82f,h*.88f),1.dp.toPx())
                        } else {
                            val count=if(item.id=="tabla")2 else 1
                            for(i in 0 until count) {
                                val cx=w*(if(count==1).5f else .28f+i*.44f);val dw=if(count==1)w*.38f else w*.28f
                                val shell=Path().apply { moveTo(cx-dw*.5f,h*.25f);lineTo(cx-dw*.36f,h*.84f);quadraticTo(cx,h*.96f,cx+dw*.36f,h*.84f);lineTo(cx+dw*.5f,h*.25f);close() }
                                drawPath(shell,Brush.verticalGradient(listOf(p.body,Color(0xFF2B1C13))));drawPath(shell,trim,style=Stroke(1.2.dp.toPx()))
                                drawOval(Color(0xFFE7DCC6),Offset(cx-dw*.5f,h*.16f),androidx.compose.ui.geometry.Size(dw,h*.18f))
                                drawOval(trim,Offset(cx-dw*.5f,h*.16f),androidx.compose.ui.geometry.Size(dw,h*.18f),style=Stroke(2.dp.toPx()))
                            }
                        }
                    }
                    "flute","ney","clarinet","saxophone","trumpet" -> {
                        when(item.id) {
                            "trumpet" -> {
                                val tube=Path().apply{moveTo(w*.14f,h*.48f);lineTo(w*.67f,h*.48f);cubicTo(w*.78f,h*.48f,w*.76f,h*.22f,w*.61f,h*.22f);lineTo(w*.31f,h*.22f)}
                                drawPath(tube,Color(0xFFD4B16F),style=Stroke(5.dp.toPx(),cap=StrokeCap.Round))
                                drawArc(Color(0xFFE1C58C),270f,180f,false,Offset(w*.68f,h*.25f),androidx.compose.ui.geometry.Size(w*.24f,h*.45f),style=Stroke(5.dp.toPx()))
                                for(i in 0..2){val x=w*(.34f+i*.10f);drawLine(trim,Offset(x,h*.23f),Offset(x,h*.44f),2.dp.toPx());drawCircle(Color(0xFFE5D6B8),5.dp.toPx(),Offset(x,h*.22f))}
                            }
                            "saxophone" -> {
                                val sax=Path().apply{moveTo(w*.34f,h*.08f);cubicTo(w*.30f,h*.38f,w*.62f,h*.38f,w*.58f,h*.62f);cubicTo(w*.55f,h*.78f,w*.72f,h*.75f,w*.78f,h*.88f)}
                                drawPath(sax,Color(0xFFD4AE68),style=Stroke(9.dp.toPx(),cap=StrokeCap.Round))
                                drawArc(trim,180f,180f,false,Offset(w*.68f,h*.76f),androidx.compose.ui.geometry.Size(w*.22f,h*.20f),style=Stroke(3.dp.toPx()))
                                for(i in 0..5)drawCircle(Color(0xFFE9D8B5),3.dp.toPx(),Offset(w*(.34f+i*.045f),h*(.28f+i*.055f)))
                            }
                            "clarinet" -> {
                                drawRoundRect(Color(0xFF171817),Offset(w*.42f,h*.05f),androidx.compose.ui.geometry.Size(w*.16f,h*.84f),androidx.compose.ui.geometry.CornerRadius(7.dp.toPx()))
                                drawRoundRect(trim,Offset(w*.42f,h*.05f),androidx.compose.ui.geometry.Size(w*.16f,h*.84f),androidx.compose.ui.geometry.CornerRadius(7.dp.toPx()),style=Stroke(1.dp.toPx()))
                                for(i in 0..7){val y=h*(.16f+i*.085f);drawCircle(Color(0xFFD9D5C7),4.dp.toPx(),Offset(w*.40f,y));drawLine(trim,Offset(w*.49f,y),Offset(w*.65f,y),1.3.dp.toPx())}
                            }
                            "ney" -> {
                                drawRoundRect(Brush.verticalGradient(listOf(Color(0xFFC08A52),Color(0xFF704326),Color(0xFF3A2416))),Offset(w*.43f,h*.04f),androidx.compose.ui.geometry.Size(w*.14f,h*.86f),androidx.compose.ui.geometry.CornerRadius(6.dp.toPx()))
                                for(i in 0..6){val y=h*(.18f+i*.10f);drawCircle(Color(0xFF21160F),4.dp.toPx(),Offset(w*.50f,y));drawCircle(trim.copy(alpha=.7f),4.dp.toPx(),Offset(w*.50f,y),style=Stroke(.8.dp.toPx()))}
                            }
                            else -> {
                                drawRoundRect(Brush.verticalGradient(listOf(Color(0xFFE6E1D3),Color(0xFF92938F),Color(0xFF4C4D4A))),Offset(w*.08f,h*.39f),androidx.compose.ui.geometry.Size(w*.82f,h*.19f),androidx.compose.ui.geometry.CornerRadius(12.dp.toPx()))
                                for(i in 0..7){val x=w*(.2f+i*.085f);drawCircle(Color(0xFF171819),3.8.dp.toPx(),Offset(x,h*.48f));drawCircle(trim,5.dp.toPx(),Offset(x,h*.48f),style=Stroke(1.dp.toPx()));drawLine(trim,Offset(x,h*.42f),Offset(x,h*.32f),1.dp.toPx())}
                            }
                        }
                    }
                    "marimba","kalimba" -> {
                        if(item.id=="marimba") {
                            drawRoundRect(Color(0xFF352216),Offset(w*.08f,h*.22f),androidx.compose.ui.geometry.Size(w*.84f,h*.62f),androidx.compose.ui.geometry.CornerRadius(7.dp.toPx()))
                            for(i in 0..10){val x=w*(.12f+i*.071f);val bh=h*(.28f+(i%4)*.035f);drawRoundRect(Brush.verticalGradient(listOf(Color(0xFFE5C58F),p.body)),Offset(x,h*.74f-bh),androidx.compose.ui.geometry.Size(w*.055f,bh),androidx.compose.ui.geometry.CornerRadius(3.dp.toPx()));drawLine(trim,Offset(x+w*.027f,h*.77f),Offset(x+w*.027f,h*.94f),1.dp.toPx())}
                        } else {
                            val body=Path().apply{moveTo(w*.20f,h*.72f);quadraticTo(w*.12f,h*.35f,w*.32f,h*.22f);lineTo(w*.68f,h*.22f);quadraticTo(w*.88f,h*.35f,w*.80f,h*.72f);quadraticTo(w*.50f,h*.96f,w*.20f,h*.72f)}
                            drawPath(body,Brush.verticalGradient(listOf(Color(0xFFB77B45),Color(0xFF4B2A17))));drawPath(body,trim,style=Stroke(1.4.dp.toPx()))
                            for(i in 0..10){val x=w*(.28f+i*.044f);val top=h*(.12f+(i%2)*.06f);drawRoundRect(Color(0xFFC8C8BE),Offset(x,top),androidx.compose.ui.geometry.Size(w*.018f,h*.55f),androidx.compose.ui.geometry.CornerRadius(2.dp.toPx()))}
                            drawRoundRect(Color(0xFF25170F),Offset(w*.42f,h*.67f),androidx.compose.ui.geometry.Size(w*.16f,h*.04f),androidx.compose.ui.geometry.CornerRadius(3.dp.toPx()))
                        }
                    }
                    else -> {
                        drawRoundRect(Brush.verticalGradient(listOf(Color(0xFF4A463F),Color(0xFF171717))),Offset(w*.07f,h*.16f),androidx.compose.ui.geometry.Size(w*.86f,h*.70f),androidx.compose.ui.geometry.CornerRadius(9.dp.toPx()))
                        for(i in 0..7) { val x=w*(.15f+i*.10f);drawCircle(trim,7.dp.toPx(),Offset(x,h*.38f));drawCircle(Color(0xFF111111),4.dp.toPx(),Offset(x,h*.38f));drawRoundRect(trim.copy(alpha=.6f),Offset(x-w*.017f,h*.57f),androidx.compose.ui.geometry.Size(w*.034f,h*.18f),androidx.compose.ui.geometry.CornerRadius(3.dp.toPx())) }
                    }
                }
                if(active>=0) drawCircle(trim.copy(alpha=glow),h*.45f,Offset(w*.5f,h*.52f))
            }
        }
    }
}

@Composable
private fun RealFretlessBoard(item:LuoInstrument,active:Int,onNote:(Int)->Unit) {
    val tuning=remember(item.id){instrumentStringNotes(item)}
    Column(verticalArrangement=Arrangement.spacedBy(5.dp)) {
        Text(if(item.id=="oud")"OUD · FRETLESS NECK" else "FRETLESS FINGERBOARD · BOWED STRINGS",
            color=Color(0xFFD0B27B),fontSize=8.sp,letterSpacing=1.sp)
        Surface(color=Color(0xFF28180F),shape=RoundedCornerShape(10.dp),
            border=androidx.compose.foundation.BorderStroke(1.dp,Color(0xFF9B7047))) {
            Column(Modifier.fillMaxWidth().padding(7.dp),verticalArrangement=Arrangement.spacedBy(4.dp)) {
                tuning.asReversed().forEachIndexed { row,open ->
                    Row(Modifier.fillMaxWidth().height(29.dp)
                        .pointerInput(open) {
                            var lastPitch = -1
                            fun pitchAt(x:Float):Int = open + ((x / size.width.coerceAtLeast(1) * 6f).toInt().coerceIn(0,5))
                            detectDragGestures(
                                onDragStart = { point -> lastPitch=pitchAt(point.x); onNote(lastPitch) },
                                onDrag = { change, _ ->
                                    val nextPitch=pitchAt(change.position.x)
                                    if(nextPitch!=lastPitch){lastPitch=nextPitch;onNote(nextPitch)}
                                }
                            )
                        },verticalAlignment=Alignment.CenterVertically) {
                        Text((row+1).toString(),color=Color(0xFFD5B98A),fontSize=7.sp,modifier=Modifier.width(14.dp))
                        for(position in 0..5) {
                            val note=open+position
                            Box(Modifier.weight(1f).fillMaxHeight().clickable{onNote(note)},contentAlignment=Alignment.Center) {
                                Canvas(Modifier.fillMaxSize()) {
                                    drawLine(Color(0xFFE5D6BA).copy(alpha=.85f),Offset(0f,size.height*.5f),Offset(size.width,size.height*.5f),if(row==0)1.5.dp.toPx() else 1.dp.toPx())
                                    if(active==note)drawCircle(Color(0xFFD9B276),5.dp.toPx(),Offset(size.width*.5f,size.height*.5f))
                                }
                                if(position==0)Text(instrumentNoteName(note),color=Color(0xFFE6D5B7),fontSize=6.sp)
                            }
                        }
                    }
                }
            }
        }
        Text("Continuous strings on a smooth, fretless surface. Touch a position to play its pitch.",color=Color(0xFF9B8A72),fontSize=8.sp)
    }
}

@Composable
private fun RealHarpBoard(active:Int,onNote:(Int)->Unit) {
    val pitches=listOf(48,50,52,53,55,57,59,60,62,64,65,67)
    Column(verticalArrangement=Arrangement.spacedBy(5.dp)) {
        Text("CONCERT HARP · INDIVIDUAL STRINGS",color=Color(0xFFD8BC87),fontSize=8.sp,letterSpacing=1.sp)
        Surface(color=Color(0xFF302014),shape=RoundedCornerShape(10.dp),
            border=androidx.compose.foundation.BorderStroke(1.dp,Color(0xFFB38A56))) {
            Row(Modifier.fillMaxWidth().height(116.dp).padding(7.dp),
                horizontalArrangement=Arrangement.spacedBy(2.dp),verticalAlignment=Alignment.Bottom) {
                pitches.forEachIndexed { i,note ->
                    Box(Modifier.weight(1f).fillMaxHeight(),contentAlignment=Alignment.BottomCenter) {
                        Canvas(Modifier.fillMaxSize().clickable{onNote(note)}) {
                            val x=size.width*.5f
                            val top=size.height*(.18f+(i%5)*.065f)
                            drawLine(if(active==note)Color(0xFFFFD28C) else Color(0xFFD9C49B),
                                Offset(x,top),Offset(x,size.height*.92f),if(active==note)2.2.dp.toPx() else 1.dp.toPx())
                            drawCircle(Color(0xFFB98D58),2.dp.toPx(),Offset(x,size.height*.92f))
                        }
                        Text(instrumentNoteName(note).takeWhile{it.isLetter()||it=='♯'},color=Color(0xFFDCCBAE),fontSize=6.sp,modifier=Modifier.padding(bottom=2.dp))
                    }
                }
            }
        }
    }
}

@Composable
private fun RealStringBoard(item:LuoInstrument,active:Int,onNote:(Int,Int)->Unit) {
    val tuning=remember(item.id){instrumentStringNotes(item)}
    val frets=12
    Column(verticalArrangement=Arrangement.spacedBy(4.dp)) {
        Text(if(item.id=="bass-guitar")"BASS · LOW STRING GROOVE" else if(item.id=="sitar")"SITAR · FRETS & RESONANT STRINGS" else "ACOUSTIC GUITAR · 12-FRET BOARD",
            color=Color(0xFFD0B27B),fontSize=8.sp,letterSpacing=1.1.sp)
        Surface(color=Color(0xFF29190F),shape=RoundedCornerShape(10.dp),border=androidx.compose.foundation.BorderStroke(1.dp,Color(0xFF9B7047))) {
            Column(Modifier.fillMaxWidth().padding(6.dp)
                .pointerInput(tuning,frets) {
                    var lastString = -1
                    var lastNote = -1
                    fun noteAt(point:Offset):Pair<Int,Int> {
                        val stringIndex=(point.y / (size.height / tuning.size).coerceAtLeast(1)).toInt().coerceIn(0,tuning.lastIndex)
                        val fret=(point.x / size.width.coerceAtLeast(1) * (frets+1)).toInt().coerceIn(0,frets)
                        return stringIndex to (guitarFretPitch(tuning.asReversed()[stringIndex],fret))
                    }
                    detectDragGestures(
                        onDragStart={point ->
                            val hit=noteAt(point);lastString=hit.first;lastNote=hit.second;onNote(hit.second,guitarSfzChannelForStringRow(hit.first))
                        },
                        onDrag={change,_ ->
                            val hit=noteAt(change.position)
                            if(hit.first!=lastString || hit.second!=lastNote) {
                                lastString=hit.first;lastNote=hit.second;onNote(hit.second,guitarSfzChannelForStringRow(hit.first))
                            }
                        },
                        onDragEnd={lastString=-1;lastNote=-1},
                        onDragCancel={lastString=-1;lastNote=-1}
                    )
                },verticalArrangement=Arrangement.spacedBy(3.dp)) {
                tuning.asReversed().forEachIndexed { index,open ->
                    Row(Modifier.fillMaxWidth().height(27.dp),verticalAlignment=Alignment.CenterVertically) {
                        Text((index+1).toString(),color=Color(0xFFD5B98A),fontSize=7.sp,modifier=Modifier.width(13.dp))
                        for(fret in 0..frets) {
                            val note=guitarFretPitch(open,fret)
                            Box(Modifier.weight(1f).fillMaxHeight().padding(horizontal=1.dp).clip(RoundedCornerShape(2.dp))
                                .background(if(active==note)Color(0xFFBD8E53) else Color(0xFF4B2D1B)).clickable{onNote(note,guitarSfzChannelForStringRow(index))},contentAlignment=Alignment.Center) {
                                Canvas(Modifier.fillMaxSize()) {
                                    drawLine(Color(0xFFD9C39C).copy(alpha=.7f),Offset(size.width*.5f,0f),Offset(size.width*.5f,size.height),if(fret==0)1.dp.toPx() else .6.dp.toPx())
                                    drawLine(Color(0xFFE6D7BE),Offset(0f,size.height*.5f),Offset(size.width,size.height*.5f),if(index==0)1.5.dp.toPx() else 1.dp.toPx())
                                }
                                if(active==note)Text(instrumentNoteName(note),color=Color(0xFF21170D),fontSize=6.sp,fontWeight=FontWeight.Bold)
                            }
                        }
                    }
                }
            }
        }
        Text("Tap a string position to finger the note. String tuning follows the selected instrument.",color=Color(0xFF9B8A72),fontSize=8.sp)
    }
}

@Composable
private fun RealWindBoard(item:LuoInstrument,active:Int,onNote:(Int)->Unit) {
    // Visual layouts are instrument-specific. The pitch mapping remains explicitly
    // labelled as a prototype until each fingering chart is validated against a method book.
    val keys = remember(item.id) {
        mutableStateListOf<Boolean>().also { state ->
            repeat(if(item.id=="trumpet")3 else if(item.id=="flute" || item.id=="ney")7 else 10) { state.add(false) }
        }
    }
    val first = when(item.id) { "clarinet" -> 55; "saxophone" -> 58; "trumpet" -> 58; "ney" -> 60; else -> 60 }
    val note = (first + keys.count { !it }).coerceIn(36,96)
    val title = when(item.id) {
        "flute" -> "CONCERT FLUTE · SIDE KEYS"
        "ney" -> "NEY · OPENING / CLOSING HOLES"
        "clarinet" -> "CLARINET · UPPER / LOWER JOINT"
        "saxophone" -> "SAXOPHONE · PEARL KEYS"
        else -> "TRUMPET · THREE-VALVE BLOCK"
    }
    val labels = when(item.id) {
        "trumpet" -> listOf("1","2","3")
        "flute" -> listOf("TH","1","2","3","4","5","6")
        "ney" -> listOf("TH","1","2","3","4","5","6")
        "clarinet" -> listOf("TH","A","G","F","E","D","C","B","A","G")
        else -> listOf("TH","1","2","3","4","5","6","7","8","9")
    }
    Column(verticalArrangement=Arrangement.spacedBy(6.dp)) {
        Text(title,color=Color(0xFFD0B27B),fontSize=8.sp,letterSpacing=.9.sp)
        Surface(color=Color(0xFF252522),shape=RoundedCornerShape(12.dp),
            border=androidx.compose.foundation.BorderStroke(1.dp,Color(0xFF81765F))) {
            Column(Modifier.fillMaxWidth().padding(9.dp),horizontalAlignment=Alignment.CenterHorizontally) {
                Canvas(Modifier.fillMaxWidth().height(76.dp)) {
                    val metal=Brush.verticalGradient(listOf(Color(0xFFE8E1D0),Color(0xFF9C9A8C),Color(0xFF41413D)))
                    when(item.id) {
                        "trumpet" -> {
                            drawRoundRect(metal,Offset(size.width*.12f,size.height*.39f),androidx.compose.ui.geometry.Size(size.width*.61f,size.height*.20f),androidx.compose.ui.geometry.CornerRadius(9.dp.toPx()))
                            drawOval(metal,Offset(size.width*.66f,size.height*.08f),androidx.compose.ui.geometry.Size(size.width*.29f,size.height*.82f))
                            for(i in 0..2) drawRoundRect(Color(0xFFBDA36E),Offset(size.width*(.28f+i*.13f),size.height*.10f),androidx.compose.ui.geometry.Size(size.width*.075f,size.height*.31f),androidx.compose.ui.geometry.CornerRadius(4.dp.toPx()))
                        }
                        "saxophone" -> {
                            val path=Path().apply { moveTo(size.width*.30f,size.height*.06f); cubicTo(size.width*.30f,size.height*.58f,size.width*.72f,size.height*.48f,size.width*.65f,size.height*.88f) }
                            drawPath(path,Color(0xFFB88C43),style=Stroke(13.dp.toPx(),cap=StrokeCap.Round))
                            drawOval(Color(0xFF8E682F),Offset(size.width*.52f,size.height*.70f),androidx.compose.ui.geometry.Size(size.width*.30f,size.height*.28f))
                            for(i in 0..5) drawCircle(Color(0xFFE8D6A6),4.dp.toPx(),Offset(size.width*(.29f+i*.055f),size.height*(.18f+i*.075f)))
                        }
                        "clarinet" -> {
                            drawRoundRect(metal,Offset(size.width*.39f,size.height*.04f),androidx.compose.ui.geometry.Size(size.width*.22f,size.height*.88f),androidx.compose.ui.geometry.CornerRadius(8.dp.toPx()))
                            for(i in 0..7) {
                                val y=size.height*(.14f+i*.095f)
                                drawCircle(Color(0xFF20211F),4.dp.toPx(),Offset(size.width*.46f,y))
                                drawCircle(Color(0xFFD9C9A1),5.dp.toPx(),Offset(size.width*.58f,y),style=Stroke(1.2.dp.toPx()))
                            }
                        }
                        else -> {
                            drawRoundRect(metal,Offset(size.width*.12f,size.height*.36f),androidx.compose.ui.geometry.Size(size.width*.76f,size.height*.24f),androidx.compose.ui.geometry.CornerRadius(14.dp.toPx()))
                            for(i in 0..6) {
                                val x=size.width*(.22f+i*.085f)
                                drawCircle(Color(0xFF20211F),4.dp.toPx(),Offset(x,size.height*.48f))
                                if(item.id=="flute") drawCircle(Color(0xFFD8C69B),7.dp.toPx(),Offset(x,size.height*.48f),style=Stroke(1.dp.toPx()))
                            }
                            if(item.id=="flute") for(i in 0..4) drawRoundRect(Color(0xFFD7C49A),Offset(size.width*(.30f+i*.09f),size.height*.19f),androidx.compose.ui.geometry.Size(size.width*.035f,size.height*.19f),androidx.compose.ui.geometry.CornerRadius(3.dp.toPx()))
                        }
                    }
                }
                Spacer(Modifier.height(7.dp))
                if(item.id=="trumpet") {
                    Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                        labels.forEachIndexed { i,label ->
                            Surface(onClick={keys[i]=!keys[i];onNote((first+keys.count{!it}).coerceIn(36,96))},
                                modifier=Modifier.weight(1f).height(64.dp),
                                color=if(keys[i])Color(0xFFB99B68) else Color(0xFF17191A),
                                shape=RoundedCornerShape(9.dp),border=androidx.compose.foundation.BorderStroke(1.dp,Color(0xFF9A865F))) {
                                Column(horizontalAlignment=Alignment.CenterHorizontally,verticalArrangement=Arrangement.Center) {
                                    Canvas(Modifier.size(22.dp)){drawCircle(Color(0xFF171716));drawCircle(Color(0xFFD6BD88),style=Stroke(2.dp.toPx()));drawLine(Color(0xFFE9D9B7),Offset(size.width*.5f,size.height*.18f),Offset(size.width*.5f,size.height*.43f),2.dp.toPx())}
                                    Text("VALVE $label",color=Color(0xFFE1D6C3),fontSize=7.sp)
                                }
                            }
                        }
                    }
                } else {
                    val columns=if(item.id=="clarinet"||item.id=="saxophone")5 else 7
                    labels.forEachIndexed { i,label ->
                        if(i%columns==0) Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(4.dp)) {
                            for(j in i until minOf(i+columns,labels.size)) {
                                Surface(onClick={keys[j]=!keys[j];onNote((first+keys.count{!it}).coerceIn(36,96))},
                                    modifier=Modifier.weight(1f).height(36.dp),
                                    color=if(keys[j])Color(0xFFB99B68) else Color(0xFF17191A),
                                    shape=RoundedCornerShape(7.dp),border=androidx.compose.foundation.BorderStroke(1.dp,Color(0xFF8C8069))) {
                                    Box(contentAlignment=Alignment.Center){Text(labelForWindKey(item.id,j),color=if(keys[j])Color(0xFF1B1710) else Color(0xFFE1D6C3),fontSize=8.sp)}
                                }
                            }
                        }
                    }
                }
                Text("Prototype fingering · "+instrumentNoteName(note),color=Color(0xFFCBB98F),fontSize=8.sp,modifier=Modifier.padding(top=5.dp))
            }
        }
        Text("Pitch mapping is a playable prototype; instrument-specific fingering charts still require musical validation.",
            color=Color(0xFF9B8A72),fontSize=8.sp)
    }
}

private fun labelForWindKey(instrumentId:String,index:Int):String = when(instrumentId) {
    "clarinet" -> listOf("TH","A","G","F","E","D","C","B","A","G")[index]
    "saxophone" -> listOf("TH","OCT","1","2","3","4","5","6","7","8")[index]
    "flute" -> listOf("TH","1","2","3","4","5","6")[index]
    else -> listOf("TH","1","2","3","4","5","6")[index]
}

@Composable
private fun RealPercussionBoard(item:LuoInstrument,active:Int,onHit:(Int)->Unit) {
    when(item.id) {
        "darbuka","tabla" -> {
            val labels=if(item.id=="darbuka")listOf("DOUM","TEK","KA","SLAP") else listOf("GE · BAYAN","NA · DAYAN","TIN · DAYAN","TA · DAYAN")
            val notes=if(item.id=="darbuka")listOf(48,51,54,57) else listOf(48,50,53,55)
            Column(verticalArrangement=Arrangement.spacedBy(6.dp)) {
                Text(if(item.id=="darbuka")"DARBUKA · SKIN ARTICULATION" else "TABLA · BAYAN & DAYAN BOLS",
                    color=Color(0xFFD1B98C),fontSize=8.sp,letterSpacing=1.sp)
                Row(Modifier.fillMaxWidth().height(124.dp),horizontalArrangement=Arrangement.spacedBy(7.dp)) {
                    labels.forEachIndexed { i,label ->
                        val n=notes[i]
                        Surface(onClick={onHit(n)},modifier=Modifier.weight(1f).fillMaxHeight(),
                            color=if(active==n)Color(0xFFB98C56) else Color(0xFF4B3527),
                            shape=RoundedCornerShape(topStart=42.dp,topEnd=42.dp,bottomStart=15.dp,bottomEnd=15.dp),
                            border=androidx.compose.foundation.BorderStroke(2.dp,Color(0xFFD7C39B))) {
                            Box(contentAlignment=Alignment.Center) {
                                Canvas(Modifier.fillMaxSize()) {
                                    drawOval(Color(0xFFE9DDC5),Offset(size.width*.08f,size.height*.08f),androidx.compose.ui.geometry.Size(size.width*.84f,size.height*.40f))
                                    drawOval(Color(0xFFBBAA8D),Offset(size.width*.08f,size.height*.08f),androidx.compose.ui.geometry.Size(size.width*.84f,size.height*.40f),style=Stroke(2.dp.toPx()))
                                    drawCircle(Color(0xFFD9C7A7),size.width*.10f,Offset(size.width*.5f,size.height*.28f),style=Stroke(1.dp.toPx()))
                                }
                                Column(horizontalAlignment=Alignment.CenterHorizontally) {
                                    Spacer(Modifier.height(48.dp))
                                    Text(label,color=Color(0xFFF1E3C8),fontSize=if(item.id=="tabla")7.sp else 10.sp,fontWeight=FontWeight.Bold)
                                    Text(instrumentNoteName(n),color=Color(0xFFD2BE9C),fontSize=7.sp)
                                }
                            }
                        }
                    }
                }
            }
        }
        "drum-kit" -> {
            // General MIDI percussion notes: kick 36, snare 38, hats 42/46,
            // toms 50/47/43, crash 49 and ride 51.
            val pieces=listOf(
                Triple("CRASH",49,"cymbal"),Triple("RIDE",51,"cymbal"),Triple("HI-HAT",42,"cymbal"),
                Triple("HIGH TOM",50,"tom"),Triple("SNARE",38,"snare"),Triple("MID TOM",47,"tom"),
                Triple("FLOOR TOM",43,"tom"),Triple("KICK",36,"kick"),Triple("OPEN HAT",46,"cymbal")
            )
            Column(verticalArrangement=Arrangement.spacedBy(6.dp)) {
                Text("ACOUSTIC KIT · CYMBALS / TOMS / SNARE / KICK",color=Color(0xFFD1B98C),fontSize=8.sp,letterSpacing=.7.sp)
                Column(verticalArrangement=Arrangement.spacedBy(5.dp)) {
                    Row(horizontalArrangement=Arrangement.spacedBy(5.dp)) {
                        pieces.take(3).forEach { (label,note,kind) -> DrumKitPiece(label,note,kind,active,Modifier.weight(1f),onHit) }
                    }
                    Row(horizontalArrangement=Arrangement.spacedBy(5.dp)) {
                        pieces.slice(3..5).forEach { (label,note,kind) -> DrumKitPiece(label,note,kind,active,Modifier.weight(1f),onHit) }
                    }
                    Row(horizontalArrangement=Arrangement.spacedBy(5.dp)) {
                        pieces.slice(6..8).forEach { (label,note,kind) -> DrumKitPiece(label,note,kind,active,Modifier.weight(1f),onHit) }
                    }
                }
            }
        }
        else -> {
            val pads=listOf(
                "KICK" to 36,"SNARE" to 38,"CLAP" to 39,"CLOSED HAT" to 42,
                "OPEN HAT" to 46,"LOW TOM" to 45,"MID TOM" to 47,"HIGH TOM" to 50,
                "CRASH" to 49,"RIDE" to 51,"RIM" to 37,"PERC" to 54,
                "SHAKER" to 70,"COWBELL" to 56,"TAMB" to 54,"CLICK" to 75
            )
            Column(verticalArrangement=Arrangement.spacedBy(6.dp)) {
                Text("DRUM MACHINE · 4 × 4 PERFORMANCE PADS",color=Color(0xFFD1B98C),fontSize=8.sp,letterSpacing=.8.sp)
                for(row in 0..3) Row(horizontalArrangement=Arrangement.spacedBy(5.dp)) {
                    for(col in 0..3) {
                        val (label,note)=pads[row*4+col]
                        Surface(onClick={onHit(note)},modifier=Modifier.weight(1f).height(49.dp),
                            color=if(active==note)Color(0xFFB98C56) else Color(0xFF282724),
                            shape=RoundedCornerShape(8.dp),
                            border=androidx.compose.foundation.BorderStroke(1.dp,if(active==note)Color(0xFFF0D7A8) else Color(0xFF8B7758))) {
                            Column(horizontalAlignment=Alignment.CenterHorizontally,verticalArrangement=Arrangement.Center) {
                                Canvas(Modifier.size(13.dp)) {
                                    drawRoundRect(Color(0xFFE5DCCB),cornerRadius=androidx.compose.ui.geometry.CornerRadius(3.dp.toPx()))
                                    drawRoundRect(Color(0xFF66533B),cornerRadius=androidx.compose.ui.geometry.CornerRadius(3.dp.toPx()),style=Stroke(1.dp.toPx()))
                                }
                                Text(label,color=Color(0xFFE4D9C5),fontSize=6.sp,fontWeight=FontWeight.Bold,maxLines=1)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun DrumKitPiece(label:String,note:Int,kind:String,active:Int,modifier:Modifier,onHit:(Int)->Unit) {
    val selected=active==note
    Surface(onClick={onHit(note)},modifier=modifier.height(64.dp),
        color=if(selected)Color(0xFFB98C56) else Color(0xFF282724),
        shape=RoundedCornerShape(9.dp),
        border=androidx.compose.foundation.BorderStroke(1.dp,if(selected)Color(0xFFF0D7A8) else Color(0xFF8B7758))) {
        Column(horizontalAlignment=Alignment.CenterHorizontally,verticalArrangement=Arrangement.Center) {
            Canvas(Modifier.size(if(kind=="cymbal")25.dp else 22.dp)) {
                when(kind) {
                    "cymbal" -> {
                        drawOval(Color(0xFFD9B86E),Offset(size.width*.05f,size.height*.25f),androidx.compose.ui.geometry.Size(size.width*.90f,size.height*.48f))
                        drawOval(Color(0xFF6B5634),Offset(size.width*.05f,size.height*.25f),androidx.compose.ui.geometry.Size(size.width*.90f,size.height*.48f),style=Stroke(1.2.dp.toPx()))
                        drawCircle(Color(0xFF6B5634),size.width*.08f,Offset(size.width*.5f,size.height*.49f))
                    }
                    "kick" -> {
                        drawCircle(Color(0xFFDDD5C6),size.minDimension*.46f)
                        drawCircle(Color(0xFF77634A),size.minDimension*.46f,style=Stroke(2.dp.toPx()))
                        drawCircle(Color(0xFF3B3023),size.minDimension*.20f)
                    }
                    else -> {
                        drawCircle(Color(0xFFE4DCCB),size.minDimension*.46f)
                        drawCircle(Color(0xFF78664D),size.minDimension*.46f,style=Stroke(2.dp.toPx()))
                    }
                }
            }
            Text(label,color=Color(0xFFE4D9C5),fontSize=6.sp,fontWeight=FontWeight.Bold,maxLines=1)
        }
    }
}

@Composable
private fun RealMalletBoard(item:LuoInstrument,active:Int,onNote:(Int)->Unit) {
    val kalimba=item.id=="kalimba"
    val notes=if(kalimba)listOf(72,76,74,79,77,84,81,86,83,88,91) else (48..59).toList()
    Column(verticalArrangement=Arrangement.spacedBy(6.dp)) {
        Text(if(kalimba)"METAL TINES · THUMB PLAY" else "WOODEN BARS · MALLETS",color=Color(0xFFC6A875),fontSize=8.sp,letterSpacing=1.sp)
        Surface(color=Color(0xFF3B2819),shape=RoundedCornerShape(10.dp),border=androidx.compose.foundation.BorderStroke(1.dp,Color(0xFFB58B55))) {
            Row(Modifier.fillMaxWidth().height(112.dp).padding(7.dp),horizontalArrangement=Arrangement.spacedBy(2.dp),verticalAlignment=Alignment.Bottom) {
                notes.forEachIndexed { i,n ->
                    val height=if(kalimba)(.42f+if(i%2==0).38f else .22f) else (.58f+(i%4)*.08f)
                    Surface(onClick={onNote(n)},modifier=Modifier.weight(1f).fillMaxHeight(height),color=if(active==n)Color(0xFFE6C58D) else if(kalimba)Color(0xFFB9B9B1) else Color(0xFFB9824D),
                        shape=RoundedCornerShape(3.dp),border=androidx.compose.foundation.BorderStroke(1.dp,Color(0xFF59402A))) {
                        Box(contentAlignment=Alignment.BottomCenter){Text(instrumentNoteName(n).takeWhile{it.isLetter()||it=='♯'},color=Color(0xFF34271B),fontSize=6.sp,modifier=Modifier.padding(bottom=4.dp))}
                    }
                }
            }
        }
    }
}

@Composable
private fun RealSynthBoard(active:Int,onNote:(Int)->Unit) {
    Column(verticalArrangement=Arrangement.spacedBy(6.dp)) {
        Text("ANALOG SYNTH · OSCILLATOR / FILTER / ENVELOPE",color=Color(0xFFBBA474),fontSize=8.sp,letterSpacing=1.sp)
        Surface(color=Color(0xFF252522),shape=RoundedCornerShape(10.dp),border=androidx.compose.foundation.BorderStroke(1.dp,Color(0xFF6F644D))) {
            Column(Modifier.fillMaxWidth().padding(8.dp)) {
                Canvas(Modifier.fillMaxWidth().height(39.dp)) {
                    drawRoundRect(Color(0xFF11191A),cornerRadius=androidx.compose.ui.geometry.CornerRadius(5.dp.toPx()))
                    val path=Path().apply{moveTo(0f,size.height*.5f);for(i in 1..80){val x=size.width*i/80f;lineTo(x,size.height*.5f+sin(i*.34f).toFloat()*size.height*.22f+sin(i*.91f).toFloat()*size.height*.08f)}}
                    drawPath(path,Color(0xFF9FC5A7),style=Stroke(1.4.dp.toPx()))
                }
                Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceEvenly) {
                    listOf("OSC","FILTER","ENV","LFO").forEachIndexed { i,label ->
                        Column(horizontalAlignment=Alignment.CenterHorizontally) {
                            Canvas(Modifier.size(30.dp).clickable{onNote(60+i*2)}){drawCircle(Color(0xFF171716),size.minDimension*.48f);drawCircle(Color(0xFFB9A16F),size.minDimension*.48f,style=Stroke(2.dp.toPx()));drawLine(Color(0xFFE6D4B3),Offset(size.width*.5f,size.height*.16f),Offset(size.width*.5f,size.height*.45f),2.dp.toPx())}
                            Text(label,color=Color(0xFFD5C6A8),fontSize=7.sp)
                        }
                    }
                }
            }
        }
        PianoKeyboard(4,active,{ note, _ -> onNote(note) },{ _ -> })
    }
}

@Composable
private fun PianoKeyboard(octave:Int,activeNote:Int,onNoteDown:(Int,Float)->Unit,onNoteUp:(Int)->Unit) {
    val whiteNotes=listOf(0,2,3,5,7,8,10,12,14,15,17,19,20,22)
        .filter { pianoKeyPitch(octave,it) <= 108 }
    val blackNotes=listOf(1,4,6,9,11,13,16,18,21,23)
        .filter { pianoKeyPitch(octave,it) <= 108 }
    BoxWithConstraints(Modifier.fillMaxWidth().height(158.dp).clip(RoundedCornerShape(9.dp))
        .background(Color(0xFF201B16)).border(2.dp,Color(0xFF9E8052),RoundedCornerShape(9.dp)).padding(4.dp)) {
        val keyWidth=(maxWidth-13.dp)/whiteNotes.size
        Row(Modifier.fillMaxSize(),horizontalArrangement=Arrangement.spacedBy(1.dp)) {
            whiteNotes.forEach { semitone ->
                val note=pianoKeyPitch(octave,semitone)
                Box(Modifier.weight(1f).fillMaxHeight().clip(RoundedCornerShape(bottomStart=4.dp,bottomEnd=4.dp))
                    .background(if(activeNote==note)Color(0xFFD5B77D) else Color(0xFFECE5D8))
                    .pointerInput(note) {
                        awaitEachGesture {
                            val down = awaitFirstDown(requireUnconsumed = false)
                            onNoteDown(note, down.pressure)
                            var stillPressed = true
                            while (stillPressed) {
                                val event = awaitPointerEvent()
                                val change = event.changes.firstOrNull { it.id == down.id }
                                stillPressed = change?.pressed == true
                            }
                            onNoteUp(note)
                        }
                    },contentAlignment=Alignment.BottomCenter) {
                    Text(if(semitone%12==3)"C" else "",color=Color(0xFF51483B),fontSize=8.sp,modifier=Modifier.padding(bottom=6.dp))
                }
            }
        }
        blackNotes.forEach { semitone ->
            val note=pianoKeyPitch(octave,semitone)
            val whiteIndex=when(semitone){1->0;4->2;6->3;9->5;11->6;13->7;16->9;18->10;21->12;else->13}
            Box(Modifier.align(Alignment.TopStart).offset(x=keyWidth*(whiteIndex+.68f))
                .width(keyWidth*.62f).height(maxHeight*.62f).clip(RoundedCornerShape(bottomStart=4.dp,bottomEnd=4.dp))
                .background(if(activeNote==note)Color(0xFFC59A5C) else Color(0xFF171616))
                .border(1.dp,Color(0xFF79694F),RoundedCornerShape(bottomStart=4.dp,bottomEnd=4.dp))
                .pointerInput(note) {
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false)
                        onNoteDown(note, down.pressure)
                        var stillPressed = true
                        while (stillPressed) {
                            val event = awaitPointerEvent()
                            val change = event.changes.firstOrNull { it.id == down.id }
                            stillPressed = change?.pressed == true
                        }
                        onNoteUp(note)
                    }
                })
        }
    }
}

internal fun pianoKeyPitch(octave:Int,semitone:Int):Int = 21 + octave.coerceIn(0,6) * 12 + semitone.coerceIn(0,23)

internal fun guitarFretPitch(openStringMidi:Int,fret:Int):Int = openStringMidi + fret.coerceIn(0,12)

internal fun guitarSfzChannelForStringRow(rowIndex: Int): Int = (7 - rowIndex).coerceIn(2, 7)

internal fun instrumentStringNotes(item:LuoInstrument):List<Int> = when(item.id) {
    "acoustic-guitar" -> listOf(40,45,50,55,59,64)
    "bass-guitar" -> listOf(28,33,38,43,47,52)
    "violin" -> listOf(55,62,69,76)
    "viola" -> listOf(48,55,62,69)
    "cello" -> listOf(36,43,50,57)
    "harp" -> listOf(48,52,55,60,64,67)
    "oud" -> listOf(45,50,55,60,64,69)
    "sitar" -> listOf(38,45,50,55,59,62)
    else -> listOf(52,54,56,58,60,62)
}

private fun instrumentNoteName(midi:Int):String {
    val names=listOf("C","C♯","D","D♯","E","F","F♯","G","G♯","A","A♯","B")
    return names[Math.floorMod(midi,12)]+(midi/12-1)
}

private class LuoInstrumentAudio(private val context: Context) {
    private data class SoundVariant(val id: Int, val rate: Float, val lowVelocity: Int = 1, val highVelocity: Int = 127)

    private val cache = context.cacheDir.resolve("luo-instruments").apply { mkdirs() }
    private var pool: SoundPool? = null
    private val soundIds = mutableMapOf<Int, List<SoundVariant>>()
    private val channelLoader = Executors.newSingleThreadExecutor()
    private var activeInstrumentId: String? = null
    private var activeSampleBank: LuoSfzSampleBank? = null
    private var activeFactoryPack: String? = null
    private var currentGuitarChannel = 0
    private var requestedGuitarChannel = 0
    private data class PendingPluck(val note: Int, val volume: Float, val velocity: Int, val channel: Int)
    private var pendingPluck: PendingPluck? = null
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
                        sampleOwners.containsKey(sampleId) -> {
                            readySamples.add(sampleId)
                            playPendingGuitarNoteIfReady()
                        }
                        sampleId == metronomeSoundId && metronomeSoundId != 0 -> metronomeReady = true
                        else -> completedSamples.add(sampleId)
                    }
                }
            }
        }
        val factoryPack = when (instrument.id) {
            "grand-piano" -> "meta-piano"
            "acoustic-guitar" -> "meta-nylon-guitar"
            else -> null
        }
        val sampleBank = factoryPack?.let { packId ->
            runCatching {
                context.assets.open("luo-instruments/$packId/map.sfz").bufferedReader().use {
                    LuoSfzSampleBank(LuoSfzParser.parse(it.readText()))
                }
            }.getOrNull()
        }
        activeInstrumentId = instrument.id
        activeSampleBank = sampleBank
        activeFactoryPack = factoryPack
        if (instrument.id == "acoustic-guitar" && sampleBank != null && factoryPack != null) {
            currentGuitarChannel = 7
            requestedGuitarChannel = 7
            loadGuitarChannel(next, sampleBank, factoryPack, 7)
            requestedGuitarChannel = 0
        } else {
            for (note in 21..108) {
                val regions = sampleBank?.regionsFor(note).orEmpty()
                val sampledVariants = regions.mapNotNull { region ->
                    val relativeSample = LuoSfzParser.resolveAssetPath(region.sample, region.defaultPath)
                    val assetPath = if (factoryPack != null && relativeSample != null) {
                        "luo-instruments/$factoryPack/$relativeSample"
                    } else null
                    val id = if (assetPath != null) {
                        loadedAssets[assetPath] ?: runCatching {
                            if (assetPath.endsWith(".wavz", ignoreCase = true)) {
                                val cachedSample = cache.resolve(
                                    "factory-${BuildConfig.VERSION_CODE}-${assetPath.replace('/', '_')}.wav"
                                )
                                if (!cachedSample.isFile || cachedSample.length() == 0L) {
                                    val temporary = cache.resolve(cachedSample.name + ".tmp")
                                    context.assets.open(assetPath).use { input ->
                                        GZIPInputStream(input.buffered()).use { decoded ->
                                            temporary.outputStream().buffered().use { output -> decoded.copyTo(output) }
                                        }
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
                    id?.let { SoundVariant(it, sampleBank?.playbackRate(note, region) ?: 1f, region.lowVelocity.coerceAtLeast(1), region.highVelocity) }
                }
                val variants = if (sampledVariants.isNotEmpty()) {
                    sampledVariants
                } else {
                    val file = cache.resolve("${instrument.id}-$note.wav")
                    writeWave(file, synthesize(note, instrument, reverb, chorus, brightness))
                    val id = loadedAssets[file.absolutePath] ?: next.load(file.absolutePath, 1).also {
                        if (it != 0) loadedAssets[file.absolutePath] = it
                    }
                    listOf(SoundVariant(id, 1f, 1, 127))
                }
                soundIds[note] = variants
                variants.forEach { variant ->
                    sampleOwners.getOrPut(variant.id) { mutableSetOf() }.add(note)
                    if (completedSamples.remove(variant.id)) readySamples.add(variant.id)
                }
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
    fun play(note: Int, volume: Float, velocity: Int = 96, channel: Int = 1) {
        val safe = note.coerceIn(21, 108)
        val safeVelocity = velocity.coerceIn(1, 127)
        if (activeInstrumentId == "acoustic-guitar") {
            val safeChannel = channel.coerceIn(2, 7)
            val variants = soundIds[safe].orEmpty()
            val ready = variants.any { it.id in readySamples }
            if (currentGuitarChannel != safeChannel || requestedGuitarChannel == safeChannel || !ready) {
                pendingPluck = PendingPluck(safe, volume, safeVelocity, safeChannel)
                if (currentGuitarChannel != safeChannel && requestedGuitarChannel != safeChannel) {
                    requestGuitarChannel(safeChannel)
                }
                return
            }
            playReadyVariants(safe, volume, safeVelocity, variants)
            return
        }
        playReadyVariants(safe, volume, safeVelocity, soundIds[safe].orEmpty())
    }

    private fun playReadyVariants(note: Int, volume: Float, velocity: Int, variants: List<SoundVariant>) {
        val readyVariants = variants.filter { it.id in readySamples }
        if (readyVariants.isEmpty()) return
        val matchingLayer = readyVariants.filter { velocity in it.lowVelocity..it.highVelocity }
        val selectedLayer = if (matchingLayer.isNotEmpty()) matchingLayer else {
            readyVariants.minByOrNull { variant ->
                val midpoint = (variant.lowVelocity + variant.highVelocity) / 2
                kotlin.math.abs(midpoint - velocity)
            }?.let { listOf(it) }.orEmpty()
        }
        if (selectedLayer.isEmpty()) return
        val index = roundRobinIndexes[note] ?: 0
        val variant = selectedLayer[index % selectedLayer.size]
        roundRobinIndexes[note] = index + 1
        val level = volume.coerceIn(0f, 1f)
        pool?.play(variant.id, level, level, 1, 0, variant.rate)
    }

    @Synchronized
    private fun playPendingGuitarNoteIfReady() {
        val pending = pendingPluck ?: return
        if (activeInstrumentId != "acoustic-guitar" || pending.channel != currentGuitarChannel ||
            requestedGuitarChannel != 0) return
        val variants = soundIds[pending.note].orEmpty()
        if (variants.none { it.id in readySamples }) return
        pendingPluck = null
        playReadyVariants(pending.note, pending.volume, pending.velocity, variants)
    }

    @Synchronized
    private fun requestGuitarChannel(channel: Int) {
        val safeChannel = channel.coerceIn(2, 7)
        if (requestedGuitarChannel == safeChannel) return
        if (currentGuitarChannel == safeChannel && soundIds.isNotEmpty()) return
        val expectedPool = pool ?: return
        val bank = activeSampleBank ?: return
        val pack = activeFactoryPack ?: return
        requestedGuitarChannel = safeChannel
        channelLoader.execute {
            val shouldLoad = synchronized(this) {
                if (pool !== expectedPool || requestedGuitarChannel != safeChannel) {
                    false
                } else {
                    unloadCurrentGuitarSamples(expectedPool)
                    currentGuitarChannel = safeChannel
                    true
                }
            }
            if (!shouldLoad) return@execute
            loadGuitarChannel(expectedPool, bank, pack, safeChannel)
            synchronized(this) {
                if (pool === expectedPool && currentGuitarChannel == safeChannel &&
                    requestedGuitarChannel == safeChannel) {
                    requestedGuitarChannel = 0
                    playPendingGuitarNoteIfReady()
                }
            }
        }
    }

    private fun loadGuitarChannel(
        next: SoundPool,
        bank: LuoSfzSampleBank,
        pack: String,
        channel: Int
    ) {
        for (note in 21..108) {
            val variants = mutableListOf<SoundVariant>()
            for (region in bank.regionsForChannel(note, channel)) {
                val relativeSample = LuoSfzParser.resolveAssetPath(region.sample, region.defaultPath) ?: continue
                val assetPath = "luo-instruments/$pack/$relativeSample"
                val existing = synchronized(this) { loadedAssets[assetPath] }
                val id = existing ?: runCatching {
                    if (assetPath.endsWith(".wavz", ignoreCase = true)) {
                        val cachedSample = cache.resolve(
                            "factory-${BuildConfig.VERSION_CODE}-${assetPath.replace('/', '_')}.wav"
                        )
                        if (!cachedSample.isFile || cachedSample.length() == 0L) {
                            val temporary = cache.resolve(cachedSample.name + ".tmp")
                            context.assets.open(assetPath).use { input ->
                                GZIPInputStream(input.buffered()).use { decoded ->
                                    temporary.outputStream().buffered().use { output -> decoded.copyTo(output) }
                                }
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
                }.getOrNull()?.takeIf { it != 0 }
                if (id != null) {
                    var accepted = false
                    synchronized(this) {
                        if (pool === next && currentGuitarChannel == channel &&
                            requestedGuitarChannel == channel) {
                            loadedAssets[assetPath] = id
                            sampleOwners.getOrPut(id) { mutableSetOf() }.add(note)
                            if (completedSamples.remove(id)) readySamples.add(id)
                            accepted = true
                        }
                    }
                    if (accepted) {
                        variants += SoundVariant(
                            id,
                            bank.playbackRate(note, region),
                            region.lowVelocity.coerceAtLeast(1),
                            region.highVelocity
                        )
                    } else if (existing == null) {
                        next.unload(id)
                        return
                    }
                }
            }
            synchronized(this) {
                if (pool !== next || currentGuitarChannel != channel ||
                    requestedGuitarChannel != channel) return
                if (variants.isNotEmpty()) soundIds[note] = variants
            }
        }
    }

    @Synchronized
    private fun unloadCurrentGuitarSamples(next: SoundPool) {
        val ids = sampleOwners.keys.toSet()
        ids.forEach { next.unload(it) }
        loadedAssets.entries.removeAll { it.value in ids }
        soundIds.clear()
        roundRobinIndexes.clear()
        sampleOwners.clear()
        readySamples.removeAll(ids)
        completedSamples.clear()
    }

    @Synchronized
    fun playMetronome(volume: Float) {
        if (metronomeReady && metronomeSoundId != 0) {
            val level = volume.coerceIn(0f, 1f)
            pool?.play(metronomeSoundId, level, level, 2, 0, 1f)
        }
    }

    @Synchronized
    fun release() {
        releasePool()
        channelLoader.shutdownNow()
    }

    private fun releasePool() {
        pool?.release()
        pool = null
        soundIds.clear()
        roundRobinIndexes.clear()
        sampleOwners.clear()
        readySamples.clear()
        completedSamples.clear()
        loadedAssets.clear()
        activeInstrumentId = null
        activeSampleBank = null
        activeFactoryPack = null
        currentGuitarChannel = 0
        requestedGuitarChannel = 0
        pendingPluck = null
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
            "bass-guitar" -> doubleArrayOf(1.0, 0.36, 0.12, 0.04)
            "violin" -> doubleArrayOf(0.9, 0.72, 0.52, 0.36, 0.24, 0.14)
            "cello" -> doubleArrayOf(1.0, 0.55, 0.32, 0.2, 0.12)
            "oud" -> doubleArrayOf(1.0, 0.76, 0.4, 0.2, 0.11)
            "sitar" -> doubleArrayOf(1.0, 0.84, 0.68, 0.42, 0.26, 0.16)
            "ney" -> doubleArrayOf(1.0, 0.09, 0.025, 0.008)
            "saxophone" -> doubleArrayOf(1.0, 0.68, 0.48, 0.3, 0.2)
            "trumpet" -> doubleArrayOf(0.85, 0.82, 0.7, 0.54, 0.4, 0.26)
            "kalimba" -> doubleArrayOf(1.0, 0.2, 0.56, 0.18, 0.04)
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
