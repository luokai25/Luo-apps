package com.luo.apps

import android.content.ContentUris
import android.graphics.BitmapFactory
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.MediaStore
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import androidx.exifinterface.media.ExifInterface
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.security.MessageDigest
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import org.json.JSONArray
import org.json.JSONObject

internal data class GalleryMemory(
    val uri: Uri, val name: String, val album: String, val mime: String,
    val dateSeconds: Long, val size: Long, val width: Int, val height: Int, val video: Boolean
)
internal data class GalleryGpsCluster(
    val key: String,
    val latitude: Double,
    val longitude: Double,
    val memories: List<GalleryMemory>
)

internal fun galleryGpsClusterKey(latitude: Double, longitude: Double): String {
    require(latitude in -90.0..90.0 && longitude in -180.0..180.0)
    return String.format(Locale.US, "%.2f, %.2f", latitude, longitude)
}

internal data class GalleryAudit(
    val exactDuplicates: List<List<String>>,
    val nearDuplicatePairs: Int,
    val softFocusCandidates: Int,
    val screenshots: List<String>,
    val documents: List<String>,
    val memeClues: List<String>,
    val aiProvenanceClues: List<String>,
    val scanned: Int
)

internal fun galleryTimelineBucket(seconds: Long, level: Int, zone: ZoneId = ZoneId.systemDefault()): String {
    if (seconds <= 0L) return "Undated"
    val date = Instant.ofEpochSecond(seconds).atZone(zone)
    return when (level.coerceIn(0, 2)) {
        0 -> date.year.toString()
        1 -> date.format(DateTimeFormatter.ofPattern("MMMM yyyy", Locale.getDefault()))
        else -> date.format(DateTimeFormatter.ofPattern("d MMMM yyyy", Locale.getDefault()))
    }
}
internal fun galleryContentClues(name: String, album: String, mime: String): Set<String> {
    val n = name.lowercase(Locale.ROOT)
    val a = album.lowercase(Locale.ROOT)
    val m = mime.lowercase(Locale.ROOT)
    return buildSet {
        if ("screenshot" in n || "screenshot" in a) add("Screenshot")
        if ("scan" in n || "document" in n || "document" in a || "pdf" in m || n.endsWith(".tiff")) add("Document")
        if ("meme" in n || "reaction" in n || "funny" in n) add("Meme clue")
    }
}
internal fun galleryConfidence(score: Int): String = when {
    score >= 85 -> "High signal"
    score >= 60 -> "Medium signal"
    else -> "Low signal"
}

private val VisionBg get() = LuoThemeColor(Color(0xFF080B10))
private val VisionPanel get() = LuoThemeColor(Color(0xFF151D28))
private val VisionBlue get() = LuoThemeColor(Color(0xFF8CCBFF))
private val VisionText get() = LuoThemeColor(Color(0xFFE8EDF5))
private val VisionMuted get() = LuoThemeColor(Color(0xFF9CAABD))

class GalleryExperienceActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val authenticated = AppLockLaunchTokenStore.consume(intent.getStringExtra(AppLockActivity.EXTRA_AUTHENTICATION_TOKEN))
        if (AppLockPrefs.isEnabled(this) && !authenticated) {
            startActivity(Intent(this, AppLockActivity::class.java)
                .putExtra(AppLockActivity.EXTRA_TARGET, GalleryExperienceActivity::class.java.simpleName))
            finish()
            return
        }
        setContent {
            MaterialTheme(colorScheme = darkColorScheme(background = VisionBg, surface = VisionPanel, primary = VisionBlue)) {
                LuoGlassBackdrop { GalleryExperienceScreen { finish() } }
            }
        }
    }
}

@Composable
private fun GalleryExperienceScreen(onBack: () -> Unit) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val scope = rememberCoroutineScope()
    val lifecycleOwner = LocalLifecycleOwner.current
    var memories by remember { mutableStateOf<List<GalleryMemory>>(emptyList()) }
    var busy by remember { mutableStateOf(true) }
    var section by remember { mutableStateOf("Timeline") }
    var zoom by remember { mutableIntStateOf(1) }
    var audit by remember { mutableStateOf<GalleryAudit?>(null) }
    var auditing by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf("") }
    var peopleTags by remember { mutableStateOf<Map<String, List<String>>>(emptyMap()) }
    var eventTags by remember { mutableStateOf<Map<String, String>>(emptyMap()) }
    var recipes by remember { mutableStateOf<Map<String, String>>(emptyMap()) }
    var gpsClusters by remember { mutableStateOf<List<GalleryGpsCluster>>(emptyList()) }
    var loadingGps by remember { mutableStateOf(false) }
    var tagTarget by remember { mutableStateOf<GalleryMemory?>(null) }
    var tagText by remember { mutableStateOf("") }
    var eventTarget by remember { mutableStateOf<GalleryMemory?>(null) }
    var eventText by remember { mutableStateOf("") }
    var edgeNavigationTravel by remember { mutableFloatStateOf(0f) }

    LaunchedEffect(Unit) {
        memories = withContext(Dispatchers.IO) { readGalleryMemories(context) }
        peopleTags = loadGalleryPeopleTags(context)
        eventTags = loadGalleryEventTags(context)
        recipes = loadGalleryRecipes(context)
        busy = false
    }
    LaunchedEffect(section) {
        if (section == "Studio") recipes = loadGalleryRecipes(context)
    }
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                recipes = loadGalleryRecipes(context)
                peopleTags = loadGalleryPeopleTags(context)
                eventTags = loadGalleryEventTags(context)
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    val timeline = remember(memories, zoom) {
        memories.groupBy { galleryTimelineBucket(it.dateSeconds, zoom) }
            .toList().sortedByDescending { pair -> pair.second.maxOfOrNull { it.dateSeconds } ?: 0L }
    }
    val albums = remember(memories) { memories.groupBy { it.album.ifBlank { "Unknown album" } }.toList().sortedByDescending { it.second.size } }

    Column(Modifier.fillMaxSize().background(Color.Transparent).padding(horizontal = 15.dp)) {
        Row(Modifier.fillMaxWidth().padding(vertical = 13.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) { Icon(Icons.Rounded.ArrowBack, "Back", tint = VisionText) }
            Column(Modifier.weight(1f)) {
                Text("LIQUID VISION", color = VisionBlue, fontSize = 9.sp, letterSpacing = 2.sp, fontWeight = FontWeight.Bold)
                Text("Living Gallery", color = VisionText, fontSize = 23.sp, fontWeight = FontWeight.SemiBold)
            }
            Text(memories.size.toString() + " items", color = VisionMuted, fontSize = 11.sp)
        }
        Row(Modifier.fillMaxWidth().clip(CircleShape).background(VisionPanel).padding(4.dp)) {
            listOf("Timeline", "Universe", "Intelligence", "Studio").forEach { name ->
                val active = section == name
                Box(Modifier.weight(1f).clip(CircleShape).background(if (active) LuoThemeColor(Color(0xFF29435C)) else Color.Transparent)
                    .clickable { section = name }.padding(vertical = 10.dp), contentAlignment = Alignment.Center) {
                    Text(name, color = if (active) VisionText else VisionMuted, fontSize = 9.sp, fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal)
                }
            }
        }
        Spacer(Modifier.height(12.dp))
        if (busy) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator(color = VisionBlue) }
        } else if (memories.isEmpty()) {
            EmptyVision("Your memories will appear here", "Grant Luo Gallery media access and return to build your timeline.")
        } else {
            AnimatedContent(section, label = "visionSection", transitionSpec = { fadeIn() togetherWith fadeOut() }) { active ->
                when (active) {
                    "Timeline" -> TimelinePanel(timeline, zoom, { zoom = it }) { openMemory(context, it) }
                    "Universe" -> UniversePanel(
                        memories, albums, gpsClusters, loadingGps, peopleTags, eventTags,
                        onLoadGps = {
                            if (!loadingGps) {
                                loadingGps = true
                                scope.launch {
                                    gpsClusters = withContext(Dispatchers.IO) { readGalleryGpsClusters(context, memories.take(1500)) }
                                    loadingGps = false
                                    message = "GPS clusters are calculated locally from available photo metadata."
                                }
                            }
                        },
                        onTag = { memory ->
                            tagTarget = memory
                            tagText = peopleTags[memory.uri.toString()].orEmpty().joinToString(", ")
                        },
                        onTagEvent = { memory ->
                            eventTarget = memory
                            eventText = eventTags[memory.uri.toString()].orEmpty()
                        },
                        onOpen = { openMemory(context, it) }
                    )
                    "Intelligence" -> IntelligencePanel(audit, auditing, {
                        auditing = true
                        scope.launch {
                            audit = withContext(Dispatchers.IO) { auditGallery(context, memories.take(600)) }
                            auditing = false
                            message = "Analysis finished locally. Heuristic clues are not proof."
                        }
                    })
                    else -> StudioPanel(context, memories, recipes) { message = it }
                }
            }
        }
        if (message.isNotBlank()) Text(message, color = VisionMuted, fontSize = 10.sp, modifier = Modifier.padding(vertical = 6.dp))
        Box(Modifier.fillMaxWidth().height(18.dp).pointerInput(section) {
            detectDragGestures(
                onDragStart = { edgeNavigationTravel = 0f },
                onDrag = { change, amount ->
                    edgeNavigationTravel += amount.x
                    if (kotlin.math.abs(edgeNavigationTravel) >= 58.dp.toPx()) {
                        val sections = listOf("Timeline", "Universe", "Intelligence", "Studio")
                        val current = sections.indexOf(section).coerceAtLeast(0)
                        section = sections[(current + if (edgeNavigationTravel < 0f) 1 else -1).coerceIn(0, sections.lastIndex)]
                        edgeNavigationTravel = 0f
                    }
                    change.consume()
                },
                onDragEnd = { edgeNavigationTravel = 0f },
                onDragCancel = { edgeNavigationTravel = 0f }
            )
        }, contentAlignment = Alignment.Center) {
            Box(Modifier.width(42.dp).height(3.dp).clip(CircleShape).background(LuoThemeColor(Color(0x668CCBFF))))
        }
    }
    tagTarget?.let { target ->
        AlertDialog(
            onDismissRequest = { tagTarget = null },
            title = { Text("People in this moment") },
            text = {
                Column {
                    Text("Add names or nicknames separated by commas. Luo does not identify faces automatically; these labels remain on this device.", color = VisionMuted, fontSize = 12.sp)
                    OutlinedTextField(value = tagText, onValueChange = { tagText = it }, modifier = Modifier.fillMaxWidth().padding(top = 10.dp), placeholder = { Text("e.g. Alex, Sam") })
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    val names = tagText.split(",").map { it.trim().take(48) }.filter { it.isNotBlank() }.distinct().take(20)
                    saveGalleryPeopleTags(context, target.uri.toString(), names)
                    peopleTags = loadGalleryPeopleTags(context)
                    tagTarget = null
                    message = "People labels saved locally."
                }) { Text("Save labels") }
            },
            dismissButton = { TextButton(onClick = { tagTarget = null }) { Text("Cancel") } }
        )
    }
    eventTarget?.let { target ->
        AlertDialog(
            onDismissRequest = { eventTarget = null; eventText = "" },
            title = { Text("Add this moment to an event") },
            text = {
                Column {
                    Text("Use a name such as Birthday, Graduation, Family trip or Eid. Event labels stay on this device.", color = VisionMuted, fontSize = 12.sp)
                    OutlinedTextField(value = eventText, onValueChange = { eventText = it.take(64) },
                        modifier = Modifier.fillMaxWidth().padding(top = 10.dp), singleLine = true,
                        placeholder = { Text("Event name") })
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    saveGalleryEventTag(context, target.uri.toString(), eventText)
                    eventTags = loadGalleryEventTags(context)
                    eventTarget = null
                    eventText = ""
                    message = "Event label saved locally."
                }) { Text("Save event") }
            },
            dismissButton = { TextButton(onClick = { eventTarget = null; eventText = "" }) { Text("Cancel") } }
        )
    }
}

@Composable
private fun TimelinePanel(groups: List<Pair<String, List<GalleryMemory>>>, zoom: Int, onZoom: (Int) -> Unit, onOpen: (GalleryMemory) -> Unit) {
    Column(Modifier.fillMaxSize()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Your life, in moments", color = VisionText, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
                Text("Move between years, months and days.", color = VisionMuted, fontSize = 10.sp)
            }
            listOf("Year", "Month", "Day").forEachIndexed { index, label ->
                TextButton(onClick = { onZoom(index) }, contentPadding = PaddingValues(horizontal = 5.dp)) {
                    Text(label, color = if (zoom == index) VisionBlue else VisionMuted, fontSize = 10.sp)
                }
            }
        }
        LazyColumn(
            modifier = Modifier.pointerInput(zoom) {
                detectTransformGestures { _, _, zoomChange, _ ->
                    if (zoomChange < 0.92f) onZoom((zoom + 1).coerceAtMost(2))
                    else if (zoomChange > 1.08f) onZoom((zoom - 1).coerceAtLeast(0))
                }
            },
            verticalArrangement = Arrangement.spacedBy(13.dp),
            contentPadding = PaddingValues(bottom = 22.dp)
        ) {
            groups.forEach { pair ->
                item(key = "date-" + pair.first) {
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 6.dp)) {
                        Box(Modifier.size(7.dp).clip(CircleShape).background(VisionBlue))
                        Text(pair.first.uppercase(Locale.getDefault()), color = VisionText, fontSize = 10.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.sp, modifier = Modifier.padding(start = 8.dp))
                        Spacer(Modifier.weight(1f))
                        Text(pair.second.size.toString() + " moments", color = VisionMuted, fontSize = 9.sp)
                    }
                }
                item(key = "tiles-" + pair.first) {
                    val count = if (zoom == 0) 3 else 4
                    androidx.compose.foundation.lazy.grid.LazyVerticalGrid(
                        columns = androidx.compose.foundation.lazy.grid.GridCells.Fixed(count),
                        modifier = Modifier.fillMaxWidth().heightIn(max = 640.dp),
                        userScrollEnabled = false,
                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                        verticalArrangement = Arrangement.spacedBy(5.dp)
                    ) {
                        items(pair.second.size) { index ->
                            val memory = pair.second[index]
                            Box(Modifier.aspectRatio(1f).clip(RoundedCornerShape(9.dp)).clickable { onOpen(memory) }) {
                                AsyncImage(memory.uri, memory.name, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                                if (memory.video) Icon(Icons.Rounded.PlayCircle, null, tint = Color.White, modifier = Modifier.align(Alignment.BottomEnd).padding(4.dp))
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun UniversePanel(
    memories: List<GalleryMemory>,
    albums: List<Pair<String, List<GalleryMemory>>>,
    gpsClusters: List<GalleryGpsCluster>,
    loadingGps: Boolean,
    peopleTags: Map<String, List<String>>,
    eventTags: Map<String, String>,
    onLoadGps: () -> Unit,
    onTag: (GalleryMemory) -> Unit,
    onTagEvent: (GalleryMemory) -> Unit,
    onOpen: (GalleryMemory) -> Unit
) {
    val times = remember(memories) { memories.groupBy { galleryTimelineBucket(it.dateSeconds, 1) }.toList().sortedByDescending { it.second.size } }
    val byUri = remember(memories) { memories.associateBy { it.uri.toString() } }
    val people = remember(peopleTags) {
        peopleTags.entries.flatMap { (uri, names) -> names.map { it to uri } }
            .groupBy({ it.first }, { it.second }).toList().sortedByDescending { it.second.size }
    }
    val events = remember(eventTags) {
        eventTags.entries.filter { it.value.isNotBlank() }.groupBy({ it.value }, { it.key })
            .toList().sortedByDescending { it.second.size }
    }
    Column(Modifier.fillMaxSize()) {
        Text("Memory Universe", color = VisionText, fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
        Text("A private map of time, places, albums and people you choose to label. GPS is read locally; no face recognition or location upload.", color = VisionMuted, fontSize = 10.sp, modifier = Modifier.padding(top = 3.dp, bottom = 10.dp))
        LazyColumn(verticalArrangement = Arrangement.spacedBy(9.dp), contentPadding = PaddingValues(bottom = 20.dp)) {
            item {
                Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(17.dp)).background(VisionPanel).padding(14.dp)) {
                    Text("MEMORY CONSTELLATION", color = VisionBlue, fontSize = 9.sp, letterSpacing = 1.6.sp)
                    Row(Modifier.fillMaxWidth().padding(vertical = 12.dp), horizontalArrangement = Arrangement.SpaceEvenly, verticalAlignment = Alignment.CenterVertically) {
                        UniverseOrb(times.size.toString(), "time clusters")
                        Icon(Icons.Rounded.Hub, null, tint = VisionBlue, modifier = Modifier.size(26.dp))
                        UniverseOrb(albums.size.toString(), "albums")
                        Icon(Icons.Rounded.PhotoLibrary, null, tint = VisionBlue, modifier = Modifier.size(24.dp))
                        UniverseOrb(memories.size.toString(), "moments")
                    }
                }
            }
            item { Text("TIME WORLDS", color = VisionBlue, fontSize = 9.sp, letterSpacing = 1.5.sp) }
            items(times.take(40), key = { "time-" + it.first }) { (label, items) -> UniverseNode(label, items.size.toString() + " moments", items.firstOrNull(), onOpen) }
            item { Text("PLACE WORLDS", color = VisionBlue, fontSize = 9.sp, letterSpacing = 1.5.sp, modifier = Modifier.padding(top = 7.dp)) }
            item {
                OutlinedButton(onClick = onLoadGps, enabled = !loadingGps, modifier = Modifier.fillMaxWidth()) {
                    if (loadingGps) CircularProgressIndicator(Modifier.size(15.dp), strokeWidth = 2.dp)
                    else Icon(Icons.Rounded.Place, null)
                    Spacer(Modifier.width(7.dp))
                    Text(if (loadingGps) "Reading local GPS metadata…" else if (gpsClusters.isEmpty()) "Build GPS memory clusters" else "Refresh GPS clusters")
                }
            }
            if (gpsClusters.isEmpty() && !loadingGps) item {
                Text("Only photos containing GPS metadata appear here. Coordinates are rounded to approximate clusters; no map service or reverse geocoder is contacted.", color = VisionMuted, fontSize = 10.sp)
            }
            items(gpsClusters, key = { "gps-" + it.key }) { cluster ->
                UniverseNode("Near ${cluster.key}", "${cluster.memories.size} geotagged moments · approximate", cluster.memories.firstOrNull(), onOpen)
            }
            item { Text("EVENT WORLDS", color = VisionBlue, fontSize = 9.sp, letterSpacing = 1.5.sp, modifier = Modifier.padding(top = 7.dp)) }
            if (events.isEmpty()) item { Text("Add event names to moments to build your own event constellation.", color = VisionMuted, fontSize = 10.sp) }
            items(events, key = { "event-" + it.first }) { (name, eventUris) ->
                UniverseNode(name, eventUris.size.toString() + " event moments", eventUris.firstNotNullOfOrNull { byUri[it] }, onOpen)
            }
            item { Text("PEOPLE WORLDS", color = VisionBlue, fontSize = 9.sp, letterSpacing = 1.5.sp, modifier = Modifier.padding(top = 7.dp)) }
            if (people.isEmpty()) item { Text("No people labels yet. Choose a moment below and add names manually.", color = VisionMuted, fontSize = 10.sp) }
            items(people, key = { "person-" + it.first }) { (name, uris) ->
                UniverseNode(name, "${uris.size} tagged moments", uris.firstNotNullOfOrNull { byUri[it] }, onOpen)
            }
            item {
                Text("TAG A MOMENT", color = VisionBlue, fontSize = 9.sp, letterSpacing = 1.5.sp, modifier = Modifier.padding(top = 7.dp, bottom = 4.dp))
                androidx.compose.foundation.lazy.LazyRow(horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                    items(memories.filterNot { it.video }.take(40), key = { "tag-" + it.uri }) { memory ->
                        Box(Modifier.size(68.dp).clip(RoundedCornerShape(10.dp)).clickable { onTag(memory) }) {
                            AsyncImage(memory.uri, memory.name, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                            Icon(Icons.Rounded.PersonAdd, null, tint = Color.White, modifier = Modifier.align(Alignment.BottomEnd).padding(4.dp))
                        }
                    }
                }
            }
            item {
                Text("TAG AN EVENT", color = VisionBlue, fontSize = 9.sp, letterSpacing = 1.5.sp, modifier = Modifier.padding(top = 7.dp, bottom = 4.dp))
                androidx.compose.foundation.lazy.LazyRow(horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                    items(memories.filterNot { it.video }.take(40), key = { "event-tag-" + it.uri }) { memory ->
                        Box(Modifier.size(68.dp).clip(RoundedCornerShape(10.dp)).clickable { onTagEvent(memory) }) {
                            AsyncImage(memory.uri, memory.name, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                            Icon(Icons.Rounded.Event, null, tint = Color.White, modifier = Modifier.align(Alignment.BottomEnd).padding(4.dp))
                        }
                    }
                }
            }
            item { Text("ALBUM WORLDS", color = VisionBlue, fontSize = 9.sp, letterSpacing = 1.5.sp, modifier = Modifier.padding(top = 7.dp)) }
            items(albums.take(40), key = { "album-" + it.first }) { (label, items) -> UniverseNode(label, items.size.toString() + " items", items.firstOrNull(), onOpen) }
        }
    }
}
@Composable
private fun UniverseOrb(value: String, label: String) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Text(value, color = VisionText, fontSize = 19.sp, fontWeight = FontWeight.Light)
        Text(label, color = VisionMuted, fontSize = 8.sp)
    }
}
@Composable
private fun UniverseNode(title: String, detail: String, preview: GalleryMemory?, onOpen: (GalleryMemory) -> Unit) {
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(VisionPanel).clickable { preview?.let(onOpen) }.padding(9.dp), verticalAlignment = Alignment.CenterVertically) {
        if (preview != null) AsyncImage(preview.uri, null, Modifier.size(50.dp).clip(RoundedCornerShape(9.dp)), contentScale = ContentScale.Crop)
        Column(Modifier.weight(1f).padding(start = 10.dp)) {
            Text(title, color = VisionText, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
            Text(detail, color = VisionMuted, fontSize = 10.sp)
        }
        Icon(Icons.Rounded.ChevronRight, null, tint = VisionMuted)
    }
}

@Composable
private fun IntelligencePanel(result: GalleryAudit?, busy: Boolean, onAnalyze: () -> Unit) {
    Column(Modifier.fillMaxSize()) {
        Text("Photo intelligence", color = VisionText, fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
        Text("Runs locally. Exact hashes are definitive for file bytes; content and provenance labels are metadata clues.", color = VisionMuted, fontSize = 10.sp, modifier = Modifier.padding(top = 3.dp, bottom = 12.dp))
        Button(onClick = onAnalyze, enabled = !busy, modifier = Modifier.fillMaxWidth()) {
            if (busy) CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
            else Icon(Icons.Rounded.AutoAwesome, null)
            Text(if (busy) "Scanning on device…" else "Analyze up to 600 items", modifier = Modifier.padding(start = 8.dp))
        }
        if (result == null) EmptyVision("Understand your library", "Detect byte-identical files and surface screenshot, document, meme-name and AI-software clues.")
        else LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp), contentPadding = PaddingValues(top = 12.dp, bottom = 20.dp)) {
            item { AuditCard("Exact duplicate groups", result.exactDuplicates.size.toString(), "SHA-256 byte matches · high confidence") }
            item { AuditCard("Near-duplicate pairs", result.nearDuplicatePairs.toString(), "Perceptual hash · review before deleting") }
            item { AuditCard("Soft-focus candidates", result.softFocusCandidates.toString(), "Low edge-detail heuristic · may include intentionally soft scenes") }
            item { AuditCard("Screenshot clues", result.screenshots.size.toString(), "Filename or album labels · medium/low confidence") }
            item { AuditCard("Document clues", result.documents.size.toString(), "Name, folder and MIME type") }
            item { AuditCard("Meme filename clues", result.memeClues.size.toString(), "Not visual meme recognition") }
            item { AuditCard("Possible AI provenance", result.aiProvenanceClues.size.toString(), "Software/description markers only · not AI detection") }
            item { Text("Scanned " + result.scanned + " items. Similar-looking photos and blur scoring are not included in this first local pass.", color = VisionMuted, fontSize = 10.sp) }
        }
    }
}
@Composable
private fun AuditCard(title: String, count: String, note: String) {
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(13.dp)).background(VisionPanel).padding(13.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title, color = VisionText, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
            Text(note, color = VisionMuted, fontSize = 9.sp)
        }
        Text(count, color = VisionBlue, fontSize = 22.sp)
    }
}

@Composable
private fun StudioPanel(context: Context, memories: List<GalleryMemory>, recipes: Map<String, String>, onStatus: (String) -> Unit) {
    val photos = memories.filterNot { it.video }
    val videos = memories.filter { it.video }
    var chosen by remember { mutableStateOf<GalleryMemory?>(photos.firstOrNull()) }
    fun openPhoto(memory: GalleryMemory, recipe: String? = null) {
        val intent = Intent(context, GalleryPhotoEditorActivity::class.java).setData(memory.uri)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        recipe?.let { intent.putExtra(GalleryPhotoEditorActivity.EXTRA_RECIPE_JSON, it) }
        context.startActivity(intent)
    }
    Column(Modifier.fillMaxSize()) {
        Text("Professional Studio", color = VisionText, fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
        Text("Edit non-destructively, save a real recipe from the editor, and apply it to another photo.", color = VisionMuted, fontSize = 10.sp, modifier = Modifier.padding(top = 3.dp, bottom = 10.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            StudioAction("Photo Studio", "Crop · HSL · curves · masks", Icons.Rounded.Tune, Modifier.weight(1f)) {
                chosen?.let { openPhoto(it) } ?: onStatus("Choose a photo below.")
            }
            StudioAction("Video Studio", "Timeline · clips · audio", Icons.Rounded.Movie, Modifier.weight(1f)) {
                videos.firstOrNull()?.let { context.startActivity(Intent(context, GalleryVideoEditorActivity::class.java).setData(it.uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)) }
                    ?: onStatus("No video is available.")
            }
        }
        Spacer(Modifier.height(8.dp))
        StudioAction("Luo Paint", "Open the layered creative canvas", Icons.Rounded.Brush, Modifier.fillMaxWidth()) {
            chosen?.let { memory ->
                val paintIntent = if (AppLockPrefs.isEnabled(context)) {
                    Intent(context, AppLockActivity::class.java)
                        .putExtra(AppLockActivity.EXTRA_TARGET, "LuoPaintActivity")
                        .putExtra(LuoPaintActivity.EXTRA_SOURCE_IMAGE_URI, memory.uri.toString())
                } else {
                    Intent(context, LuoPaintActivity::class.java).putExtra(LuoPaintActivity.EXTRA_SOURCE_IMAGE_URI, memory.uri.toString())
                }
                paintIntent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                context.startActivity(paintIntent)
            }
        }
        Spacer(Modifier.height(8.dp))
        StudioAction("Private collection · Luo Vault", "Encrypted storage and recovery", Icons.Rounded.Lock, Modifier.fillMaxWidth()) {
            chosen?.let { VaultIntents.openUris(context, listOf(it.uri)) } ?: onStatus("Choose a photo to secure in Luo Vault.")
        }
        Text("REAL EDIT RECIPES", color = VisionBlue, fontSize = 9.sp, letterSpacing = 1.5.sp, modifier = Modifier.padding(top = 14.dp, bottom = 5.dp))
        if (recipes.isEmpty()) {
            Text("No recipes saved yet. Open Photo Studio, tune the image, then choose Save recipe.", color = VisionMuted, fontSize = 10.sp)
        } else {
            recipes.toSortedMap().forEach { (name, json) ->
                Row(Modifier.fillMaxWidth().padding(vertical = 3.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(name, color = VisionText, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                        Text("Stored adjustment values · tap Apply to use on the selected photo", color = VisionMuted, fontSize = 9.sp)
                    }
                    TextButton(onClick = {
                        chosen?.let { openPhoto(it, json) } ?: onStatus("Choose a photo below.")
                    }) { Text("Apply") }
                }
            }
        }
        Text("Choose a photo", color = VisionBlue, fontSize = 9.sp, letterSpacing = 1.5.sp, modifier = Modifier.padding(top = 12.dp, bottom = 7.dp))
        androidx.compose.foundation.lazy.LazyRow(horizontalArrangement = Arrangement.spacedBy(7.dp)) {
            items(photos.take(100), key = { it.uri.toString() }) { photo ->
                AsyncImage(photo.uri, photo.name, Modifier.size(72.dp).clip(RoundedCornerShape(10.dp))
                    .clickable { chosen = photo }, contentScale = ContentScale.Crop)
            }
        }
        Text("RAW decoding depends on the device and source format. Pixel edits export a processed copy; source files remain unchanged. Content-aware removal and background replacement are not represented as active until a dedicated on-device model is integrated.", color = VisionMuted, fontSize = 10.sp, lineHeight = 15.sp, modifier = Modifier.padding(top = 12.dp))
    }
}
@Composable
private fun StudioAction(title: String, subtitle: String, icon: androidx.compose.ui.graphics.vector.ImageVector, modifier: Modifier, onClick: () -> Unit) {
    Row(modifier.clip(RoundedCornerShape(14.dp)).background(VisionPanel).clickable(onClick = onClick).padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, null, tint = VisionBlue)
        Column(Modifier.weight(1f).padding(start = 9.dp)) {
            Text(title, color = VisionText, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
            Text(subtitle, color = VisionMuted, fontSize = 9.sp)
        }
        Icon(Icons.Rounded.ChevronRight, null, tint = VisionMuted)
    }
}
@Composable
private fun EmptyVision(title: String, subtitle: String) {
    Column(Modifier.fillMaxWidth().padding(22.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Icon(Icons.Rounded.AutoAwesome, null, tint = VisionBlue, modifier = Modifier.size(34.dp))
        Text(title, color = VisionText, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(top = 8.dp))
        Text(subtitle, color = VisionMuted, fontSize = 10.sp, lineHeight = 15.sp, modifier = Modifier.padding(top = 5.dp))
    }
}

private fun loadGalleryRecipes(context: Context): Map<String, String> = runCatching {
    val json = JSONObject(context.getSharedPreferences("luo_gallery_recipes", Context.MODE_PRIVATE).getString("recipes", "{}").orEmpty())
    json.keys().asSequence().mapNotNull { key -> json.optString(key).takeIf { it.isNotBlank() }?.let { key to it } }.toMap()
}.getOrDefault(emptyMap())

private fun loadGalleryPeopleTags(context: Context): Map<String, List<String>> = runCatching {
    val json = JSONObject(context.getSharedPreferences("luo_gallery_people", Context.MODE_PRIVATE).getString("tags", "{}").orEmpty())
    json.keys().asSequence().mapNotNull { uri ->
        val array = json.optJSONArray(uri) ?: return@mapNotNull null
        uri to (0 until array.length()).mapNotNull { array.optString(it).takeIf { value -> value.isNotBlank() } }
    }.toMap()
}.getOrDefault(emptyMap())

private fun saveGalleryPeopleTags(context: Context, uri: String, names: List<String>) {
    val prefs = context.getSharedPreferences("luo_gallery_people", Context.MODE_PRIVATE)
    val json = runCatching { JSONObject(prefs.getString("tags", "{}").orEmpty()) }.getOrDefault(JSONObject())
    if (names.isEmpty()) json.remove(uri) else json.put(uri, JSONArray(names.take(20)))
    prefs.edit().putString("tags", json.toString()).apply()
}

internal fun normalizeGalleryEventLabel(value: String): String =
    value.trim().replace(Regex("\\s+"), " ").take(64)

private fun loadGalleryEventTags(context: Context): Map<String, String> = runCatching {
    val json = JSONObject(context.getSharedPreferences("luo_gallery_events", Context.MODE_PRIVATE).getString("tags", "{}").orEmpty())
    json.keys().asSequence().mapNotNull { uri ->
        normalizeGalleryEventLabel(json.optString(uri)).takeIf { it.isNotBlank() }?.let { uri to it }
    }.toMap()
}.getOrDefault(emptyMap())

private fun saveGalleryEventTag(context: Context, uri: String, name: String) {
    val prefs = context.getSharedPreferences("luo_gallery_events", Context.MODE_PRIVATE)
    val json = runCatching { JSONObject(prefs.getString("tags", "{}").orEmpty()) }.getOrDefault(JSONObject())
    val normalized = normalizeGalleryEventLabel(name)
    if (normalized.isBlank()) json.remove(uri) else json.put(uri, normalized)
    prefs.edit().putString("tags", json.toString()).apply()
}

private fun readGalleryGpsClusters(context: Context, memories: List<GalleryMemory>): List<GalleryGpsCluster> {
    val located = mutableListOf<Triple<GalleryMemory, Double, Double>>()
    memories.filterNot { it.video }.forEach { memory ->
        runCatching {
            context.contentResolver.openInputStream(memory.uri)?.use { stream ->
                val coords = FloatArray(2)
                if (ExifInterface(stream).getLatLong(coords) && coords[0].isFinite() && coords[1].isFinite() &&
                    coords[0] in -90f..90f && coords[1] in -180f..180f) {
                    located += Triple(memory, coords[0].toDouble(), coords[1].toDouble())
                }
            }
        }
    }
    return located.groupBy { (_, lat, lon) -> galleryGpsClusterKey(lat, lon) }
        .map { (key, items) ->
            GalleryGpsCluster(key, items.map { it.second }.average(), items.map { it.third }.average(), items.map { it.first })
        }.sortedByDescending { it.memories.size }
}

private fun openMemory(context: Context, memory: GalleryMemory) {
    context.startActivity(Intent(context, if (memory.video) GalleryVideoEditorActivity::class.java else GalleryPhotoEditorActivity::class.java)
        .setData(memory.uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION))
}

private fun readGalleryMemories(context: Context): List<GalleryMemory> {
    val found = mutableListOf<GalleryMemory>()
    val columns = arrayOf(
        MediaStore.MediaColumns._ID, MediaStore.MediaColumns.DISPLAY_NAME, MediaStore.MediaColumns.DATE_ADDED,
        "datetaken", MediaStore.MediaColumns.MIME_TYPE, MediaStore.MediaColumns.SIZE,
        MediaStore.MediaColumns.WIDTH, MediaStore.MediaColumns.HEIGHT, "bucket_display_name"
    )
    val sources = listOf(
        Pair(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, false),
        Pair(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, true)
    )
    sources.forEach { source ->
        runCatching {
            context.contentResolver.query(source.first, columns, null, null, MediaStore.MediaColumns.DATE_ADDED + " DESC")?.use { cursor ->
                val id = cursor.getColumnIndexOrThrow(MediaStore.MediaColumns._ID)
                val name = cursor.getColumnIndex(MediaStore.MediaColumns.DISPLAY_NAME)
                val added = cursor.getColumnIndex(MediaStore.MediaColumns.DATE_ADDED)
                val taken = cursor.getColumnIndex(MediaStore.MediaColumns.DATE_TAKEN)
                val mime = cursor.getColumnIndex(MediaStore.MediaColumns.MIME_TYPE)
                val size = cursor.getColumnIndex(MediaStore.MediaColumns.SIZE)
                val width = cursor.getColumnIndex(MediaStore.MediaColumns.WIDTH)
                val height = cursor.getColumnIndex(MediaStore.MediaColumns.HEIGHT)
                val album = cursor.getColumnIndex(MediaStore.MediaColumns.BUCKET_DISPLAY_NAME)
                while (cursor.moveToNext()) {
                    val takenMs = if (taken >= 0 && !cursor.isNull(taken)) cursor.getLong(taken) else 0L
                    val addedSec = if (added >= 0 && !cursor.isNull(added)) cursor.getLong(added) else 0L
                    val folder = if (album >= 0) cursor.getString(album).orEmpty() else ""
                    found += GalleryMemory(
                        ContentUris.withAppendedId(source.first, cursor.getLong(id)),
                        if (name >= 0) cursor.getString(name).orEmpty() else "Untitled",
                        folder.ifBlank { "Unknown album" },
                        if (mime >= 0) cursor.getString(mime).orEmpty() else "",
                        if (takenMs > 0) takenMs / 1000L else addedSec,
                        if (size >= 0) cursor.getLong(size) else 0L,
                        if (width >= 0) cursor.getInt(width) else 0,
                        if (height >= 0) cursor.getInt(height) else 0,
                        source.second
                    )
                }
            }
        }
    }
    return found.distinctBy { it.uri.toString() }.sortedByDescending { it.dateSeconds }
}

private fun auditGallery(context: Context, memories: List<GalleryMemory>): GalleryAudit {
    val hashGroups = linkedMapOf<String, MutableList<String>>()
    val visualHashes = mutableListOf<Long>()
    val screenshots = mutableListOf<String>()
    val documents = mutableListOf<String>()
    val memes = mutableListOf<String>()
    val ai = mutableListOf<String>()
    var softFocus = 0
    memories.forEach { memory ->
        val clues = galleryContentClues(memory.name, memory.album, memory.mime)
        if ("Screenshot" in clues) screenshots += memory.uri.toString()
        if ("Document" in clues) documents += memory.uri.toString()
        if ("Meme clue" in clues) memes += memory.uri.toString()
        val exifText = if (!memory.video) runCatching {
            context.contentResolver.openInputStream(memory.uri)?.use { stream ->
                val exif = ExifInterface(stream)
                listOfNotNull(exif.getAttribute(ExifInterface.TAG_SOFTWARE),
                    exif.getAttribute(ExifInterface.TAG_IMAGE_DESCRIPTION),
                    exif.getAttribute(ExifInterface.TAG_MAKE),
                    exif.getAttribute(ExifInterface.TAG_MODEL)).joinToString(" ")
            }.orEmpty()
        }.getOrDefault("") else ""
        val text = (memory.name + " " + memory.album + " " + exifText).lowercase(Locale.ROOT)
        if (listOf("midjourney", "stable diffusion", "dall-e", "firefly", "comfyui", "ai generated", "flux", "imagen").any { it in text }) ai += memory.uri.toString()
        runCatching {
            context.contentResolver.openInputStream(memory.uri)?.use { input ->
                val digest = MessageDigest.getInstance("SHA-256")
                val buffer = ByteArray(24 * 1024)
                var total = 0L
                while (true) {
                    val count = input.read(buffer)
                    if (count < 0) break
                    total += count
                    if (total > 64L * 1024L * 1024L) throw IllegalStateException("Skip very large item")
                    digest.update(buffer, 0, count)
                }
                if (total > 0) {
                    val key = digest.digest().joinToString("") { "%02x".format(it) }
                    hashGroups.getOrPut(key) { mutableListOf() }.add(memory.uri.toString())
                }
            }
        }
        if (!memory.video && memory.mime.startsWith("image/")) {
            runCatching { analyzeVisualThumbnail(context, memory.uri) }.getOrNull()?.let { visual ->
                visualHashes += visual.first
                if (visual.second) softFocus++
            }
        }
    }
    var nearPairs = 0
    for (i in visualHashes.indices) for (j in i + 1 until visualHashes.size) {
        if (java.lang.Long.bitCount(visualHashes[i] xor visualHashes[j]) <= 4) nearPairs++
    }
    return GalleryAudit(hashGroups.values.filter { it.size > 1 }.map { it.toList() }, nearPairs, softFocus,
        screenshots, documents, memes, ai, memories.size)
}

private fun analyzeVisualThumbnail(context: Context, uri: Uri): Pair<Long, Boolean> {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
    if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return 0L to false
    var sample = 1
    while (maxOf(bounds.outWidth, bounds.outHeight) / sample > 96) sample *= 2
    val bitmap = context.contentResolver.openInputStream(uri)?.use {
        BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = sample })
    } ?: return 0L to false
    try {
        val values = IntArray(64)
        var sum = 0L
        for (y in 0 until 8) for (x in 0 until 8) {
            val px = ((x + 0.5f) * bitmap.width / 8f).toInt().coerceIn(0, bitmap.width - 1)
            val py = ((y + 0.5f) * bitmap.height / 8f).toInt().coerceIn(0, bitmap.height - 1)
            val pixel = bitmap.getPixel(px, py)
            val gray = (android.graphics.Color.red(pixel) * 299 + android.graphics.Color.green(pixel) * 587 +
                android.graphics.Color.blue(pixel) * 114) / 1000
            values[y * 8 + x] = gray
            sum += gray
        }
        val average = (sum / 64).toInt()
        var hash = 0L
        values.forEachIndexed { index, value -> if (value >= average) hash = hash or (1L shl index) }
        var edgeSum = 0L
        var edgeCount = 0
        for (y in 0 until 8) for (x in 0 until 8) {
            val value = values[y * 8 + x]
            if (x < 7) { edgeSum += kotlin.math.abs(value - values[y * 8 + x + 1]); edgeCount++ }
            if (y < 7) { edgeSum += kotlin.math.abs(value - values[(y + 1) * 8 + x]); edgeCount++ }
        }
        val meanEdge = if (edgeCount == 0) 0f else edgeSum.toFloat() / edgeCount
        return hash to (meanEdge < 7f)
    } finally {
        bitmap.recycle()
    }
}
