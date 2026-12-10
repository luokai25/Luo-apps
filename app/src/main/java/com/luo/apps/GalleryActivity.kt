package com.luo.apps

import android.Manifest
import android.app.Activity
import android.app.RecoverableSecurityException
import android.content.Intent
import android.provider.DocumentsContract
import android.widget.Toast
import android.widget.MediaController
import android.widget.VideoView
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.MediaStore
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Brush
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import coil.compose.AsyncImage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter

private val GalleryBg = Color(0xFF090B10)
private val GallerySilver = Color(0xFFE9EDF4)
private val GalleryMuted = Color(0xFFA3ADBA)

private data class GalleryEntry(val uri: Uri, val name: String, val video: Boolean, val date: Long, val album: String, val durationMs: Long)

class GalleryActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            MaterialTheme(colorScheme = darkColorScheme(background = GalleryBg, surface = Color(0xFF171B22), primary = GallerySilver)) {
                LuoGalleryScreen(onClose = { finish() })
            }
        }
    }
}

@Composable
private fun LuoGalleryScreen(onClose: () -> Unit) {
    val context = androidx.compose.ui.platform.LocalContext.current
    var entries by remember { mutableStateOf<List<GalleryEntry>>(emptyList()) }
    var selected by remember { mutableStateOf<GalleryEntry?>(null) }
    var multiSelectMode by remember { mutableStateOf(false) }
    var selectedUris by remember { mutableStateOf<Set<String>>(emptySet()) }
    var deleteConfirmation by remember { mutableStateOf<GalleryEntry?>(null) }
    var pendingDelete by remember { mutableStateOf<GalleryEntry?>(null) }
    var bulkDeleteConfirmation by remember { mutableStateOf(false) }
    var pendingBulkDeleteUris by remember { mutableStateOf<List<String>>(emptyList()) }
    var filter by remember { mutableStateOf("ALL") }
    var selectedAlbum by remember { mutableStateOf("ALL") }
    var searchText by remember { mutableStateOf("") }
    var sortOrder by remember { mutableStateOf("NEWEST") }
    var favoriteUris by remember { mutableStateOf<Set<String>>(emptySet()) }
    var refreshTick by remember { mutableIntStateOf(0) }
    LaunchedEffect(Unit) {
        favoriteUris = context.getSharedPreferences("luo_gallery", android.content.Context.MODE_PRIVATE)
            .getStringSet("favorites", emptySet()).orEmpty().toSet()
    }
    fun toggleFavorite(uri: Uri) {
        val key = uri.toString()
        val updated = if (key in favoriteUris) favoriteUris - key else favoriteUris + key
        favoriteUris = updated
        context.getSharedPreferences("luo_gallery", android.content.Context.MODE_PRIVATE)
            .edit().putStringSet("favorites", updated.toSet()).apply()
    }
    var permissionGranted by remember {
        mutableStateOf(hasGalleryPermission(context))
    }
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                permissionGranted = hasGalleryPermission(context)
                refreshTick++
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    var loading by remember { mutableStateOf(false) }
    var loadError by remember { mutableStateOf<String?>(null) }
    val permissionRequest = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        permissionGranted = hasGalleryPermission(context)
    }
    val deleteIntentLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            val deletedKeys = pendingBulkDeleteUris.toSet()
            if (deletedKeys.isNotEmpty()) {
                val updatedFavorites = favoriteUris - deletedKeys
                favoriteUris = updatedFavorites
                context.getSharedPreferences("luo_gallery", android.content.Context.MODE_PRIVATE)
                    .edit().putStringSet("favorites", updatedFavorites).apply()
                selectedUris = emptySet()
                multiSelectMode = false
                Toast.makeText(context, "${deletedKeys.size} items deleted", Toast.LENGTH_SHORT).show()
            } else {
                selected = null
                Toast.makeText(context, "Media deleted", Toast.LENGTH_SHORT).show()
            }
            refreshTick++
        }
        pendingBulkDeleteUris = emptyList()
        pendingDelete = null
    }
    val legacyWritePermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        val item = pendingDelete
        if (granted && item != null) {
            runCatching { context.contentResolver.delete(item.uri, null, null) > 0 }
                .onSuccess { deleted ->
                    if (deleted) {
                        selected = null
                        refreshTick++
                        Toast.makeText(context, "Media deleted", Toast.LENGTH_SHORT).show()
                    } else Toast.makeText(context, "Couldn't delete this item.", Toast.LENGTH_SHORT).show()
                }
                .onFailure { Toast.makeText(context, "Couldn't delete this item.", Toast.LENGTH_SHORT).show() }
        } else if (!granted) {
            Toast.makeText(context, "Storage permission is needed to delete this item.", Toast.LENGTH_LONG).show()
        }
        pendingDelete = null
    }

    fun requestDelete(item: GalleryEntry) {
        pendingDelete = item
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && item.uri.authority == "media") {
            runCatching {
                MediaStore.createDeleteRequest(context.contentResolver, listOf(item.uri))
            }.onSuccess { request ->
                deleteIntentLauncher.launch(IntentSenderRequest.Builder(request.intentSender).build())
            }.onFailure {
                pendingDelete = null
                Toast.makeText(context, "Couldn't open Android's delete confirmation.", Toast.LENGTH_LONG).show()
            }
        } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && item.uri.authority == "media") {
            runCatching { context.contentResolver.delete(item.uri, null, null) }
                .onSuccess { count ->
                    if (count > 0) {
                        selected = null
                        refreshTick++
                        Toast.makeText(context, "Media deleted", Toast.LENGTH_SHORT).show()
                    } else {
                        Toast.makeText(context, "Nothing was deleted.", Toast.LENGTH_SHORT).show()
                    }
                    pendingDelete = null
                }
                .onFailure { error ->
                    if (error is RecoverableSecurityException) {
                        deleteIntentLauncher.launch(IntentSenderRequest.Builder(error.userAction.actionIntent.intentSender).build())
                    } else {
                        pendingDelete = null
                        Toast.makeText(context, "Couldn't delete this item.", Toast.LENGTH_LONG).show()
                    }
                }
        } else if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q && item.uri.authority == "media") {
            if (ContextCompat.checkSelfPermission(context, Manifest.permission.WRITE_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED) {
                runCatching { context.contentResolver.delete(item.uri, null, null) > 0 }
                    .onSuccess { deleted ->
                        if (deleted) { selected = null; refreshTick++ }
                        else Toast.makeText(context, "Couldn't delete this item.", Toast.LENGTH_SHORT).show()
                    }
                    .onFailure { Toast.makeText(context, "Couldn't delete this item.", Toast.LENGTH_SHORT).show() }
                pendingDelete = null
            } else {
                legacyWritePermission.launch(Manifest.permission.WRITE_EXTERNAL_STORAGE)
            }
        } else {
            runCatching { DocumentsContract.deleteDocument(context.contentResolver, item.uri) }
                .onSuccess { deleted ->
                    if (deleted) { selected = null; refreshTick++ }
                    else Toast.makeText(context, "This provider couldn't delete the item.", Toast.LENGTH_SHORT).show()
                }
                .onFailure { Toast.makeText(context, "This provider couldn't delete the item.", Toast.LENGTH_LONG).show() }
            pendingDelete = null
        }
    }

    val importPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            runCatching { context.contentResolver.takePersistableUriPermission(uri, android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION) }
            selected = GalleryEntry(uri, uri.lastPathSegment?.substringAfterLast('/') ?: "Imported media", context.contentResolver.getType(uri)?.startsWith("video") == true, System.currentTimeMillis(), "Imported", 0L)
        }
    }

    val photoEditorLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            result.data?.data?.let { editedUri ->
                runCatching { context.contentResolver.takePersistableUriPermission(editedUri, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
                selected = GalleryEntry(editedUri, editedUri.lastPathSegment?.substringAfterLast('/') ?: "Edited photo", false, System.currentTimeMillis(), "Luo Apps", 0L)
                refreshTick++
            }
        }
    }

    LaunchedEffect(permissionGranted, refreshTick) {
        if (!permissionGranted) {
            entries = emptyList()
            loadError = null
            loading = false
            return@LaunchedEffect
        }
        loading = true
        loadError = null
        try {
            entries = withContext(Dispatchers.IO) { loadGalleryEntries(context.contentResolver) }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: SecurityException) {
            entries = emptyList()
            loadError = "Media access changed. Check Gallery permissions and try again."
        } catch (_: Exception) {
            entries = emptyList()
            loadError = "Couldn't load your media right now. Please try again."
        } finally {
            loading = false
        }
    }

    val albums = remember(entries) { entries.map { it.album }.filter { it.isNotBlank() }.distinct().sorted() }
    val visible = remember(entries, favoriteUris, filter, selectedAlbum, searchText, sortOrder) {
        entries.filter { item ->
            val typeMatches = when (filter) {
                "PHOTOS" -> !item.video
                "VIDEOS" -> item.video
                "FAVOURITES" -> item.uri.toString() in favoriteUris
                else -> true
            }
            val albumMatches = selectedAlbum == "ALL" || item.album == selectedAlbum
            val searchMatches = searchText.isBlank() || item.name.contains(searchText, ignoreCase = true) || item.album.contains(searchText, ignoreCase = true)
            typeMatches && albumMatches && searchMatches
        }.let { media ->
            when (sortOrder) {
                "OLDEST" -> media.sortedBy { it.date }
                "NAME" -> media.sortedBy { it.name.lowercase() }
                else -> media.sortedByDescending { it.date }
            }
        }
    }
    val timeline = remember(visible, sortOrder) {
        if (sortOrder == "NAME") mapOf("All media" to visible) else visible.groupBy { galleryDateLabel(it.date) }
    }
    LuoGlassBackdrop {
        Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().imePadding().padding(horizontal = 18.dp)) {
            Row(Modifier.fillMaxWidth().padding(top = 12.dp, bottom = 20.dp), verticalAlignment = Alignment.CenterVertically) {
                Surface(Modifier.size(42.dp).clip(RoundedCornerShape(15.dp)).clickable(onClick = onClose), color = Color(0x35FFFFFF)) {
                    Box(contentAlignment = Alignment.Center) { Icon(Icons.Rounded.ArrowBack, "Back", tint = GallerySilver) }
                }
                Column(Modifier.weight(1f).padding(start = 13.dp)) {
                    Text("LUO GALLERY", color = GallerySilver, fontSize = 13.sp, fontWeight = FontWeight.Bold, letterSpacing = 2.5.sp)
                    Text(if (multiSelectMode) "${selectedUris.size} selected" else "Your visual world", color = GalleryMuted, fontSize = 11.sp)
                }
                IconButton(onClick = {
                    multiSelectMode = !multiSelectMode
                    selectedUris = emptySet()
                }) {
                    Icon(if (multiSelectMode) Icons.Rounded.Close else Icons.Rounded.Checklist, if (multiSelectMode) "Exit selection" else "Select multiple", tint = GallerySilver)
                }
                IconButton(onClick = { importPicker.launch(arrayOf("image/*", "video/*")) }) {
                    Icon(Icons.Rounded.Add, "Import media", tint = GallerySilver)
                }
            }
            if (hasLimitedGalleryAccess(context)) {
                Surface(
                    modifier = Modifier.fillMaxWidth().padding(bottom = 10.dp),
                    color = Color(0x332F3A49),
                    shape = RoundedCornerShape(14.dp),
                    border = androidx.compose.foundation.BorderStroke(1.dp, Color(0x335D7898))
                ) {
                    Row(
                        Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 9.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(Icons.Rounded.Info, null, tint = GallerySilver, modifier = Modifier.size(18.dp))
                        Text(
                            "Some photos or videos are hidden by limited access.",
                            color = GalleryMuted,
                            fontSize = 10.sp,
                            modifier = Modifier.weight(1f).padding(horizontal = 8.dp)
                        )
                        TextButton(onClick = { permissionRequest.launch(galleryPermissions()) }, contentPadding = PaddingValues(horizontal = 6.dp)) {
                            Text("Manage", color = GallerySilver, fontSize = 11.sp)
                        }
                    }
                }
            }
            if (multiSelectMode) {
                Row(
                    Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(bottom = 12.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    OutlinedButton(onClick = {
                        val visibleKeys = visible.map { it.uri.toString() }.toSet()
                        selectedUris = if (visibleKeys.isNotEmpty() && selectedUris.containsAll(visibleKeys)) selectedUris - visibleKeys else selectedUris + visibleKeys
                    }, modifier = Modifier) {
                        Icon(Icons.Rounded.SelectAll, null)
                        Spacer(Modifier.width(5.dp))
                        Text(if (visible.isNotEmpty() && selectedUris.containsAll(visible.map { it.uri.toString() })) "Clear" else "Select all")
                    }
                    OutlinedButton(
                        enabled = selectedUris.isNotEmpty(),
                        onClick = {
                            val chosen = entries.filter { it.uri.toString() in selectedUris }
                            if (chosen.isNotEmpty()) {
                                val share = Intent(Intent.ACTION_SEND_MULTIPLE).apply {
                                    type = if (chosen.all { it.video }) "video/*" else if (chosen.all { !it.video }) "image/*" else "*/*"
                                    putParcelableArrayListExtra(Intent.EXTRA_STREAM, ArrayList(chosen.map { it.uri }))
                                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                }
                                context.startActivity(Intent.createChooser(share, "Share ${chosen.size} items"))
                            }
                        },
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(Icons.Rounded.Share, null)
                        Spacer(Modifier.width(5.dp))
                        Text("Share")
                    }
                    OutlinedButton(
                        enabled = selectedUris.isNotEmpty(),
                        onClick = {
                            val chosen = entries.filter { it.uri.toString() in selectedUris }
                            if (chosen.isNotEmpty()) {
                                VaultIntents.openUris(context, chosen.map { it.uri })
                                multiSelectMode = false
                                selectedUris = emptySet()
                            }
                        },
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(Icons.Rounded.Lock, null)
                        Spacer(Modifier.width(5.dp))
                        Text("Vault")
                    }
                    OutlinedButton(
                        enabled = selectedUris.isNotEmpty(),
                        onClick = {
                            val updated = favoriteUris.toMutableSet()
                            val chosenKeys = selectedUris
                            if (chosenKeys.all { it in updated }) updated.removeAll(chosenKeys)
                            else updated.addAll(chosenKeys)
                            favoriteUris = updated.toSet()
                            context.getSharedPreferences("luo_gallery", android.content.Context.MODE_PRIVATE)
                                .edit().putStringSet("favorites", updated.toSet()).apply()
                            selectedUris = emptySet()
                            Toast.makeText(context, "Favourites updated", Toast.LENGTH_SHORT).show()
                        },
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(Icons.Rounded.Star, null)
                        Spacer(Modifier.width(5.dp))
                        Text("Favourite")
                    }
                }
                OutlinedButton(
                    onClick = { bulkDeleteConfirmation = true },
                    enabled = selectedUris.isNotEmpty(),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Icon(Icons.Rounded.DeleteOutline, null)
                    Spacer(Modifier.width(6.dp))
                    Text("Delete ${selectedUris.size} selected")
                }
            }
            Text("MOMENTS", color = GalleryMuted, fontSize = 10.sp, letterSpacing = 2.5.sp)
            Text("Every frame, together.", color = GallerySilver, fontSize = 27.sp, fontWeight = FontWeight.Light, modifier = Modifier.padding(top = 5.dp))
            Row(Modifier.fillMaxWidth().padding(top = 16.dp, bottom = 10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf("ALL", "PHOTOS", "VIDEOS", "FAVOURITES").forEach { tab ->
                    FilterChip(selected = filter == tab, onClick = { filter = tab }, label = { Text(tab) })
                }
            }
            LazyRow(
                horizontalArrangement = Arrangement.spacedBy(7.dp),
                contentPadding = PaddingValues(bottom = 8.dp)
            ) {
                item { FilterChip(selected = sortOrder == "NEWEST", onClick = { sortOrder = "NEWEST" }, label = { Text("Newest") }) }
                item { FilterChip(selected = sortOrder == "OLDEST", onClick = { sortOrder = "OLDEST" }, label = { Text("Oldest") }) }
                item { FilterChip(selected = sortOrder == "NAME", onClick = { sortOrder = "NAME" }, label = { Text("Name") }) }
            }
            OutlinedTextField(
                value = searchText,
                onValueChange = { searchText = it },
                modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp),
                singleLine = true,
                placeholder = { Text("Search photos, videos and albums", color = GalleryMuted) },
                leadingIcon = { Icon(Icons.Rounded.Search, null, tint = GalleryMuted) },
                colors = OutlinedTextFieldDefaults.colors(
                    focusedTextColor = GallerySilver,
                    unfocusedTextColor = GallerySilver,
                    focusedBorderColor = Color(0x66FFFFFF),
                    unfocusedBorderColor = Color(0x35FFFFFF),
                    cursorColor = GallerySilver
                )
            )
            if (albums.isNotEmpty()) {
                LazyRow(horizontalArrangement = Arrangement.spacedBy(7.dp), contentPadding = PaddingValues(bottom = 12.dp)) {
                    item {
                        FilterChip(selected = selectedAlbum == "ALL", onClick = { selectedAlbum = "ALL" }, label = { Text("All albums") })
                    }
                    items(albums.size) { index ->
                        val album = albums[index]
                        FilterChip(selected = selectedAlbum == album, onClick = { selectedAlbum = album }, label = { Text(album) })
                    }
                }
            }
            if (!permissionGranted) {
                Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                    Icon(Icons.Rounded.PhotoLibrary, null, tint = GalleryMuted, modifier = Modifier.size(52.dp))
                    Text("Let Luo Gallery see your media", color = GallerySilver, fontSize = 17.sp, modifier = Modifier.padding(top = 14.dp))
                    Text("Your photos and videos stay on this device.", color = GalleryMuted, fontSize = 12.sp, modifier = Modifier.padding(top = 7.dp))
                    Button(onClick = { permissionRequest.launch(galleryPermissions()) }, modifier = Modifier.padding(top = 18.dp)) { Text("Grant access") }
                }
            } else if (loading) {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator(color = GallerySilver) }
            } else if (loadError != null) {
                Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                    Icon(Icons.Rounded.CloudOff, null, tint = GalleryMuted, modifier = Modifier.size(52.dp))
                    Text("Media unavailable", color = GallerySilver, fontSize = 17.sp, modifier = Modifier.padding(top = 14.dp))
                    Text(loadError.orEmpty(), color = GalleryMuted, fontSize = 12.sp, modifier = Modifier.padding(top = 7.dp))
                    OutlinedButton(onClick = { refreshTick++ }, modifier = Modifier.padding(top = 18.dp)) { Text("Try again") }
                    TextButton(onClick = { permissionRequest.launch(galleryPermissions()) }) { Text("Review permissions") }
                }
            } else if (visible.isEmpty()) {
                Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                    Icon(Icons.Rounded.Collections, null, tint = GalleryMuted, modifier = Modifier.size(52.dp))
                    Text("No media found", color = GallerySilver, fontSize = 17.sp, modifier = Modifier.padding(top = 14.dp))
                    Text("Photos and videos on your device will appear here automatically.", color = GalleryMuted, fontSize = 12.sp, modifier = Modifier.padding(top = 7.dp))
                    OutlinedButton(onClick = { refreshTick++ }, modifier = Modifier.padding(top = 18.dp)) { Text("Refresh gallery") }
                    TextButton(onClick = { importPicker.launch(arrayOf("image/*", "video/*")) }) { Text("Import from files") }
                }
            } else {
                LazyVerticalGrid(columns = GridCells.Fixed(3), contentPadding = PaddingValues(bottom = 24.dp), horizontalArrangement = Arrangement.spacedBy(7.dp), verticalArrangement = Arrangement.spacedBy(7.dp)) {
                    timeline.forEach { (day, dayItems) ->
                        item(span = { GridItemSpan(maxLineSpan) }) {
                            Text(day, color = GallerySilver, fontSize = 13.sp, fontWeight = FontWeight.SemiBold,
                                modifier = Modifier.fillMaxWidth().padding(top = 13.dp, bottom = 5.dp))
                        }
                        items(dayItems, key = { it.uri.toString() }) { item ->
                            Box(Modifier.aspectRatio(1f).clip(RoundedCornerShape(13.dp)).background(Color(0xFF171B22)).clickable {
                                if (multiSelectMode) {
                                    val key = item.uri.toString()
                                    selectedUris = if (key in selectedUris) selectedUris - key else selectedUris + key
                                } else selected = item
                            }) {
                                AsyncImage(model = item.uri, contentDescription = item.name, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
                                if (multiSelectMode) {
                                    Surface(
                                        modifier = Modifier.align(Alignment.TopStart).padding(5.dp).size(27.dp),
                                        shape = RoundedCornerShape(50),
                                        color = if (item.uri.toString() in selectedUris) GallerySilver else Color(0x99090B10)
                                    ) {
                                        Box(contentAlignment = Alignment.Center) {
                                            Icon(
                                                if (item.uri.toString() in selectedUris) Icons.Rounded.CheckCircle else Icons.Rounded.RadioButtonUnchecked,
                                                contentDescription = if (item.uri.toString() in selectedUris) "Selected" else "Not selected",
                                                tint = if (item.uri.toString() in selectedUris) GalleryBg else Color.White,
                                                modifier = Modifier.size(19.dp)
                                            )
                                        }
                                    }
                                }
                                if (item.video) {
                                    Row(
                                        Modifier.align(Alignment.BottomCenter).fillMaxWidth()
                                            .background(Brush.verticalGradient(listOf(Color.Transparent, Color(0xCC000000))))
                                            .padding(horizontal = 7.dp, vertical = 6.dp),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Text(galleryDuration(item.durationMs), color = Color.White, fontSize = 9.sp)
                                        Icon(Icons.Rounded.PlayCircle, null, tint = Color.White, modifier = Modifier.size(19.dp))
                                    }
                                }
                                Surface(
                                    modifier = Modifier.align(Alignment.TopEnd).padding(5.dp).size(30.dp)
                                        .clickable { toggleFavorite(item.uri) },
                                    shape = RoundedCornerShape(50),
                                    color = Color(0x99090B10)
                                ) {
                                    Box(contentAlignment = Alignment.Center) {
                                        Icon(
                                            if (item.uri.toString() in favoriteUris) Icons.Rounded.Star else Icons.Rounded.StarBorder,
                                            contentDescription = if (item.uri.toString() in favoriteUris) "Remove favourite" else "Add favourite",
                                            tint = if (item.uri.toString() in favoriteUris) Color(0xFFFFD66B) else Color.White,
                                            modifier = Modifier.size(18.dp)
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
        selected?.let { item ->
            androidx.compose.ui.window.Dialog(onDismissRequest = { selected = null }, properties = androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth = false)) {
                Column(Modifier.fillMaxSize().background(Color(0xF5090B10)).statusBarsPadding().navigationBarsPadding().padding(16.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        IconButton(onClick = { selected = null }) { Icon(Icons.Rounded.ArrowBack, "Back", tint = GallerySilver) }
                        Text(item.name, color = GallerySilver, fontSize = 14.sp, modifier = Modifier.weight(1f), maxLines = 1)
                        IconButton(onClick = { toggleFavorite(item.uri) }) {
                            Icon(
                                if (item.uri.toString() in favoriteUris) Icons.Rounded.Star else Icons.Rounded.StarBorder,
                                contentDescription = if (item.uri.toString() in favoriteUris) "Remove favourite" else "Add favourite",
                                tint = if (item.uri.toString() in favoriteUris) Color(0xFFFFD66B) else GallerySilver
                            )
                        }
                    }
                    Box(Modifier.fillMaxWidth().weight(1f).padding(vertical = 10.dp), contentAlignment = Alignment.Center) {
                        if (item.video) {
                            AndroidView(
                                factory = { ctx ->
                                    VideoView(ctx).apply {
                                        setVideoURI(item.uri)
                                        setMediaController(MediaController(ctx).also { controller -> controller.setAnchorView(this) })
                                        setOnPreparedListener { it.start() }
                                    }
                                },
                                modifier = Modifier.fillMaxSize()
                            )
                        } else {
                            AsyncImage(model = item.uri, contentDescription = item.name, contentScale = ContentScale.Fit, modifier = Modifier.fillMaxSize())
                        }
                    }
                    Surface(
                        modifier = Modifier.fillMaxWidth().padding(bottom = 12.dp),
                        color = Color(0x35FFFFFF),
                        shape = RoundedCornerShape(14.dp),
                        border = androidx.compose.foundation.BorderStroke(1.dp, Color(0x35FFFFFF))
                    ) {
                        Row(
                            Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text("ALBUM", color = GalleryMuted, fontSize = 9.sp, letterSpacing = 1.2.sp)
                                Text(item.album, color = GallerySilver, fontSize = 12.sp, maxLines = 1)
                            }
                            Column(horizontalAlignment = Alignment.End) {
                                Text(if (item.video) "DURATION" else "ADDED", color = GalleryMuted, fontSize = 9.sp, letterSpacing = 1.2.sp)
                                Text(if (item.video) galleryDuration(item.durationMs) else galleryDateLabel(item.date), color = GallerySilver, fontSize = 12.sp)
                            }
                        }
                    }
                    if (item.video) {
                        OutlinedButton(
                            onClick = {
                                val share = Intent(Intent.ACTION_SEND).apply {
                                    type = "video/*"
                                    putExtra(Intent.EXTRA_STREAM, item.uri)
                                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                }
                                context.startActivity(Intent.createChooser(share, "Share video"))
                            },
                            modifier = Modifier.fillMaxWidth().height(52.dp),
                            shape = RoundedCornerShape(18.dp)
                        ) {
                            Icon(Icons.Rounded.Share, null)
                            Spacer(Modifier.width(8.dp))
                            Text("Share video")
                        }
                    } else {
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                            OutlinedButton(
                                onClick = {
                                    val share = Intent(Intent.ACTION_SEND).apply {
                                        type = "image/*"
                                        putExtra(Intent.EXTRA_STREAM, item.uri)
                                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                    }
                                    context.startActivity(Intent.createChooser(share, "Share photo"))
                                },
                                modifier = Modifier.weight(1f).height(52.dp),
                                shape = RoundedCornerShape(18.dp)
                            ) {
                                Icon(Icons.Rounded.Share, null)
                                Spacer(Modifier.width(6.dp))
                                Text("Share")
                            }
                            Button(
                                onClick = {
                                    selected = null
                                    photoEditorLauncher.launch(Intent(context, GalleryPhotoEditorActivity::class.java).apply {
                                        data = item.uri
                                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                    })
                                },
                                modifier = Modifier.weight(1.35f).height(52.dp),
                                shape = RoundedCornerShape(18.dp),
                                colors = ButtonDefaults.buttonColors(containerColor = GallerySilver, contentColor = GalleryBg)
                            ) {
                                Icon(Icons.Rounded.AutoFixHigh, null)
                                Spacer(Modifier.width(6.dp))
                                Text("Edit photo")
                            }
                        }
                    }
                    OutlinedButton(
                        onClick = {
                            selected = null
                            context.startActivity(Intent(context, LuoPaintActivity::class.java).apply {
                                data = item.uri
                                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                            })
                        },
                        modifier = Modifier.fillMaxWidth().padding(top = 10.dp).height(50.dp),
                        shape = RoundedCornerShape(18.dp),
                        border = androidx.compose.foundation.BorderStroke(1.dp, Color(0x66D5DDE8))
                    ) {
                        Icon(Icons.Rounded.Brush, null)
                        Spacer(Modifier.width(8.dp))
                        Text("Open in Luo Paint · create a painting")
                    }
                    OutlinedButton(
                        onClick = { deleteConfirmation = item },
                        modifier = Modifier.fillMaxWidth().padding(top = 10.dp).height(50.dp),
                        shape = RoundedCornerShape(18.dp),
                        border = androidx.compose.foundation.BorderStroke(1.dp, Color(0x66FF7B7B)),
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = Color(0xFFFFA2A2))
                    ) {
                        Icon(Icons.Rounded.DeleteOutline, null)
                        Spacer(Modifier.width(8.dp))
                        Text("Delete media")
                    }
                }
            }
        }
        if (bulkDeleteConfirmation) {
        AlertDialog(
            onDismissRequest = { bulkDeleteConfirmation = false },
            containerColor = Color(0xFF1A1F27),
            title = { Text("Delete selected media?", color = GallerySilver) },
            text = {
                Text(
                    "You are about to delete ${selectedUris.size} items. Android will ask you to confirm this action. This cannot be undone from Luo Gallery.",
                    color = GalleryMuted
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    bulkDeleteConfirmation = false
                    val chosen = entries.filter { it.uri.toString() in selectedUris }
                    if (chosen.isEmpty()) return@TextButton
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && chosen.all { it.uri.authority == "media" }) {
                        val uris = chosen.map { it.uri }
                        runCatching { MediaStore.createDeleteRequest(context.contentResolver, uris) }
                            .onSuccess { request ->
                                pendingBulkDeleteUris = chosen.map { it.uri.toString() }
                                deleteIntentLauncher.launch(IntentSenderRequest.Builder(request.intentSender).build())
                            }
                            .onFailure {
                                Toast.makeText(context, "Android couldn't open the bulk delete confirmation.", Toast.LENGTH_LONG).show()
                            }
                    } else {
                        Toast.makeText(
                            context,
                            "Bulk delete requires Android 11 or newer for these items. You can still delete them individually.",
                            Toast.LENGTH_LONG
                        ).show()
                    }
                }) { Text("Continue", color = Color(0xFFFFB4AB)) }
            },
            dismissButton = {
                TextButton(onClick = { bulkDeleteConfirmation = false }) { Text("Cancel", color = GalleryMuted) }
            }
        )
    }

    if (deleteConfirmation != null) {
            val itemToDelete = deleteConfirmation!!
            AlertDialog(
                onDismissRequest = { deleteConfirmation = null },
                containerColor = Color(0xFF1A1F27),
                title = { Text("Delete this media?", color = GallerySilver) },
                text = { Text("Android may ask you to confirm deletion. This removes the item from your media library.", color = GalleryMuted) },
                confirmButton = {
                    TextButton(onClick = {
                        deleteConfirmation = null
                        requestDelete(itemToDelete)
                    }) { Text("Delete", color = Color(0xFFFFA2A2)) }
                },
                dismissButton = {
                    TextButton(onClick = { deleteConfirmation = null }) { Text("Cancel", color = GalleryMuted) }
                }
            )
        }
    }
}

private fun hasGalleryPermission(context: android.content.Context): Boolean = when {
    Build.VERSION.SDK_INT >= 34 -> {
        val selected = ContextCompat.checkSelfPermission(context, Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED) == PackageManager.PERMISSION_GRANTED
        val images = selected || ContextCompat.checkSelfPermission(context, Manifest.permission.READ_MEDIA_IMAGES) == PackageManager.PERMISSION_GRANTED
        val videos = selected || ContextCompat.checkSelfPermission(context, Manifest.permission.READ_MEDIA_VIDEO) == PackageManager.PERMISSION_GRANTED
        images || videos
    }
    Build.VERSION.SDK_INT >= 33 -> ContextCompat.checkSelfPermission(context, Manifest.permission.READ_MEDIA_IMAGES) == PackageManager.PERMISSION_GRANTED || ContextCompat.checkSelfPermission(context, Manifest.permission.READ_MEDIA_VIDEO) == PackageManager.PERMISSION_GRANTED
    else -> ContextCompat.checkSelfPermission(context, Manifest.permission.READ_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED
}

private fun hasLimitedGalleryAccess(context: android.content.Context): Boolean {
    if (Build.VERSION.SDK_INT < 34) return false
    val selected = ContextCompat.checkSelfPermission(context, Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED) == PackageManager.PERMISSION_GRANTED
    val images = ContextCompat.checkSelfPermission(context, Manifest.permission.READ_MEDIA_IMAGES) == PackageManager.PERMISSION_GRANTED
    val videos = ContextCompat.checkSelfPermission(context, Manifest.permission.READ_MEDIA_VIDEO) == PackageManager.PERMISSION_GRANTED
    return selected && (!images || !videos)
}

private fun galleryPermissions(): Array<String> = when {
    Build.VERSION.SDK_INT >= 34 -> arrayOf(Manifest.permission.READ_MEDIA_IMAGES, Manifest.permission.READ_MEDIA_VIDEO, Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED)
    Build.VERSION.SDK_INT >= 33 -> arrayOf(Manifest.permission.READ_MEDIA_IMAGES, Manifest.permission.READ_MEDIA_VIDEO)
    else -> arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE)
}

private fun loadGalleryEntries(resolver: android.content.ContentResolver): List<GalleryEntry> {
    val result = mutableListOf<GalleryEntry>()
    var successfulQueries = 0
    var lastQueryFailure: Exception? = null
    val imageCollection = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
        MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL)
    } else MediaStore.Images.Media.EXTERNAL_CONTENT_URI
    val videoCollection = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
        MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL)
    } else MediaStore.Video.Media.EXTERNAL_CONTENT_URI

    fun read(collection: Uri, video: Boolean) {
        val bucketColumn = if (video) MediaStore.Video.VideoColumns.BUCKET_DISPLAY_NAME
            else MediaStore.Images.ImageColumns.BUCKET_DISPLAY_NAME
        val projection = buildList {
            add(MediaStore.MediaColumns._ID)
            add(MediaStore.MediaColumns.DISPLAY_NAME)
            add(MediaStore.MediaColumns.DATE_ADDED)
            add(MediaStore.MediaColumns.DATE_MODIFIED)
            add(bucketColumn)
            if (video) add(MediaStore.Video.VideoColumns.DURATION)
        }.toTypedArray()
        try {
            resolver.query(collection, projection, null, null, MediaStore.MediaColumns.DATE_ADDED + " DESC")?.use { cursor ->
            val idColumn = cursor.getColumnIndex(MediaStore.MediaColumns._ID)
            val nameColumn = cursor.getColumnIndex(MediaStore.MediaColumns.DISPLAY_NAME)
            val dateAddedColumn = cursor.getColumnIndex(MediaStore.MediaColumns.DATE_ADDED)
            val dateModifiedColumn = cursor.getColumnIndex(MediaStore.MediaColumns.DATE_MODIFIED)
            val albumColumn = cursor.getColumnIndex(bucketColumn)
            val durationColumn = if (video) cursor.getColumnIndex(MediaStore.Video.VideoColumns.DURATION) else -1
            while (cursor.moveToNext()) {
                if (idColumn < 0) continue
                val id = cursor.getLong(idColumn)
                val name = if (nameColumn >= 0) cursor.getString(nameColumn) ?: "Media" else "Media"
                val added = if (dateAddedColumn >= 0) cursor.getLong(dateAddedColumn) else 0L
                val modified = if (dateModifiedColumn >= 0) cursor.getLong(dateModifiedColumn) else 0L
                val album = if (albumColumn >= 0) cursor.getString(albumColumn) ?: "Other" else "Other"
                val duration = if (video && durationColumn >= 0) cursor.getLong(durationColumn) else 0L
                result.add(
                    GalleryEntry(
                        android.content.ContentUris.withAppendedId(collection, id),
                        name,
                        video,
                        maxOf(added, modified),
                        album,
                        duration
                    )
                )
            }
            }
            successfulQueries++
        } catch (error: Exception) {
            lastQueryFailure = error
        }
    }

    read(imageCollection, false)
    read(videoCollection, true)
    if (successfulQueries == 0) lastQueryFailure?.let { throw it }
    return result.distinctBy { it.uri }.sortedByDescending { it.date }
}

private fun galleryDateLabel(timestampSeconds: Long): String {
    if (timestampSeconds <= 0L) return "Unknown date"
    val date = Instant.ofEpochSecond(timestampSeconds).atZone(ZoneId.systemDefault()).toLocalDate()
    val today = LocalDate.now()
    return when (date) {
        today -> "Today"
        today.minusDays(1) -> "Yesterday"
        else -> date.format(DateTimeFormatter.ofPattern("MMMM d, yyyy"))
    }
}

private fun galleryDuration(milliseconds: Long): String {
    val totalSeconds = (milliseconds / 1000L).coerceAtLeast(0L)
    val seconds = totalSeconds % 60
    val minutes = (totalSeconds / 60) % 60
    val hours = totalSeconds / 3600
    return if (hours > 0) "%d:%02d:%02d".format(hours, minutes, seconds)
    else "%d:%02d".format(totalSeconds / 60, seconds)
}
