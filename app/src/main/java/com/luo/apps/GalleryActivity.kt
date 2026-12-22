package com.luo.apps

import android.Manifest
import android.app.Activity
import android.app.RecoverableSecurityException
import android.content.ClipData
import android.content.Intent
import android.provider.DocumentsContract
import android.widget.Toast
import android.content.pm.PackageManager
import android.net.Uri
import android.media.ExifInterface
import android.os.Build
import android.os.Parcelable
import android.os.Bundle
import android.provider.MediaStore
import androidx.activity.ComponentActivity
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.BorderStroke
import androidx.compose.animation.core.tween
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.togetherWith
import androidx.compose.animation.scaleOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.activity.compose.setContent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.rememberTransformableState
import androidx.compose.foundation.gestures.transformable
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.zIndex
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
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
import androidx.media3.common.MediaItem
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import coil.compose.AsyncImage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter

private val GalleryBg = Color(0xFF090B10)
private val GallerySilver = Color(0xFFE9EDF4)
private val GalleryMuted = Color(0xFFA3ADBA)

@Composable
private fun GalleryCategoryChip(label: String, selected: Boolean, onClick: () -> Unit) {
    val fill by animateColorAsState(
        targetValue = if (selected) Color(0xFF20384E) else Color(0x1FFFFFFF),
        animationSpec = tween(190),
        label = "galleryCategoryFill"
    )
    val outline by animateColorAsState(
        targetValue = if (selected) Color(0x998CCBFF) else Color(0x22FFFFFF),
        animationSpec = tween(190),
        label = "galleryCategoryOutline"
    )
    LuoGlassPressable(
        onClick = onClick,
        modifier = Modifier.height(34.dp),
        shape = CircleShape
    ) {
        Surface(
            color = fill,
            shape = CircleShape,
            border = BorderStroke(1.dp, outline),
            tonalElevation = 0.dp
        ) {
            Box(
                modifier = Modifier.fillMaxHeight().padding(horizontal = 13.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    label,
                    color = if (selected) Color(0xFFDCEEFF) else GalleryMuted,
                    fontSize = 10.sp,
                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                    letterSpacing = 0.45.sp,
                    maxLines = 1
                )
            }
        }
    }
}

internal fun extractGalleryIncomingUri(action: String?, data: Uri?, stream: Parcelable?): Uri? = when (action) {
    Intent.ACTION_VIEW -> data
    Intent.ACTION_SEND -> stream as? Uri
    else -> null
}

private data class GalleryEntry(val uri: Uri, val name: String, val video: Boolean, val date: Long, val album: String, val durationMs: Long, val mimeType: String? = null, val sizeBytes: Long = 0L, val isTrashed: Boolean = false)

class GalleryActivity : ComponentActivity() {
    companion object { const val EXTRA_INCOMING_URI = "com.luo.apps.gallery.INCOMING_URI" }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        @Suppress("DEPRECATION")
        val streamExtra = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            intent.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
        } else {
            intent.getParcelableExtra<Parcelable>(Intent.EXTRA_STREAM)
        }
        val incomingUri = intent.getStringExtra(EXTRA_INCOMING_URI)?.let(Uri::parse)
            ?: extractGalleryIncomingUri(intent.action, intent.data, streamExtra)
        val authenticatedLaunch = AppLockLaunchTokenStore.consume(
            intent.getStringExtra(AppLockActivity.EXTRA_AUTHENTICATION_TOKEN)
        )
        if (AppLockPrefs.isEnabled(this) && !authenticatedLaunch) {
            val gate = Intent(this, AppLockActivity::class.java)
                .putExtra(AppLockActivity.EXTRA_TARGET, "GalleryActivity")
                .addFlags(intent.flags and Intent.FLAG_GRANT_READ_URI_PERMISSION)
            if (incomingUri != null) {
                gate.putExtra(EXTRA_INCOMING_URI, incomingUri.toString())
                val incomingType = intent.type ?: contentResolver.getType(incomingUri)
                if (incomingType != null) gate.setDataAndType(incomingUri, incomingType) else gate.data = incomingUri
                gate.clipData = intent.clipData ?: ClipData.newRawUri("Luo Gallery", incomingUri)
                gate.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            } else {
                gate.setDataAndType(intent.data, intent.type)
                gate.clipData = intent.clipData
            }
            startActivity(gate)
            finish()
            return
        }
        setContent {
            MaterialTheme(colorScheme = darkColorScheme(background = GalleryBg, surface = Color(0xFF171B22), primary = GallerySilver)) {
                LuoGalleryScreen(onClose = { finish() }, initialUri = incomingUri)
            }
        }
    }
}

@Composable
private fun LuoGalleryScreen(onClose: () -> Unit, initialUri: Uri? = null) {
    val context = androidx.compose.ui.platform.LocalContext.current
    var entries by remember { mutableStateOf<List<GalleryEntry>>(emptyList()) }
    var selected by remember { mutableStateOf<GalleryEntry?>(null) }
    var openMediaMenuFor by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(initialUri) {
        if (initialUri != null) {
            selected = withContext(Dispatchers.IO) { galleryEntryFromUri(context.contentResolver, initialUri) }
        }
    }
    var multiSelectMode by remember { mutableStateOf(false) }
    var selectedUris by remember { mutableStateOf<Set<String>>(emptySet()) }
    var swipedMediaKey by remember { mutableStateOf<String?>(null) }
    var gridColumns by remember { mutableIntStateOf(3) }
    var gridPinchAccumulator by remember { mutableFloatStateOf(1f) }
    var scatterMode by remember { mutableStateOf(false) }
    var fanMode by remember { mutableStateOf(false) }
    var fanPreviewIndex by remember { mutableIntStateOf(0) }
    val mediaGridState = rememberLazyGridState()
    val albumGridState = rememberLazyGridState()
    var deleteConfirmation by remember { mutableStateOf<GalleryEntry?>(null) }
    var pendingDelete by remember { mutableStateOf<GalleryEntry?>(null) }
    var bulkDeleteConfirmation by remember { mutableStateOf(false) }
    var pendingBulkDeleteUris by remember { mutableStateOf<List<String>>(emptyList()) }
    var pendingTrashRestore by remember { mutableStateOf<Boolean?>(null) }
    var filter by remember { mutableStateOf("ALL") }
    var selectedAlbum by remember { mutableStateOf("ALL") }
    var showAlbumOverview by remember { mutableStateOf(false) }
    var searchText by remember { mutableStateOf("") }
    var sortOrder by remember { mutableStateOf("NEWEST") }
    var favoriteUris by remember { mutableStateOf<Set<String>>(emptySet()) }
    var refreshTick by remember { mutableIntStateOf(0) }
    var slideshowActive by remember { mutableStateOf(false) }
    var showGalleryMenu by remember { mutableStateOf(false) }
    var showAdvancedFilters by remember { mutableStateOf(false) }
    var customAlbumAssignments by remember { mutableStateOf<Map<String, Set<String>>>(emptyMap()) }
    var customAlbumNames by remember { mutableStateOf<Set<String>>(emptySet()) }
    var showCollectionDialog by remember { mutableStateOf(false) }
    var newCollectionName by remember { mutableStateOf("") }
    var manageCollectionName by remember { mutableStateOf<String?>(null) }
    var renamingCollectionName by remember { mutableStateOf("") }
    LaunchedEffect(Unit) {
        val prefs = context.getSharedPreferences("luo_gallery", android.content.Context.MODE_PRIVATE)
        favoriteUris = prefs.getStringSet("favorites", emptySet()).orEmpty().toSet()
        customAlbumNames = prefs.getStringSet("custom_album_names", emptySet()).orEmpty().toSet()
        val legacyAssignments = prefs.all.entries
            .filter { it.key.startsWith("custom_album_item:") && it.value is String }
            .associate { it.key.removePrefix("custom_album_item:") to setOf(it.value as String) }
        val multiAssignments = prefs.all.entries
            .filter { it.key.startsWith("custom_album_items_v2:") && it.value is Set<*> }
            .mapNotNull { entry ->
                val names = (entry.value as Set<*>).filterIsInstance<String>().toSet()
                names.takeIf { it.isNotEmpty() }?.let { entry.key.removePrefix("custom_album_items_v2:") to it }
            }.toMap()
        val mergedAssignments = (legacyAssignments.keys + multiAssignments.keys).associateWith { key ->
            legacyAssignments[key].orEmpty() + multiAssignments[key].orEmpty()
        }
        customAlbumAssignments = mergedAssignments
        prefs.edit()
            .also { editor ->
                legacyAssignments.keys.forEach { editor.remove("custom_album_item:$it") }
                mergedAssignments.forEach { (key, names) -> editor.putStringSet("custom_album_items_v2:$key", names) }
            }
            .apply()
    }
    fun toggleFavorite(uri: Uri) {
        val key = uri.toString()
        val updated = if (key in favoriteUris) favoriteUris - key else favoriteUris + key
        favoriteUris = updated
        context.getSharedPreferences("luo_gallery", android.content.Context.MODE_PRIVATE)
            .edit().putStringSet("favorites", updated.toSet()).apply()
    }

    fun removeFavoritesFor(keys: Set<String>) {
        if (keys.isEmpty()) return
        val updated = favoriteUris - keys
        if (updated != favoriteUris) {
            favoriteUris = updated
            context.getSharedPreferences("luo_gallery", android.content.Context.MODE_PRIVATE)
                .edit().putStringSet("favorites", updated).apply()
        }
    }
    fun assignSelectedToCollection(name: String) {
        val cleanName = name.trim()
        if (cleanName.isEmpty() || selectedUris.isEmpty()) return
        val updatedNames = customAlbumNames + cleanName
        val updatedAssignments = customAlbumAssignments.toMutableMap()
        selectedUris.forEach { key -> updatedAssignments[key] = updatedAssignments[key].orEmpty() + cleanName }
        customAlbumNames = updatedNames
        customAlbumAssignments = updatedAssignments
        context.getSharedPreferences("luo_gallery", android.content.Context.MODE_PRIVATE)
            .edit()
            .putStringSet("custom_album_names", updatedNames)
            .also { editor -> selectedUris.forEach { key -> editor.putStringSet("custom_album_items_v2:$key", updatedAssignments[key].orEmpty()) } }
            .apply()
        selectedAlbum = cleanName
        filter = "ALL"
        showAlbumOverview = false
        multiSelectMode = false
        selectedUris = emptySet()
        showCollectionDialog = false
        Toast.makeText(context, "Added to $cleanName", Toast.LENGTH_SHORT).show()
    }

    fun removeSelectedFromCollection(name: String) {
        if (name !in customAlbumNames || selectedUris.isEmpty()) return
        val updatedAssignments = customAlbumAssignments.toMutableMap()
        val changedKeys = selectedUris.toSet()
        changedKeys.forEach { key ->
            val remaining = updatedAssignments[key].orEmpty() - name
            if (remaining.isEmpty()) updatedAssignments.remove(key) else updatedAssignments[key] = remaining
        }
        customAlbumAssignments = updatedAssignments
        context.getSharedPreferences("luo_gallery", android.content.Context.MODE_PRIVATE)
            .edit()
            .also { editor ->
                changedKeys.forEach { key ->
                    val remaining = updatedAssignments[key]
                    if (remaining.isNullOrEmpty()) editor.remove("custom_album_items_v2:$key")
                    else editor.putStringSet("custom_album_items_v2:$key", remaining)
                }
            }
            .apply()
        selectedUris = emptySet()
        Toast.makeText(context, "Removed selected items from $name · originals kept", Toast.LENGTH_SHORT).show()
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
        if (pendingTrashRestore != null) {
            if (result.resultCode == Activity.RESULT_OK) {
                val restoring = pendingTrashRestore == true
                selected = null
                selectedUris = emptySet()
                multiSelectMode = false
                Toast.makeText(context, if (restoring) "Media restored" else "Moved to Recently Deleted", Toast.LENGTH_SHORT).show()
                refreshTick++
            }
            pendingTrashRestore = null
        } else {
            if (result.resultCode == Activity.RESULT_OK) {
                val bulkDeletedKeys = pendingBulkDeleteUris.toSet()
                val deletedKeys = bulkDeletedKeys + listOfNotNull(pendingDelete?.uri?.toString())
                removeFavoritesFor(deletedKeys)
                if (bulkDeletedKeys.isNotEmpty()) {
                    selected = null
                    selectedUris = emptySet()
                    multiSelectMode = false
                    Toast.makeText(context, "${bulkDeletedKeys.size} items deleted", Toast.LENGTH_SHORT).show()
                } else {
                    selected = null
                    Toast.makeText(context, "Media deleted", Toast.LENGTH_SHORT).show()
                }
                refreshTick++
            }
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
                        removeFavoritesFor(setOf(item.uri.toString()))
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

    fun requestTrash(items: List<GalleryEntry>, restore: Boolean) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R || items.isEmpty() || items.any { it.uri.authority != "media" }) {
            Toast.makeText(context, "Recently Deleted requires Android 11+ media items.", Toast.LENGTH_LONG).show()
            return
        }
        runCatching { MediaStore.createTrashRequest(context.contentResolver, items.map { it.uri }, !restore) }
            .onSuccess { request ->
                pendingTrashRestore = restore
                deleteIntentLauncher.launch(IntentSenderRequest.Builder(request.intentSender).build())
            }
            .onFailure {
                pendingTrashRestore = null
                Toast.makeText(context, "Android couldn't open the Recently Deleted confirmation.", Toast.LENGTH_LONG).show()
            }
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
                        removeFavoritesFor(setOf(item.uri.toString()))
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

    val albums = remember(entries, customAlbumNames) { (entries.filter { !it.isTrashed }.map { it.album }.filter { it.isNotBlank() } + customAlbumNames).distinct().sortedWith(compareBy<String> { if (it in customAlbumNames) 0 else 1 }.thenBy { it.lowercase() }) }
    val albumMedia = remember(entries, customAlbumAssignments) {
        val grouped = mutableMapOf<String, MutableList<GalleryEntry>>()
        entries.filterNot { it.isTrashed }.forEach { media ->
            if (media.album.isNotBlank()) grouped.getOrPut(media.album) { mutableListOf() }.add(media)
            customAlbumAssignments[media.uri.toString()].orEmpty().forEach { collection ->
                if (collection != media.album) grouped.getOrPut(collection) { mutableListOf() }.add(media)
            }
        }
        grouped.mapValues { (_, media) -> media.distinctBy { it.uri } }
    }
    val visible = remember(entries, favoriteUris, customAlbumAssignments, filter, selectedAlbum, searchText, sortOrder) {
        entries.filter { item ->
            val typeMatches = galleryMatchesCategory(
                filter = if (filter == "TRASH") "ALL" else filter,
                name = item.name,
                album = item.album,
                isVideo = item.video,
                isFavourite = item.uri.toString() in favoriteUris,
                dateSeconds = item.date,
                nowSeconds = System.currentTimeMillis() / 1_000L
            ) && (if (filter == "TRASH") item.isTrashed else !item.isTrashed)
            val assignedCollections = customAlbumAssignments[item.uri.toString()].orEmpty()
            val albumMatches = selectedAlbum == "ALL" || item.album == selectedAlbum || selectedAlbum in assignedCollections
            val searchMatches = searchText.isBlank() || item.name.contains(searchText, ignoreCase = true) ||
                item.album.contains(searchText, ignoreCase = true) || assignedCollections.any { it.contains(searchText, ignoreCase = true) }
            typeMatches && albumMatches && searchMatches
        }.let { media ->
            when (sortOrder) {
                "OLDEST" -> media.sortedBy { it.date }
                "NAME" -> media.sortedBy { it.name.lowercase() }
                "LARGEST" -> gallerySortBySize(media, { it.sizeBytes }, descending = true)
                "SMALLEST" -> gallerySortBySize(media, { it.sizeBytes }, descending = false)
                else -> media.sortedByDescending { it.date }
            }
        }
    }
    val timeline = remember(visible, sortOrder) {
        if (sortOrder == "NAME" || sortOrder == "LARGEST" || sortOrder == "SMALLEST") mapOf("All media" to visible) else visible.groupBy { galleryDateLabel(it.date) }
    }
    LaunchedEffect(slideshowActive, selected?.uri, visible) {
        if (!slideshowActive) return@LaunchedEffect
        val photos = visible.filterNot { it.video }
        if (photos.isEmpty() || selected?.video == true) {
            slideshowActive = false
            return@LaunchedEffect
        }
        delay(4_000L)
        val currentIndex = photos.indexOfFirst { it.uri == selected?.uri }
        val nextIndex = galleryNextSlideshowIndex(currentIndex, photos.size) ?: return@LaunchedEffect
        selected = photos[nextIndex]
    }
    LuoGlassBackdrop {
        Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().imePadding().padding(horizontal = 18.dp)) {
            Row(
                Modifier.fillMaxWidth().padding(top = 8.dp, bottom = 14.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                LuoGlassIconButton(onClick = onClose) {
                    Icon(Icons.Rounded.ArrowBack, "Back", tint = GallerySilver, modifier = Modifier.size(19.dp))
                }
                Column(Modifier.weight(1f).padding(start = 12.dp)) {
                    Text("Gallery", color = GallerySilver, fontSize = 17.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 0.15.sp)
                    Text(
                        if (multiSelectMode) "${selectedUris.size} selected" else "${visible.size} moments · photos and videos",
                        color = GalleryMuted,
                        fontSize = 10.sp
                    )
                }
                LuoGlassIconButton(onClick = { showAlbumOverview = !showAlbumOverview }) {
                    Icon(
                        Icons.Rounded.Collections,
                        if (showAlbumOverview) "Close albums" else "Browse albums",
                        tint = if (showAlbumOverview) Color(0xFF8CCBFF) else GallerySilver,
                        modifier = Modifier.size(19.dp)
                    )
                }
                Box {
                    LuoGlassIconButton(onClick = { showGalleryMenu = true }) {
                        Icon(Icons.Rounded.MoreVert, "Gallery actions", tint = GallerySilver, modifier = Modifier.size(19.dp))
                    }
                    DropdownMenu(expanded = showGalleryMenu, onDismissRequest = { showGalleryMenu = false }) {
                        DropdownMenuItem(
                            text = { Text(if (multiSelectMode) "Exit selection" else "Select items") },
                            leadingIcon = { Icon(Icons.Rounded.Checklist, null) },
                            onClick = {
                                showGalleryMenu = false
                                multiSelectMode = !multiSelectMode
                                selectedUris = emptySet()
                            }
                        )
                        DropdownMenuItem(
                            text = { Text("Living Gallery · Memory Universe") },
                            leadingIcon = { Icon(Icons.Rounded.AutoAwesome, null) },
                            onClick = {
                                showGalleryMenu = false
                                context.startActivity(Intent(context, GalleryExperienceActivity::class.java))
                            }
                        )
                        DropdownMenuItem(
                            text = { Text("Video projects") },
                            leadingIcon = { Icon(Icons.Rounded.Movie, null) },
                            onClick = {
                                showGalleryMenu = false
                                context.startActivity(Intent(context, GalleryVideoProjectLibraryActivity::class.java))
                            }
                        )
                        DropdownMenuItem(
                            text = { Text("Import photos or videos") },
                            leadingIcon = { Icon(Icons.Rounded.Add, null) },
                            onClick = { showGalleryMenu = false; importPicker.launch(arrayOf("image/*", "video/*")) }
                        )
                        DropdownMenuItem(
                            text = { Text("Refresh library") },
                            leadingIcon = { Icon(Icons.Rounded.Refresh, null) },
                            enabled = !loading,
                            onClick = { showGalleryMenu = false; refreshTick++ }
                        )
                    }
                }
            }
            if (hasLimitedGalleryAccess(context)) {
                Surface(
                    modifier = Modifier.fillMaxWidth().padding(bottom = 10.dp),
                    color = Color(0x332F3A49),
                    shape = RoundedCornerShape(14.dp),
                    border = androidx.compose.foundation.BorderStroke(1.dp, Color(0x336D7179))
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
                        enabled = visible.isNotEmpty(),
                        onClick = {
                            val visibleKeys = visible.map { it.uri.toString() }.toSet()
                            selectedUris = (selectedUris - visibleKeys) + (visibleKeys - selectedUris)
                        }
                    ) {
                        Icon(Icons.Rounded.Flip, null)
                        Spacer(Modifier.width(5.dp))
                        Text("Invert")
                    }
                    if (filter == "TRASH") {
                        OutlinedButton(
                            onClick = {
                                val chosen = entries.filter { it.uri.toString() in selectedUris && it.isTrashed }
                                requestTrash(chosen, restore = true)
                            },
                            enabled = selectedUris.isNotEmpty(),
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(Icons.Rounded.Restore, null)
                            Spacer(Modifier.width(5.dp))
                            Text("Restore")
                        }
                        OutlinedButton(
                            onClick = { bulkDeleteConfirmation = true },
                            enabled = selectedUris.isNotEmpty(),
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(Icons.Rounded.DeleteForever, null)
                            Spacer(Modifier.width(5.dp))
                            Text("Delete permanently")
                        }
                    } else {
                        if (selectedAlbum in customAlbumNames) {
                            OutlinedButton(
                                enabled = selectedUris.isNotEmpty(),
                                onClick = { removeSelectedFromCollection(selectedAlbum) },
                                modifier = Modifier.weight(1f)
                            ) {
                                Icon(Icons.Rounded.RemoveCircleOutline, null)
                                Spacer(Modifier.width(5.dp))
                                Text("Remove from collection")
                            }
                        }
                        OutlinedButton(
                            enabled = selectedUris.isNotEmpty(),
                            onClick = {
                                val chosen = entries.filter { it.uri.toString() in selectedUris && !it.isTrashed }
                                if (chosen.isNotEmpty()) {
                                    val shareMime = if (chosen.all { it.video }) "video/*" else if (chosen.all { !it.video }) "image/*" else "*/*"
                                    if (!LuoShare.shareUris(context, chosen.map { it.uri }, shareMime, "Share ${chosen.size} items")) {
                                        Toast.makeText(context, "Couldn't share the selected media.", Toast.LENGTH_LONG).show()
                                    }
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
                                val chosen = entries.filter { it.uri.toString() in selectedUris && !it.isTrashed }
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
                            onClick = { newCollectionName = ""; showCollectionDialog = true },
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(Icons.Rounded.CreateNewFolder, null)
                            Spacer(Modifier.width(5.dp))
                            Text("Collection")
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
                        OutlinedButton(
                            onClick = { bulkDeleteConfirmation = true },
                            enabled = selectedUris.isNotEmpty(),
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(Icons.Rounded.DeleteOutline, null)
                            Spacer(Modifier.width(5.dp))
                            Text(if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) "Recently Deleted" else "Delete")
                        }
                    }
                }
            }
            Row(
                Modifier.fillMaxWidth().padding(top = 1.dp, bottom = 11.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(Modifier.weight(1f)) {
                    Text(
                        when {
                            showAlbumOverview -> "YOUR ALBUMS"
                            filter == "TRASH" -> "RECENTLY DELETED"
                            selectedAlbum in customAlbumNames -> "PERSONAL COLLECTION"
                            selectedAlbum != "ALL" -> "ALBUM"
                            else -> "YOUR LIBRARY"
                        },
                        color = Color(0xFF8CCBFF),
                        fontSize = 9.sp,
                        letterSpacing = 2.0.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                    AnimatedContent(
                        targetState = when {
                            showAlbumOverview -> "Collections"
                            filter == "TRASH" -> "Recently deleted"
                            selectedAlbum != "ALL" -> selectedAlbum
                            else -> "Your moments"
                        },
                        transitionSpec = {
                            (fadeIn(tween(180)) + slideInVertically { it / 4 }) togetherWith
                                (fadeOut(tween(120)) + slideOutVertically { -it / 5 })
                        },
                        label = "gallerySectionTitle"
                    ) { title ->
                        Text(
                            title,
                            color = GallerySilver,
                            fontSize = 25.sp,
                            fontWeight = FontWeight.Light
                        )
                    }
                }
                Surface(
                    color = Color(0x1EFFFFFF),
                    shape = CircleShape,
                    border = BorderStroke(1.dp, Color(0x22FFFFFF))
                ) {
                    Text(
                        "${visible.size} items",
                        color = GalleryMuted,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Medium,
                        modifier = Modifier.padding(horizontal = 11.dp, vertical = 7.dp)
                    )
                }
            }
            Surface(
                modifier = Modifier.fillMaxWidth().padding(bottom = 10.dp),
                color = Color(0x1BFFFFFF),
                shape = RoundedCornerShape(17.dp),
                border = BorderStroke(1.dp, Color(0x338CCBFF))
            ) {
                Row(
                    Modifier.fillMaxWidth().height(48.dp).padding(horizontal = 14.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(Icons.Rounded.Search, "Search", tint = GalleryMuted, modifier = Modifier.size(19.dp))
                    Spacer(Modifier.width(11.dp))
                    BasicTextField(
                        value = searchText,
                        onValueChange = { searchText = it },
                        modifier = Modifier.weight(1f),
                        singleLine = true,
                        textStyle = TextStyle(color = GallerySilver, fontSize = 13.sp),
                        cursorBrush = SolidColor(Color(0xFF8CCBFF)),
                        decorationBox = { innerTextField ->
                            Box(contentAlignment = Alignment.CenterStart) {
                                if (searchText.isEmpty()) {
                                    Text("Search your library", color = GalleryMuted, fontSize = 12.sp)
                                }
                                innerTextField()
                            }
                        }
                    )
                    AnimatedVisibility(visible = searchText.isNotEmpty(), enter = fadeIn(tween(120)), exit = fadeOut(tween(100))) {
                        IconButton(onClick = { searchText = "" }, modifier = Modifier.size(32.dp)) {
                            Icon(Icons.Rounded.Close, "Clear search", tint = GalleryMuted, modifier = Modifier.size(17.dp))
                        }
                    }
                }
            }
            Row(
                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(bottom = 9.dp),
                horizontalArrangement = Arrangement.spacedBy(7.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                (listOf("ALL", "PHOTOS", "VIDEOS", "FAVOURITES", "SCREENSHOTS", "DOWNLOADS", "RECENT") +
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) listOf("TRASH") else emptyList()
                ).forEach { tab ->
                    GalleryCategoryChip(
                        label = if (tab == "TRASH") "Recently deleted" else tab.lowercase().replaceFirstChar { it.uppercase() },
                        selected = filter == tab,
                        onClick = {
                            filter = tab
                            selectedUris = emptySet()
                            if (tab == "TRASH") selectedAlbum = "ALL"
                        }
                    )
                }
            }
            Row(
                Modifier.fillMaxWidth().padding(bottom = if (showAdvancedFilters) 4.dp else 12.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                TextButton(onClick = { showAdvancedFilters = !showAdvancedFilters }) {
                    Icon(Icons.Rounded.Tune, null, modifier = Modifier.size(17.dp))
                    Spacer(Modifier.width(5.dp))
                    Text(if (showAdvancedFilters) "Hide options" else "Sort & albums")
                }
                Spacer(Modifier.weight(1f))
                Text(
                    "${visible.size} items",
                    color = GalleryMuted,
                    fontSize = 11.sp
                )
            }
            if (showAdvancedFilters) {
                LazyRow(
                    horizontalArrangement = Arrangement.spacedBy(7.dp),
                    contentPadding = PaddingValues(bottom = 7.dp)
                ) {
                    item { FilterChip(selected = sortOrder == "NEWEST", onClick = { sortOrder = "NEWEST" }, label = { Text("Newest") }) }
                    item { FilterChip(selected = sortOrder == "OLDEST", onClick = { sortOrder = "OLDEST" }, label = { Text("Oldest") }) }
                    item { FilterChip(selected = sortOrder == "NAME", onClick = { sortOrder = "NAME" }, label = { Text("Name") }) }
                    item { FilterChip(selected = sortOrder == "LARGEST", onClick = { sortOrder = "LARGEST" }, label = { Text("Largest") }) }
                    item { FilterChip(selected = sortOrder == "SMALLEST", onClick = { sortOrder = "SMALLEST" }, label = { Text("Smallest") }) }
                }
                if (albums.isNotEmpty()) {
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(7.dp), contentPadding = PaddingValues(bottom = 10.dp)) {
                        item { FilterChip(selected = selectedAlbum == "ALL", onClick = { selectedAlbum = "ALL" }, label = { Text("All albums") }) }
                        items(albums.size) { index ->
                            val album = albums[index]
                            FilterChip(selected = selectedAlbum == album, onClick = { selectedAlbum = album; selectedUris = emptySet() }, label = { Text(album) })
                        }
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
            } else if (showAlbumOverview) {
                AnimatedVisibility(
                    visible = true,
                    modifier = Modifier.fillMaxWidth().weight(1f),
                    enter = fadeIn(tween(220)) + slideInHorizontally { it / 12 },
                    exit = fadeOut(tween(130)) + slideOutHorizontally { -it / 16 },
                    label = "galleryAlbumBrowserTransition"
                ) {
                Column(Modifier.fillMaxSize().animateContentSize(tween(240))) {
                    Row(Modifier.fillMaxWidth().padding(bottom = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text("YOUR ALBUMS", color = GallerySilver, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
                            Text("${albums.size} albums & collections · ${entries.count { !it.isTrashed }} items", color = GalleryMuted, fontSize = 11.sp)
                            Text("Hold a personal collection to rename or remove it.", color = GalleryMuted, fontSize = 10.sp)
                        }
                        TextButton(onClick = { selectedAlbum = "ALL"; showAlbumOverview = false }) { Text("All media", color = GallerySilver) }
                    }
                    if (albums.isEmpty()) {
                        Box(
                            Modifier.fillMaxWidth().weight(1f).padding(horizontal = 24.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                Surface(
                                    shape = CircleShape,
                                    color = Color(0x1D8CCBFF),
                                    border = BorderStroke(1.dp, Color(0x448CCBFF)),
                                    modifier = Modifier.size(84.dp)
                                ) {
                                    Box(contentAlignment = Alignment.Center) {
                                        Icon(Icons.Rounded.FolderOpen, null, tint = Color(0xFF9BCBEE), modifier = Modifier.size(34.dp))
                                    }
                                }
                                Text("Your albums will appear here", color = GallerySilver, fontSize = 18.sp, fontWeight = FontWeight.Light,
                                    modifier = Modifier.padding(top = 19.dp))
                                Text("Import photos or videos to build your library. You can organize them into personal collections later.",
                                    color = GalleryMuted, fontSize = 12.sp, lineHeight = 18.sp, textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                                    modifier = Modifier.padding(top = 8.dp))
                                GalleryCategoryChip("Import media", selected = true) {
                                    importPicker.launch(arrayOf("image/*", "video/*"))
                                }
                            }
                        }
                    } else {
                    LazyVerticalGrid(
                        state = albumGridState,
                        columns = GridCells.Adaptive(132.dp),
                        contentPadding = PaddingValues(bottom = 24.dp),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                        modifier = Modifier.fillMaxWidth().weight(1f)
                    ) {
                        items(albums, key = { it }) { album ->
                            val albumItems = albumMedia[album].orEmpty().sortedByDescending { it.date }
                            val previews = albumItems.take(4)
                            val isPersonalCollection = album in customAlbumNames
                            LuoGlassPressable(
                                onClick = { selectedAlbum = album; filter = "ALL"; showAlbumOverview = false },
                                modifier = Modifier.fillMaxWidth().aspectRatio(0.88f).luoMotionGestures(
                                    onLongPress = {
                                        if (isPersonalCollection) {
                                            manageCollectionName = album
                                            renamingCollectionName = album
                                        }
                                    }
                                ),
                                shape = RoundedCornerShape(19.dp)
                            ) {
                                Box(
                                    Modifier.fillMaxSize()
                                        .background(Brush.linearGradient(listOf(Color(0xFF202A38), Color(0xFF10151D))))
                                        .border(1.dp, Color(0x2EFFFFFF), RoundedCornerShape(19.dp))
                                ) {
                                    if (previews.isEmpty()) {
                                        Box(
                                            Modifier.fillMaxSize().background(
                                                Brush.radialGradient(
                                                    listOf(Color(0x554D8CC5), Color.Transparent),
                                                    radius = 430f
                                                )
                                            ),
                                            contentAlignment = Alignment.Center
                                        ) {
                                            Icon(
                                                if (isPersonalCollection) Icons.Rounded.Collections else Icons.Rounded.Folder,
                                                contentDescription = null,
                                                tint = Color(0xFF9BCBEE),
                                                modifier = Modifier.size(42.dp)
                                            )
                                        }
                                    } else if (previews.size == 1) {
                                        AsyncImage(
                                            model = previews[0].uri,
                                            contentDescription = "$album album cover",
                                            contentScale = ContentScale.Crop,
                                            modifier = Modifier.fillMaxWidth().fillMaxHeight(0.78f)
                                        )
                                    } else {
                                        Column(Modifier.fillMaxWidth().fillMaxHeight(0.78f)) {
                                            Row(Modifier.weight(1f).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                                                previews.take(2).forEach { preview ->
                                                    AsyncImage(
                                                        model = preview.uri,
                                                        contentDescription = null,
                                                        contentScale = ContentScale.Crop,
                                                        modifier = Modifier.weight(1f).fillMaxHeight()
                                                    )
                                                }
                                            }
                                            if (previews.size > 2) {
                                                Spacer(Modifier.height(2.dp))
                                                Row(Modifier.weight(1f).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                                                    previews.drop(2).forEach { preview ->
                                                        AsyncImage(
                                                            model = preview.uri,
                                                            contentDescription = null,
                                                            contentScale = ContentScale.Crop,
                                                            modifier = Modifier.weight(1f).fillMaxHeight()
                                                        )
                                                    }
                                                }
                                            }
                                        }
                                    }
                                    Box(
                                        Modifier.fillMaxSize().background(
                                            Brush.verticalGradient(
                                                colorStops = arrayOf(
                                                    0.38f to Color.Transparent,
                                                    0.62f to Color(0x6610151D),
                                                    1f to Color(0xF20A0D13)
                                                )
                                            )
                                        )
                                    )
                                    Column(Modifier.align(Alignment.BottomStart).fillMaxWidth().padding(horizontal = 11.dp, vertical = 10.dp)) {
                                        Row(verticalAlignment = Alignment.CenterVertically) {
                                            Text(
                                                album,
                                                color = Color.White,
                                                fontSize = 13.sp,
                                                fontWeight = FontWeight.SemiBold,
                                                maxLines = 1,
                                                modifier = Modifier.weight(1f)
                                            )
                                            if (isPersonalCollection) {
                                                Icon(
                                                    Icons.Rounded.Bookmark,
                                                    contentDescription = "Personal collection",
                                                    tint = Color(0xFF9BCBEE),
                                                    modifier = Modifier.size(13.dp)
                                                )
                                            }
                                        }
                                        Text(
                                            "${albumItems.size} ${if (albumItems.size == 1) "item" else "items"}",
                                            color = Color(0xFFD2D8E2),
                                            fontSize = 10.sp
                                        )
                                    }
                                }
                            }
                        }
                    }
                    }
                }
                }
            } else if (visible.isEmpty()) {
                val emptyTitle = when {
                    searchText.isNotBlank() -> "No matches found"
                    filter == "TRASH" -> "Recently Deleted is empty"
                    selectedAlbum != "ALL" -> "This collection is empty"
                    filter != "ALL" -> "Nothing in this view"
                    else -> "Your gallery is waiting"
                }
                val emptyDescription = when {
                    searchText.isNotBlank() -> "Try another name or clear your search to see your library again."
                    filter == "TRASH" -> "Items you move here stay recoverable for a while, before Android removes them permanently."
                    selectedAlbum != "ALL" -> "Add photos and videos to this collection. Your original files will stay safely in place."
                    filter != "ALL" -> "There are no items in this category right now. Explore your full library instead."
                    else -> "Photos and videos on your device will appear here automatically."
                }
                val emptyIcon = when {
                    searchText.isNotBlank() -> Icons.Rounded.Search
                    filter == "TRASH" -> Icons.Rounded.DeleteOutline
                    selectedAlbum != "ALL" -> Icons.Rounded.Collections
                    filter != "ALL" -> Icons.Rounded.FilterList
                    else -> Icons.Rounded.PhotoLibrary
                }
                AnimatedContent(
                    targetState = Triple(emptyTitle, emptyDescription, emptyIcon),
                    transitionSpec = {
                        (fadeIn(tween(220)) + scaleIn(initialScale = 0.96f, animationSpec = tween(220))) togetherWith
                            (fadeOut(tween(130)) + scaleOut(targetScale = 0.98f, animationSpec = tween(130)))
                    },
                    label = "galleryEmptyState"
                ) { state ->
                    Box(Modifier.fillMaxSize().padding(horizontal = 28.dp), contentAlignment = Alignment.Center) {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.Center,
                            modifier = Modifier.fillMaxWidth().animateContentSize()
                        ) {
                            Surface(
                                shape = CircleShape,
                                color = Color(0x1D8CCBFF),
                                border = BorderStroke(1.dp, Color(0x448CCBFF)),
                                modifier = Modifier.size(92.dp)
                            ) {
                                Box(
                                    contentAlignment = Alignment.Center,
                                    modifier = Modifier.background(
                                        Brush.radialGradient(listOf(Color(0x334F9DD8), Color.Transparent))
                                    )
                                ) {
                                    Icon(state.third, contentDescription = null, tint = Color(0xFF9BCBEE), modifier = Modifier.size(37.dp))
                                }
                            }
                            Text(
                                state.first,
                                color = GallerySilver,
                                fontSize = 20.sp,
                                fontWeight = FontWeight.Light,
                                modifier = Modifier.padding(top = 21.dp)
                            )
                            Text(
                                state.second,
                                color = GalleryMuted,
                                fontSize = 12.sp,
                                lineHeight = 18.sp,
                                modifier = Modifier.padding(top = 8.dp),
                                textAlign = androidx.compose.ui.text.style.TextAlign.Center
                            )
                            Row(
                                horizontalArrangement = Arrangement.spacedBy(9.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.padding(top = 22.dp)
                            ) {
                                if (searchText.isNotBlank()) {
                                    GalleryCategoryChip("Clear search", selected = true) { searchText = "" }
                                } else if (filter == "TRASH") {
                                    GalleryCategoryChip("Refresh", selected = true) { refreshTick++ }
                                } else if (selectedAlbum != "ALL") {
                                    GalleryCategoryChip("All moments", selected = true) {
                                        selectedAlbum = "ALL"
                                        showAlbumOverview = false
                                    }
                                } else if (filter != "ALL") {
                                    GalleryCategoryChip("Show everything", selected = true) { filter = "ALL" }
                                } else {
                                    GalleryCategoryChip("Refresh", selected = true) { refreshTick++ }
                                    GalleryCategoryChip("Import", selected = false) {
                                        importPicker.launch(arrayOf("image/*", "video/*"))
                                    }
                                }
                            }
                        }
                    }
                }
            } else {
                LazyVerticalGrid(
                    state = mediaGridState,
                    columns = GridCells.Fixed(gridColumns),
                    contentPadding = PaddingValues(bottom = 24.dp),
                    horizontalArrangement = Arrangement.spacedBy(7.dp),
                    verticalArrangement = Arrangement.spacedBy(7.dp),
                    modifier = (if (fanMode) Modifier.height(1.dp) else Modifier.weight(1f)).luoMotionGestures(
                        onPinch = { scale ->
                            gridPinchAccumulator = (gridPinchAccumulator * scale).coerceIn(0.5f, 2f)
                            when {
                                gridPinchAccumulator >= 1.24f && gridColumns > 2 -> {
                                    gridColumns -= 1
                                    gridPinchAccumulator = 1f
                                }
                                gridPinchAccumulator >= 1.24f && gridColumns <= 2 && !fanMode -> {
                                    fanMode = true
                                    scatterMode = false
                                    fanPreviewIndex = 0
                                    gridPinchAccumulator = 1f
                                }
                                gridPinchAccumulator <= 0.81f && scatterMode -> {
                                    scatterMode = false
                                    gridPinchAccumulator = 1f
                                }
                                gridPinchAccumulator <= 0.81f && fanMode -> {
                                    fanMode = false
                                    gridPinchAccumulator = 1f
                                }
                                gridPinchAccumulator <= 0.81f && gridColumns < 6 -> {
                                    gridColumns += 1
                                    gridPinchAccumulator = 1f
                                }
                            }
                        }
                    )
                ) {
                    timeline.forEach { (day, dayItems) ->
                        item(span = { GridItemSpan(maxLineSpan) }) {
                            Text(day, color = GallerySilver, fontSize = 13.sp, fontWeight = FontWeight.SemiBold,
                                modifier = Modifier.fillMaxWidth().padding(top = 13.dp, bottom = 5.dp))
                        }
                        items(dayItems, key = { it.uri.toString() }) { item ->
                            val scatterIndex = dayItems.indexOfFirst { it.uri == item.uri }.coerceAtLeast(0)
                            val isSelected = item.uri.toString() in selectedUris
                            val selectionTint by animateColorAsState(
                                targetValue = if (isSelected) Color(0x335EA8E8) else Color.Transparent,
                                animationSpec = tween(170),
                                label = "galleryTileSelection"
                            )
                            LuoGlassPressable(
                                onClick = {
                                    if (multiSelectMode) {
                                        val key = item.uri.toString()
                                        selectedUris = if (key in selectedUris) selectedUris - key else selectedUris + key
                                    } else selected = item
                                    swipedMediaKey = null
                                },
                                modifier = Modifier.fillMaxWidth().aspectRatio(1f).graphicsLayer {
                                    rotationZ = if (scatterMode) ((scatterIndex % 5) - 2) * 2.1f else 0f
                                    translationX = if (scatterMode) ((scatterIndex % 3) - 1) * 5f else 0f
                                    translationY = if (scatterMode) (scatterIndex % 2) * 4f else 0f
                                }.luoMotionGestures(
                                    swipeDirections = setOf(LuoMotionSwipe.LEFT, LuoMotionSwipe.RIGHT),
                                    onSwipe = { direction ->
                                        swipedMediaKey = if (direction == LuoMotionSwipe.LEFT) item.uri.toString() else null
                                    },
                                    onLongPress = {
                                        swipedMediaKey = null
                                        multiSelectMode = true
                                        selectedUris = selectedUris + item.uri.toString()
                                    }
                                ),
                                shape = RoundedCornerShape(13.dp)
                            ) {
                                Box(Modifier.fillMaxSize().background(Color(0xFF171B22))) {
                                AsyncImage(model = item.uri, contentDescription = item.name, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
                                Column(modifier = Modifier.align(Alignment.TopStart).padding(5.dp)) {
                                    AnimatedVisibility(
                                        visible = !item.isTrashed && !multiSelectMode && swipedMediaKey == item.uri.toString(),
                                        enter = fadeIn() + slideInHorizontally { -it / 3 },
                                        exit = fadeOut() + slideOutHorizontally { -it / 3 }
                                    ) {
                                    Row(
                                        Modifier.background(Color(0xDD090B10), RoundedCornerShape(50)).padding(horizontal = 3.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        IconButton(
                                            onClick = {
                                                val mime = item.mimeType ?: if (item.video) "video/*" else "image/*"
                                                if (!LuoShare.shareUris(context, listOf(item.uri), mime, "Share media")) {
                                                    Toast.makeText(context, "Couldn't share this media item.", Toast.LENGTH_LONG).show()
                                                }
                                                swipedMediaKey = null
                                            },
                                            modifier = Modifier.size(34.dp)
                                        ) { Icon(Icons.Rounded.Share, "Share ${item.name}", tint = Color.White, modifier = Modifier.size(17.dp)) }
                                        IconButton(
                                            onClick = {
                                                toggleFavorite(item.uri)
                                                swipedMediaKey = null
                                            },
                                            modifier = Modifier.size(34.dp)
                                        ) {
                                            Icon(
                                                if (item.uri.toString() in favoriteUris) Icons.Rounded.Star else Icons.Rounded.StarBorder,
                                                if (item.uri.toString() in favoriteUris) "Remove favourite" else "Add favourite",
                                                tint = if (item.uri.toString() in favoriteUris) Color(0xFFFFD66B) else Color.White,
                                                modifier = Modifier.size(17.dp)
                                            )
                                        }
                                        IconButton(
                                            onClick = {
                                                openMediaMenuFor = item.uri.toString()
                                                selected = item
                                                swipedMediaKey = null
                                            },
                                            modifier = Modifier.size(34.dp)
                                        ) { Icon(Icons.Rounded.MoreVert, "More actions for ${item.name}", tint = Color.White, modifier = Modifier.size(17.dp)) }
                                    }
                                    }
                                }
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
                                if (!item.isTrashed && item.uri.toString() in favoriteUris) {
                                    Surface(
                                        modifier = Modifier.align(Alignment.TopEnd).padding(6.dp).size(21.dp),
                                        shape = CircleShape,
                                        color = Color(0xB8090B10),
                                        border = BorderStroke(1.dp, Color(0x55FFD66B))
                                    ) {
                                        Box(contentAlignment = Alignment.Center) {
                                            Icon(Icons.Rounded.Star, contentDescription = "Favourite", tint = Color(0xFFFFD66B), modifier = Modifier.size(12.dp))
                                        }
                                    }
                                }
                                Box(
                                    Modifier.matchParentSize()
                                        .background(selectionTint)
                                        .border(
                                            width = if (isSelected) 2.dp else 0.5.dp,
                                            color = if (isSelected) Color(0xFF8CCBFF) else Color(0x18FFFFFF),
                                            shape = RoundedCornerShape(13.dp)
                                        )
                                )
                            }
                                }
                            }
                        }
                    }
                }
            }
        }
        if (fanMode && visible.isNotEmpty()) {
            val fanItems = visible.take(8)
            Box(
                Modifier.fillMaxWidth().height(286.dp)
                    .background(Color(0xF5090C12), RoundedCornerShape(24.dp))
                    .border(1.dp, Color(0x557EAED8), RoundedCornerShape(24.dp))
                    .pointerInput(fanItems.size) {
                        detectDragGestures(
                            onDragStart = { point ->
                                fanPreviewIndex = ((point.x / size.width.coerceAtLeast(1) * fanItems.size).toInt()).coerceIn(fanItems.indices)
                            },
                            onDrag = { change, _ ->
                                fanPreviewIndex = ((change.position.x / size.width.coerceAtLeast(1) * fanItems.size).toInt()).coerceIn(fanItems.indices)
                                change.consume()
                            }
                        )
                    }
                    .luoMotionGestures(onPinch = { scale ->
                        if (scale >= 1.18f) scatterMode = true
                        else if (scale <= 0.84f && scatterMode) scatterMode = false
                        else if (scale <= 0.84f) fanMode = false
                    }),
                contentAlignment = Alignment.Center
            ) {
                fanItems.forEachIndexed { index, memory ->
                    val centered = index - (fanItems.lastIndex / 2f)
                    LuoGlassPressable(
                        onClick = { fanMode = false; selected = memory },
                        modifier = Modifier.align(Alignment.Center)
                            .offset(x = (centered * 25f).dp, y = (kotlin.math.abs(centered) * if (scatterMode) 13f else 7f).dp)
                            .width(172.dp).height(218.dp)
                            .graphicsLayer {
                                rotationZ = centered * if (scatterMode) 10f else 6f
                                val focusScale = if (index == fanPreviewIndex) 1.08f else if (scatterMode) 0.88f else 0.94f
                                scaleX = focusScale
                                scaleY = focusScale
                                shadowElevation = if (index == fanPreviewIndex) 24f else 10f
                            }
                            .zIndex(index.toFloat())
                            .pointerInput(memory.uri, fanItems.size) {
                                detectDragGesturesAfterLongPress(
                                    onDragStart = { fanPreviewIndex = index },
                                    onDrag = { change, _ ->
                                        fanPreviewIndex = ((change.position.x / size.width.coerceAtLeast(1) * fanItems.size).toInt()).coerceIn(fanItems.indices)
                                        change.consume()
                                    },
                                    onDragEnd = {
                                        val target = fanItems.getOrNull(fanPreviewIndex)
                                        if (target != null && target.uri != memory.uri) {
                                            selectedUris = setOf(memory.uri.toString(), target.uri.toString())
                                            fanMode = false
                                            showCollectionDialog = true
                                        }
                                    }
                                )
                            },
                        shape = RoundedCornerShape(17.dp)
                    ) {
                        Box(Modifier.fillMaxSize().background(Color(0xFF151C26), RoundedCornerShape(17.dp))) {
                            AsyncImage(model = memory.uri, contentDescription = memory.name, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
                            if (index == fanPreviewIndex) {
                                Text(memory.name, color = Color.White, fontSize = 10.sp, maxLines = 1,
                                    modifier = Modifier.align(Alignment.BottomCenter).fillMaxWidth()
                                        .background(Color(0xC9090C12)).padding(horizontal = 8.dp, vertical = 6.dp))
                            }
                        }
                    }
                }
            }
        }
        selected?.let { item ->
            val viewerIndex = visible.indexOfFirst { it.uri == item.uri }
            val filmstripState = rememberLazyListState()
            LaunchedEffect(viewerIndex) {
                if (viewerIndex >= 0) filmstripState.animateScrollToItem(viewerIndex)
            }
            var showMediaMenu by remember(item.uri) { mutableStateOf(openMediaMenuFor == item.uri.toString()) }
            var viewerChromeVisible by remember(item.uri) { mutableStateOf(true) }
            LaunchedEffect(item.uri) {
                if (openMediaMenuFor == item.uri.toString()) openMediaMenuFor = null
            }
            var imageScale by remember(item.uri) { mutableFloatStateOf(1f) }
            val animatedImageScale by animateFloatAsState(
                targetValue = imageScale,
                animationSpec = spring(dampingRatio = 0.78f, stiffness = 360f),
                label = "galleryViewerZoom"
            )
            var imageOffsetX by remember(item.uri) { mutableFloatStateOf(0f) }
            var imageOffsetY by remember(item.uri) { mutableFloatStateOf(0f) }
            var rotationBrowseAccumulator by remember(item.uri) { mutableFloatStateOf(0f) }
            val imageTransformState = rememberTransformableState { zoomChange, panChange, rotationChange ->
                if (zoomChange < 0.90f && imageScale <= 1.03f && !item.video) {
                    slideshowActive = false
                    selected = null
                    gridColumns = (gridColumns + 1).coerceAtMost(6)
                } else {
                    imageScale = (imageScale * zoomChange).coerceIn(1f, 5f)
                    if (imageScale > 1f) {
                        imageOffsetX += panChange.x
                        imageOffsetY += panChange.y
                    } else {
                        imageOffsetX = 0f
                        imageOffsetY = 0f
                    }
                }
                rotationBrowseAccumulator += rotationChange
                if (kotlin.math.abs(rotationBrowseAccumulator) >= 24f && imageScale <= 1.05f && visible.isNotEmpty()) {
                    val current = visible.indexOfFirst { it.uri == item.uri }
                    val step = if (rotationBrowseAccumulator > 0f) 1 else -1
                    val next = (current + step).coerceIn(0, visible.lastIndex)
                    if (current >= 0) {
                        slideshowActive = false
                        selected = visible[next]
                    }
                    rotationBrowseAccumulator = 0f
                }
            }
            var showDetails by remember(item.uri) { mutableStateOf(false) }
            var gestureDragging by remember(item.uri) { mutableStateOf(false) }
            var gestureDragPosition by remember(item.uri) { mutableStateOf(androidx.compose.ui.geometry.Offset.Zero) }
            var activeGestureDropTarget by remember(item.uri) { mutableStateOf<GalleryGestureDropTarget?>(null) }
            var showVaultDropConfirmation by remember(item.uri) { mutableStateOf(false) }
            var showPeopleDropDialog by remember(item.uri) { mutableStateOf(false) }
            var peopleDropDraft by remember(item.uri) { mutableStateOf("") }
            var mediaDetails by remember(item.uri) { mutableStateOf<GalleryMediaDetails?>(null) }
            LaunchedEffect(item.uri, showDetails) {
                if (showDetails && mediaDetails == null) {
                    mediaDetails = withContext(Dispatchers.IO) {
                        readGalleryMediaDetails(context.contentResolver, item)
                    }
                }
            }
            androidx.compose.ui.window.Dialog(onDismissRequest = { slideshowActive = false; selected = null }, properties = androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth = false)) {
                Column(Modifier.fillMaxSize().background(Color(0xF5090B10)).statusBarsPadding().navigationBarsPadding().padding(16.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth()
                            .height(if (viewerChromeVisible) 48.dp else 0.dp)
                            .animateContentSize(tween(190))
                            .clip(RoundedCornerShape(16.dp)),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        LuoGlassIconButton(onClick = { slideshowActive = false; selected = null }) {
                            Icon(Icons.Rounded.ArrowBack, "Back", tint = GallerySilver, modifier = Modifier.size(19.dp))
                        }
                        Column(Modifier.weight(1f).padding(start = 9.dp)) {
                            Text(item.name, color = GallerySilver, fontSize = 12.sp, fontWeight = FontWeight.Medium, maxLines = 1)
                            Text(
                                if (item.video) "VIDEO · ${galleryDuration(item.durationMs)}" else "PHOTO · ${java.time.Instant.ofEpochSecond(item.date).atZone(ZoneId.systemDefault()).format(DateTimeFormatter.ofPattern("MMM d, yyyy"))}",
                                color = GalleryMuted,
                                fontSize = 9.sp,
                                letterSpacing = 0.35.sp,
                                maxLines = 1
                            )
                        }
                        if (!item.video && !item.isTrashed) {
                            IconButton(onClick = { slideshowActive = !slideshowActive }) {
                                Icon(
                                    if (slideshowActive) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                                    contentDescription = if (slideshowActive) "Pause slideshow" else "Start slideshow",
                                    tint = if (slideshowActive) Color(0xFF8CCBFF) else GallerySilver
                                )
                            }
                        }
                        if (!item.isTrashed) {
                            IconButton(onClick = { toggleFavorite(item.uri) }) {
                                Icon(
                                    if (item.uri.toString() in favoriteUris) Icons.Rounded.Star else Icons.Rounded.StarBorder,
                                    contentDescription = if (item.uri.toString() in favoriteUris) "Remove favourite" else "Add favourite",
                                    tint = if (item.uri.toString() in favoriteUris) Color(0xFFFFD66B) else GallerySilver
                                )
                            }
                        }
                        Box {
                            IconButton(onClick = { showMediaMenu = true }) {
                                Icon(Icons.Rounded.MoreVert, "More actions", tint = GallerySilver)
                            }
                            DropdownMenu(expanded = showMediaMenu, onDismissRequest = { showMediaMenu = false; openMediaMenuFor = null }) {
                                if (item.isTrashed) {
                                    DropdownMenuItem(text = { Text("Details") }, leadingIcon = { Icon(Icons.Rounded.Info, null) }, onClick = { showMediaMenu = false; showDetails = true })
                                    DropdownMenuItem(text = { Text("Restore") }, leadingIcon = { Icon(Icons.Rounded.Restore, null) }, onClick = {
                                        showMediaMenu = false
                                        requestTrash(listOf(item), restore = true)
                                    })
                                    DropdownMenuItem(text = { Text("Delete permanently") }, leadingIcon = { Icon(Icons.Rounded.DeleteForever, null, tint = Color(0xFFFFA2A2)) }, onClick = {
                                        showMediaMenu = false
                                        deleteConfirmation = item
                                    })
                                } else {
                                DropdownMenuItem(text = { Text("Details") }, leadingIcon = { Icon(Icons.Rounded.Info, null) }, onClick = {
                                    showMediaMenu = false
                                    showDetails = true
                                })
                                DropdownMenuItem(text = { Text("Share") }, leadingIcon = { Icon(Icons.Rounded.Share, null) }, onClick = {
                                    showMediaMenu = false
                                    if (!LuoShare.shareUris(context, listOf(item.uri), item.mimeType ?: if (item.video) "video/*" else "image/*", "Share media")) {
                                        Toast.makeText(context, "Couldn't share this media item.", Toast.LENGTH_LONG).show()
                                    }
                                })
                                if (item.video) {
                                    DropdownMenuItem(text = { Text("Edit video") }, leadingIcon = { Icon(Icons.Rounded.Movie, null) }, onClick = {
                                        showMediaMenu = false
                                        selected = null
                                        context.startActivity(Intent(context, GalleryVideoEditorActivity::class.java).apply {
                                            putExtra(GalleryVideoEditorActivity.EXTRA_SOURCE_URI, item.uri.toString())
                                            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                        })
                                    })
                                }
                                if (!item.video) {
                                    DropdownMenuItem(
                                        text = { Text(if (slideshowActive) "Pause slideshow" else "Start slideshow") },
                                        leadingIcon = { Icon(if (slideshowActive) Icons.Rounded.Pause else Icons.Rounded.PlayArrow, null) },
                                        onClick = { showMediaMenu = false; slideshowActive = !slideshowActive }
                                    )
                                    DropdownMenuItem(text = { Text("Edit photo") }, leadingIcon = { Icon(Icons.Rounded.AutoFixHigh, null) }, onClick = {
                                        showMediaMenu = false
                                        selected = null
                                        photoEditorLauncher.launch(Intent(context, GalleryPhotoEditorActivity::class.java).apply {
                                            data = item.uri
                                            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                        })
                                    })
                                    DropdownMenuItem(text = { Text("Open in Luo Paint") }, leadingIcon = { Icon(Icons.Rounded.Brush, null) }, onClick = {
                                        showMediaMenu = false
                                        selected = null
                                        val paintIntent = if (AppLockPrefs.isEnabled(context)) {
                                            Intent(context, AppLockActivity::class.java)
                                                .putExtra(AppLockActivity.EXTRA_TARGET, "LuoPaintActivity")
                                                .putExtra(LuoPaintActivity.EXTRA_SOURCE_IMAGE_URI, item.uri.toString())
                                        } else {
                                            Intent(context, LuoPaintActivity::class.java)
                                                .putExtra(LuoPaintActivity.EXTRA_SOURCE_IMAGE_URI, item.uri.toString())
                                        }
                                        paintIntent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                        context.startActivity(paintIntent)
                                    })
                                }
                                DropdownMenuItem(text = { Text("Move to Vault") }, leadingIcon = { Icon(Icons.Rounded.Lock, null) }, onClick = {
                                    showMediaMenu = false
                                    VaultIntents.openUris(context, listOf(item.uri))
                                })
                                DropdownMenuItem(text = { Text(if (item.uri.toString() in favoriteUris) "Remove favourite" else "Add to favourites") }, leadingIcon = { Icon(Icons.Rounded.Star, null) }, onClick = {
                                    showMediaMenu = false
                                    toggleFavorite(item.uri)
                                })
                                if (item.isTrashed) {
                                    DropdownMenuItem(text = { Text("Restore") }, leadingIcon = { Icon(Icons.Rounded.Restore, null) }, onClick = {
                                        showMediaMenu = false
                                        requestTrash(listOf(item), restore = true)
                                    })
                                    DropdownMenuItem(text = { Text("Delete permanently") }, leadingIcon = { Icon(Icons.Rounded.DeleteForever, null, tint = Color(0xFFFFA2A2)) }, onClick = {
                                        showMediaMenu = false
                                        deleteConfirmation = item
                                    })
                                } else {
                                    DropdownMenuItem(text = { Text("Move to Recently Deleted") }, leadingIcon = { Icon(Icons.Rounded.DeleteOutline, null, tint = Color(0xFFFFD08A)) }, onClick = {
                                        showMediaMenu = false
                                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) requestTrash(listOf(item), restore = false)
                                        else deleteConfirmation = item
                                    })

                                }
                            }
                        }
                    }
                    }
                    Box(
                        Modifier
                            .fillMaxWidth()
                            .weight(1f)
                            .padding(vertical = 10.dp)
                            .pointerInput(visible, item.uri) {
                                awaitEachGesture {
                                    val down = awaitFirstDown(
                                        requireUnconsumed = false,
                                        pass = PointerEventPass.Initial
                                    )
                                    var totalX = 0f
                                    var totalY = 0f
                                    var multiTouch = false
                                    val pointerId = down.id
                                    do {
                                        val event = awaitPointerEvent(PointerEventPass.Initial)
                                        if (event.changes.count { it.pressed } > 1) multiTouch = true
                                        val change = event.changes.firstOrNull { it.id == pointerId }
                                        if (change != null && change.pressed) {
                                            val delta = change.position - change.previousPosition
                                            totalX += delta.x
                                            totalY += delta.y
                                        }
                                    } while (event.changes.any { it.pressed })

                                    val horizontalSwipe = !multiTouch && !gestureDragging &&
                                        kotlin.math.abs(totalX) > 80.dp.toPx() &&
                                        kotlin.math.abs(totalX) > kotlin.math.abs(totalY) * 1.25f
                                    val verticalSwipe = !multiTouch && !gestureDragging &&
                                        kotlin.math.abs(totalY) > 86.dp.toPx() &&
                                        kotlin.math.abs(totalY) > kotlin.math.abs(totalX) * 1.2f
                                    if (horizontalSwipe && imageScale <= 1.01f) {
                                        val currentIndex = visible.indexOfFirst { it.uri == item.uri }
                                        if (currentIndex >= 0) {
                                            val nextIndex = galleryViewerSwipeNextIndex(currentIndex, visible.size, totalX)
                                            if (nextIndex != null) {
                                                slideshowActive = false
                                                selected = visible[nextIndex]
                                            } else {
                                                Toast.makeText(context, if (totalX < 0f) "You're at the last item" else "You're at the first item", Toast.LENGTH_SHORT).show()
                                            }
                                        }
                                    } else if (verticalSwipe && imageScale <= 1.01f) {
                                        if (down.position.x >= size.width * 0.82f) {
                                            val currentIndex = visible.indexOfFirst { it.uri == item.uri }
                                            val nextIndex = (currentIndex + if (totalY < 0f) 1 else -1).takeIf { currentIndex >= 0 && it in visible.indices }
                                            if (nextIndex != null) {
                                                slideshowActive = false
                                                selected = visible[nextIndex]
                                            }
                                        } else if (totalY < 0f) {
                                            showDetails = true
                                            viewerChromeVisible = true
                                        } else if (down.position.y >= size.height * 0.70f) {
                                            // A pull beginning at the lower edge sends the photo into collection assignment.
                                            selectedUris = setOf(item.uri.toString())
                                            showCollectionDialog = true
                                            slideshowActive = false
                                            selected = null
                                        } else {
                                            slideshowActive = false
                                            selected = null
                                        }
                                    } else if (!multiTouch && !gestureDragging && imageScale <= 1.01f &&
                                        kotlin.math.abs(totalX) > 72.dp.toPx() &&
                                        kotlin.math.abs(totalY) > 72.dp.toPx()) {
                                        // A deliberate diagonal flick reveals the contextual action surface.
                                        showMediaMenu = true
                                        viewerChromeVisible = true
                                    }
                                }
                            },
                        contentAlignment = Alignment.Center
                    ) {
                        if (item.video) {
                            GalleryVideoPlayer(
                                item.uri,
                                controlsVisible = viewerChromeVisible,
                                onTap = { viewerChromeVisible = !viewerChromeVisible }
                            )
                        } else {
                            AnimatedContent(
                                targetState = item.uri,
                                transitionSpec = {
                                    (fadeIn(tween(190)) + scaleIn(initialScale = 0.985f, animationSpec = tween(220))) togetherWith
                                        (fadeOut(tween(130)) + scaleOut(targetScale = 1.015f, animationSpec = tween(130)))
                                },
                                label = "galleryViewerMediaTransition"
                            ) { mediaUri ->
                                val displayedItem = visible.firstOrNull { it.uri == mediaUri } ?: item
                                AsyncImage(
                                    model = displayedItem.uri,
                                    contentDescription = displayedItem.name,
                                    contentScale = ContentScale.Fit,
                                    modifier = Modifier
                                        .fillMaxSize()
                                        .graphicsLayer {
                                            val liftScale = if (gestureDragging) 0.94f else 1f
                                            scaleX = animatedImageScale * liftScale
                                            scaleY = animatedImageScale * liftScale
                                            rotationZ = if (gestureDragging && size.width > 0f) ((gestureDragPosition.x - size.width / 2f) / size.width * 12f).coerceIn(-6f, 6f) else 0f
                                            shadowElevation = if (gestureDragging) 28f else 0f
                                            val maxPanX = (size.width * (animatedImageScale - 1f) / 2f).coerceAtLeast(0f)
                                            val maxPanY = (size.height * (animatedImageScale - 1f) / 2f).coerceAtLeast(0f)
                                            val liftX = if (gestureDragging) (gestureDragPosition.x - size.width / 2f) * 0.12f else 0f
                                            val liftY = if (gestureDragging) (gestureDragPosition.y - size.height / 2f) * 0.12f else 0f
                                            translationX = imageOffsetX.coerceIn(-maxPanX, maxPanX) + liftX
                                            translationY = imageOffsetY.coerceIn(-maxPanY, maxPanY) + liftY
                                        }
                                        .transformable(imageTransformState)
                                        .pointerInput(mediaUri) {
                                            detectDragGesturesAfterLongPress(
                                                onDragStart = { gestureDragging = true; gestureDragPosition = it; activeGestureDropTarget = null },
                                                onDrag = { change, _ ->
                                                    gestureDragPosition = change.position
                                                    activeGestureDropTarget = galleryGestureDropTarget(change.position.x, change.position.y, size.width.toFloat(), size.height.toFloat())
                                                    change.consume()
                                                },
                                                onDragEnd = {
                                                    when (activeGestureDropTarget ?: galleryGestureDropTarget(gestureDragPosition.x, gestureDragPosition.y, size.width.toFloat(), size.height.toFloat())) {
                                                        GalleryGestureDropTarget.GROUP -> { selectedUris = setOf(item.uri.toString()); showCollectionDialog = true }
                                                        GalleryGestureDropTarget.FAVORITES -> toggleFavorite(item.uri)
                                                        GalleryGestureDropTarget.ALBUMS -> { selectedUris = setOf(item.uri.toString()); showCollectionDialog = true }
                                                        GalleryGestureDropTarget.VAULT -> showVaultDropConfirmation = true
                                                        GalleryGestureDropTarget.PEOPLE -> showPeopleDropDialog = true
                                                        null -> Unit
                                                    }
                                                    gestureDragging = false
                                                    activeGestureDropTarget = null
                                                },
                                                onDragCancel = { gestureDragging = false; activeGestureDropTarget = null }
                                            )
                                        }
                                        .pointerInput(mediaUri) {
                                            detectTapGestures(
                                                onTap = { viewerChromeVisible = !viewerChromeVisible },
                                                onDoubleTap = {
                                                if (imageScale > 1.01f) {
                                                    imageScale = 1f
                                                    imageOffsetX = 0f
                                                    imageOffsetY = 0f
                                                } else {
                                                    imageScale = 2.5f
                                                }
                                            })
                                        }
                                )
                            }
                        }
                    }
                    if (gestureDragging) {
                        Row(
                            Modifier.align(Alignment.CenterHorizontally).fillMaxWidth()
                                .background(Color(0xE6101721), RoundedCornerShape(22.dp))
                                .border(1.dp, Color(0x668CCBFF), RoundedCornerShape(22.dp))
                                .padding(horizontal = 5.dp, vertical = 9.dp),
                            horizontalArrangement = Arrangement.SpaceEvenly,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            listOf("Group", "Favorite", "Album", "Vault", "Person").forEach { target ->
                                Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.weight(1f)) {
                                    Icon(when (target) {
                                        "Group" -> Icons.Rounded.Collections
                                        "Favorite" -> Icons.Rounded.Star
                                        "Album" -> Icons.Rounded.Folder
                                        "Vault" -> Icons.Rounded.Lock
                                        else -> Icons.Rounded.Person
                                    }, contentDescription = target, tint = Color(0xFFB9DDFB), modifier = Modifier.size(21.dp))
                                    Text(target, color = Color.White, fontSize = 9.sp)
                                    val highlighted = when (target) {
                                        "Group" -> activeGestureDropTarget == GalleryGestureDropTarget.GROUP
                                        "Favorite" -> activeGestureDropTarget == GalleryGestureDropTarget.FAVORITES
                                        "Album" -> activeGestureDropTarget == GalleryGestureDropTarget.ALBUMS
                                        "Vault" -> activeGestureDropTarget == GalleryGestureDropTarget.VAULT
                                        else -> activeGestureDropTarget == GalleryGestureDropTarget.PEOPLE
                                    }
                                    if (highlighted) Box(Modifier.padding(top = 3.dp).width(20.dp).height(2.dp).background(Color(0xFF8CCBFF), CircleShape))
                                }
                            }
                        }
                    }
                    AnimatedVisibility(
                        visible = viewerChromeVisible && visible.isNotEmpty() && viewerIndex >= 0,
                        enter = fadeIn(tween(180)) + slideInVertically { it / 4 },
                        exit = fadeOut(tween(130)) + slideOutVertically { it / 5 }
                    ) {
                        Column {
                        Row(
                            Modifier.fillMaxWidth().padding(top = 2.dp, bottom = 7.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            IconButton(
                                onClick = { if (viewerIndex > 0) { slideshowActive = false; selected = visible[viewerIndex - 1] } },
                                enabled = viewerIndex > 0
                            ) {
                                Icon(Icons.Rounded.ChevronLeft, "Previous media", tint = if (viewerIndex > 0) GallerySilver else GalleryMuted)
                            }
                            Text(
                                "${viewerIndex + 1} / ${visible.size}",
                                color = GallerySilver,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Medium
                            )
                            Spacer(Modifier.weight(1f))
                            Text(
                                if (item.video) "VIDEO" else "PHOTO",
                                color = GalleryMuted,
                                fontSize = 10.sp,
                                letterSpacing = 1.4.sp
                            )
                            IconButton(
                                onClick = { if (viewerIndex < visible.lastIndex) { slideshowActive = false; selected = visible[viewerIndex + 1] } },
                                enabled = viewerIndex < visible.lastIndex
                            ) {
                                Icon(Icons.Rounded.ChevronRight, "Next media", tint = if (viewerIndex < visible.lastIndex) GallerySilver else GalleryMuted)
                            }
                        }
                        LazyRow(
                            state = filmstripState,
                            modifier = Modifier.fillMaxWidth().height(62.dp),
                            horizontalArrangement = Arrangement.spacedBy(7.dp),
                            contentPadding = PaddingValues(horizontal = 3.dp)
                        ) {
                            items(visible.size, key = { index -> visible[index].uri.toString() }) { index ->
                                val thumbnail = visible[index]
                                val active = index == viewerIndex
                                val thumbnailScale by animateFloatAsState(
                                    targetValue = if (active) 1f else 0.92f,
                                    animationSpec = spring(dampingRatio = 0.72f, stiffness = 420f),
                                    label = "galleryFilmstripScale"
                                )
                                val thumbnailBorder by animateColorAsState(
                                    targetValue = if (active) Color(0xFF8CCBFF) else Color(0x33FFFFFF),
                                    animationSpec = tween(180),
                                    label = "galleryFilmstripBorder"
                                )
                                Box(
                                    Modifier
                                        .size(width = 58.dp, height = 58.dp)
                                        .graphicsLayer { scaleX = thumbnailScale; scaleY = thumbnailScale }
                                        .clip(RoundedCornerShape(9.dp))
                                        .background(Color(0xFF202630))
                                        .clickable {
                                            slideshowActive = false
                                            selected = thumbnail
                                        }
                                        .then(
                                            if (active) Modifier.border(2.dp, thumbnailBorder, RoundedCornerShape(9.dp))
                                            else Modifier.border(1.dp, thumbnailBorder, RoundedCornerShape(9.dp))
                                        )
                                ) {
                                    AsyncImage(
                                        model = thumbnail.uri,
                                        contentDescription = "Go to ${thumbnail.name}",
                                        contentScale = ContentScale.Crop,
                                        modifier = Modifier.fillMaxSize()
                                    )
                                    if (thumbnail.video) {
                                        Icon(
                                            Icons.Rounded.PlayArrow,
                                            contentDescription = "Video",
                                            tint = Color.White,
                                            modifier = Modifier.align(Alignment.BottomEnd).padding(2.dp).size(15.dp)
                                        )
                                    }
                                }
                            }
                        }
                        }
                    }
                }
            }
            if (showVaultDropConfirmation) {
                AlertDialog(
                    onDismissRequest = { showVaultDropConfirmation = false },
                    containerColor = Color(0xFF171D27),
                    title = { Text("Secure this memory?", color = GallerySilver) },
                    text = { Text("Luo Vault will open its secure import flow. The original gallery item is not deleted by this gesture.", color = GalleryMuted) },
                    confirmButton = { TextButton(onClick = { showVaultDropConfirmation = false; VaultIntents.openUris(context, listOf(item.uri)) }) { Text("Continue to Vault", color = Color(0xFF9BCBEE)) } },
                    dismissButton = { TextButton(onClick = { showVaultDropConfirmation = false }) { Text("Cancel") } }
                )
            }
            if (showPeopleDropDialog) {
                AlertDialog(
                    onDismissRequest = { showPeopleDropDialog = false },
                    containerColor = Color(0xFF171D27),
                    title = { Text("Tag a person", color = GallerySilver) },
                    text = {
                        Column {
                            Text("Enter a name or nickname. This manual tag stays on this device.", color = GalleryMuted, fontSize = 12.sp)
                            OutlinedTextField(value = peopleDropDraft, onValueChange = { peopleDropDraft = it.take(48) }, singleLine = true, placeholder = { Text("Person's name") })
                        }
                    },
                    confirmButton = {
                        TextButton(enabled = peopleDropDraft.isNotBlank(), onClick = {
                            saveGalleryGesturePersonTag(context, item.uri.toString(), peopleDropDraft)
                            peopleDropDraft = ""
                            showPeopleDropDialog = false
                            Toast.makeText(context, "Person tag saved on this device", Toast.LENGTH_SHORT).show()
                        }) { Text("Save tag", color = Color(0xFF9BCBEE)) }
                    },
                    dismissButton = { TextButton(onClick = { showPeopleDropDialog = false }) { Text("Cancel") } }
                )
            }
            if (showDetails) {
                androidx.compose.ui.window.Dialog(
                    onDismissRequest = { showDetails = false },
                    properties = androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth = false)
                ) {
                    Surface(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 18.dp).heightIn(max = 680.dp),
                        shape = RoundedCornerShape(26.dp),
                        color = Color(0xF51A202A),
                        border = BorderStroke(1.dp, Color(0x448CCBFF)),
                        shadowElevation = 24.dp
                    ) {
                        Column(Modifier.fillMaxWidth().padding(19.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Surface(
                                    shape = CircleShape,
                                    color = Color(0x223F8BC8),
                                    border = BorderStroke(1.dp, Color(0x448CCBFF)),
                                    modifier = Modifier.size(42.dp)
                                ) {
                                    Box(contentAlignment = Alignment.Center) {
                                        Icon(Icons.Rounded.Info, null, tint = Color(0xFF9BCBEE), modifier = Modifier.size(20.dp))
                                    }
                                }
                                Column(Modifier.weight(1f).padding(start = 12.dp)) {
                                    Text("Media details", color = GallerySilver, fontSize = 19.sp, fontWeight = FontWeight.Medium)
                                    Text(if (item.video) "VIDEO INFORMATION" else "PHOTO INFORMATION", color = Color(0xFF8CCBFF), fontSize = 9.sp, letterSpacing = 1.5.sp)
                                }
                                IconButton(onClick = { showDetails = false }) {
                                    Icon(Icons.Rounded.Close, "Close details", tint = GalleryMuted)
                                }
                            }
                            Spacer(Modifier.height(14.dp))
                            Surface(
                                color = Color(0x1FFFFFFF),
                                shape = RoundedCornerShape(15.dp),
                                border = BorderStroke(1.dp, Color(0x22FFFFFF)),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Column(Modifier.padding(12.dp)) {
                                    Text(item.name, color = GallerySilver, fontSize = 12.sp, fontWeight = FontWeight.Medium, maxLines = 2)
                                    Text(item.album, color = GalleryMuted, fontSize = 10.sp, modifier = Modifier.padding(top = 4.dp))
                                }
                            }
                            Spacer(Modifier.height(13.dp))
                            val details = mediaDetails
                            Column(
                                Modifier.fillMaxWidth().weight(1f, fill = false).verticalScroll(rememberScrollState()),
                                verticalArrangement = Arrangement.spacedBy(2.dp)
                            ) {
                                if (details == null) {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        CircularProgressIndicator(color = Color(0xFF8CCBFF), modifier = Modifier.size(17.dp), strokeWidth = 2.dp)
                                        Text("Reading embedded metadata…", color = GalleryMuted, fontSize = 12.sp, modifier = Modifier.padding(start = 10.dp))
                                    }
                                } else {
                                    Row(horizontalArrangement = Arrangement.spacedBy(9.dp)) {
                                        Surface(Modifier.weight(1f), color = Color(0x1E8CCBFF), shape = RoundedCornerShape(12.dp)) {
                                            Column(Modifier.padding(10.dp)) {
                                                Text("RESOLUTION", color = GalleryMuted, fontSize = 8.sp, letterSpacing = 1.sp)
                                                Text(if (details.width > 0 && details.height > 0) "${details.width} × ${details.height}" else "Unavailable", color = GallerySilver, fontSize = 12.sp)
                                            }
                                        }
                                        Surface(Modifier.weight(1f), color = Color(0x1E8CCBFF), shape = RoundedCornerShape(12.dp)) {
                                            Column(Modifier.padding(10.dp)) {
                                                Text("FILE SIZE", color = GalleryMuted, fontSize = 8.sp, letterSpacing = 1.sp)
                                                Text(details.sizeBytes?.let(::galleryFileSize) ?: "Unavailable", color = GallerySilver, fontSize = 12.sp)
                                            }
                                        }
                                    }
                                    Spacer(Modifier.height(12.dp))
                                    GalleryDetailRow("ORIGIN", details.origin.label)
                                    GalleryDetailRow("CONFIDENCE", details.origin.confidence)
                                    Text(details.origin.explanation, color = GalleryMuted, fontSize = 11.sp, lineHeight = 16.sp, modifier = Modifier.padding(bottom = 11.dp))
                                    GalleryDetailRow("TYPE", details.mimeType ?: "Unknown")
                                    GalleryDetailRow("DATE CAPTURED", details.capturedAt ?: "Not recorded")
                                    GalleryDetailRow("SAVED IN", details.relativePath ?: item.album)
                                    GalleryDetailRow("SAVED BY APP", details.origin.savingApp ?: details.ownerPackage?.let { GalleryOriginAnalyzer.appDisplayName(it) ?: it } ?: "Not recorded")
                                    GalleryDetailRow("SOCIAL PLATFORM", details.origin.socialPlatformHint ?: "No platform marker found")
                                    GalleryDetailRow("CAMERA APP", details.origin.cameraAppHint ?: "Not recorded")
                                    GalleryDetailRow("AI GENERATION SIGNAL", details.origin.aiGenerationHint ?: "No AI metadata marker found · not proof either way")
                                    GalleryDetailRow("CONTENT CREDENTIALS", details.origin.contentCredentialsHint ?: "No C2PA / Content Credentials marker found")
                                    if (!details.cameraModel.isNullOrBlank()) GalleryDetailRow("CAMERA DEVICE", details.cameraModel)
                                    if (!details.exifSoftware.isNullOrBlank()) GalleryDetailRow("CREATOR SOFTWARE", details.exifSoftware)
                                    if (!details.exifDescription.isNullOrBlank()) GalleryDetailRow("DESCRIPTION", details.exifDescription)
                                    details.origin.evidence.forEach { evidence ->
                                        Text("• $evidence", color = GalleryMuted, fontSize = 10.sp, modifier = Modifier.padding(top = 5.dp))
                                    }
                                }
                            }
                            Spacer(Modifier.height(12.dp))
                            LuoGlassPressable(
                                onClick = { showDetails = false },
                                modifier = Modifier.fillMaxWidth().height(44.dp),
                                shape = RoundedCornerShape(14.dp)
                            ) {
                                Box(
                                    Modifier.fillMaxSize().background(Color(0xFF20384E), RoundedCornerShape(14.dp)),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Text("Done", color = Color(0xFFDCEEFF), fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                                }
                            }
                        }
                    }
                }
            }
        }
        if (bulkDeleteConfirmation) {
        AlertDialog(
            onDismissRequest = { bulkDeleteConfirmation = false },
            containerColor = Color(0xFF1A1F27),
            title = {
                Text(
                    when {
                        filter == "TRASH" -> "Delete permanently?"
                        Build.VERSION.SDK_INT >= Build.VERSION_CODES.R -> "Move to Recently Deleted?"
                        else -> "Delete selected media?"
                    },
                    color = GallerySilver
                )
            },
            text = {
                Text(
                    if (filter == "TRASH") "This permanently deletes ${selectedUris.size} items from your device. Android will ask you to confirm. This cannot be undone."
                    else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) "You are about to move ${selectedUris.size} items to Recently Deleted. You can restore them before Android permanently removes them."
                    else "Android will ask you to confirm deletion of ${selectedUris.size} items. This cannot be undone from Luo Gallery.",
                    color = GalleryMuted
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    bulkDeleteConfirmation = false
                    val chosen = entries.filter { it.uri.toString() in selectedUris }
                    if (chosen.isEmpty()) return@TextButton
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && chosen.all { it.uri.authority == "media" } && filter != "TRASH") {
                        requestTrash(chosen, restore = false)
                    } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && chosen.all { it.uri.authority == "media" }) {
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
                }) { Text(if (filter == "TRASH") "Delete permanently" else "Continue", color = Color(0xFFFFB4AB)) }
            },
            dismissButton = {
                TextButton(onClick = { bulkDeleteConfirmation = false }) { Text("Cancel", color = GalleryMuted) }
            }
        )
    }

    if (showCollectionDialog) {
        AlertDialog(
            onDismissRequest = { showCollectionDialog = false },
            title = { Text("Create collection", color = GallerySilver) },
            text = {
                Column(Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState())) {
                    Text("Add ${selectedUris.size} selected items to a personal collection.", color = GalleryMuted, fontSize = 12.sp)
                    if (customAlbumNames.isNotEmpty()) {
                        Text("ADD TO AN EXISTING COLLECTION", color = GalleryMuted, fontSize = 10.sp, letterSpacing = 1.sp,
                            modifier = Modifier.padding(top = 6.dp, bottom = 2.dp))
                        customAlbumNames.sorted().forEach { collection ->
                            TextButton(onClick = { assignSelectedToCollection(collection) }, modifier = Modifier.fillMaxWidth()) {
                                Icon(Icons.Rounded.Collections, null, tint = GallerySilver)
                                Spacer(Modifier.width(8.dp))
                                Text(collection, color = GallerySilver, modifier = Modifier.weight(1f))
                                Text("Add", color = Color(0xFF8CCBFF), fontSize = 11.sp)
                            }
                        }
                    }
                    OutlinedTextField(
                        value = newCollectionName,
                        onValueChange = { newCollectionName = it.take(40) },
                        singleLine = true,
                        label = { Text("Collection name") },
                        placeholder = { Text("e.g. Family, Trips, Inspiration") }
                    )
                }
            },
            confirmButton = {
                TextButton(
                    enabled = newCollectionName.isNotBlank() && selectedUris.isNotEmpty(),
                    onClick = { assignSelectedToCollection(newCollectionName) }
                ) { Text("Create") }
            },
            dismissButton = {
                TextButton(onClick = { showCollectionDialog = false }) { Text("Cancel", color = GalleryMuted) }
            },
            containerColor = Color(0xFF171B22)
        )
    }
    if (manageCollectionName != null) {
        val currentName = manageCollectionName!!
        AlertDialog(
            onDismissRequest = { manageCollectionName = null },
            containerColor = Color(0xFF171B22),
            title = { Text("Manage collection", color = GallerySilver) },
            text = {
                Column {
                    Text("Rename this collection or remove it from Luo Gallery. Your original photos and videos will not be deleted.",
                        color = GalleryMuted, fontSize = 12.sp)
                    OutlinedTextField(
                        value = renamingCollectionName,
                        onValueChange = { renamingCollectionName = it.take(40) },
                        singleLine = true,
                        label = { Text("Collection name") },
                        modifier = Modifier.padding(top = 10.dp)
                    )
                }
            },
            confirmButton = {
                TextButton(
                    enabled = renamingCollectionName.isNotBlank() && renamingCollectionName.trim() != currentName,
                    onClick = {
                        val renamed = renamingCollectionName.trim()
                        val updatedNames = (customAlbumNames - currentName) + renamed
                        val updatedAssignments = customAlbumAssignments.mapValues { (_, names) ->
                            if (currentName in names) (names - currentName) + renamed else names
                        }
                        customAlbumNames = updatedNames
                        customAlbumAssignments = updatedAssignments
                        context.getSharedPreferences("luo_gallery", android.content.Context.MODE_PRIVATE)
                            .edit()
                            .putStringSet("custom_album_names", updatedNames)
                            .also { editor ->
                                updatedAssignments.forEach { (key, names) -> editor.putStringSet("custom_album_items_v2:$key", names) }
                            }
                            .apply()
                        if (selectedAlbum == currentName) selectedAlbum = renamed
                        manageCollectionName = null
                        Toast.makeText(context, "Collection renamed", Toast.LENGTH_SHORT).show()
                    }
                ) { Text("Rename") }
            },
            dismissButton = {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    TextButton(onClick = {
                        val remainingNames = customAlbumNames - currentName
                        val remainingAssignments = customAlbumAssignments.mapValues { (_, names) -> names - currentName }
                            .filterValues { it.isNotEmpty() }
                        val removedKeys = customAlbumAssignments.keys - remainingAssignments.keys
                        customAlbumNames = remainingNames
                        customAlbumAssignments = remainingAssignments
                        context.getSharedPreferences("luo_gallery", android.content.Context.MODE_PRIVATE)
                            .edit()
                            .putStringSet("custom_album_names", remainingNames)
                            .also { editor ->
                                remainingAssignments.forEach { (key, names) -> editor.putStringSet("custom_album_items_v2:$key", names) }
                                removedKeys.forEach { editor.remove("custom_album_items_v2:$it") }
                            }
                            .apply()
                        if (selectedAlbum == currentName) selectedAlbum = "ALL"
                        manageCollectionName = null
                        Toast.makeText(context, "Collection removed · original media kept", Toast.LENGTH_SHORT).show()
                    }) { Text("Delete collection", color = Color(0xFFFFA2A2)) }
                    TextButton(onClick = { manageCollectionName = null }) { Text("Close", color = GalleryMuted) }
                }
            }
        )
    }
    if (deleteConfirmation != null) {
            val itemToDelete = deleteConfirmation!!
            AlertDialog(
                onDismissRequest = { deleteConfirmation = null },
                containerColor = Color(0xFF1A1F27),
                title = { Text(if (itemToDelete.isTrashed) "Delete permanently?" else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) "Move to Recently Deleted?" else "Delete this media?", color = GallerySilver) },
                text = { Text(
                    if (itemToDelete.isTrashed) "This permanently removes the item from your device. This cannot be undone."
                    else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) "This moves the item to Recently Deleted, where it can be restored before Android removes it."
                    else "Android may ask you to confirm deletion. This removes the item from your media library.",
                    color = GalleryMuted
                ) },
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

@Composable
private fun GalleryVideoPlayer(
    uri: Uri,
    controlsVisible: Boolean,
    onTap: () -> Unit = {}
) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val exoPlayer = remember(uri) {
        ExoPlayer.Builder(context).build().apply {
            setMediaItem(MediaItem.fromUri(uri))
            prepare()
            playWhenReady = true
        }
    }
    var resumeAfterLifecycle by remember(uri) { mutableStateOf(false) }
    var playing by remember(uri) { mutableStateOf(true) }
    var seeking by remember(uri) { mutableStateOf(false) }
    var positionMs by remember(uri) { mutableLongStateOf(0L) }
    var durationMs by remember(uri) { mutableLongStateOf(0L) }
    LaunchedEffect(exoPlayer) {
        while (true) {
            playing = exoPlayer.isPlaying
            durationMs = exoPlayer.duration.takeIf { it > 0L } ?: 0L
            if (!seeking) positionMs = exoPlayer.currentPosition.coerceAtLeast(0L)
            delay(250)
        }
    }
    DisposableEffect(exoPlayer, lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_PAUSE -> {
                    resumeAfterLifecycle = exoPlayer.playWhenReady
                    exoPlayer.pause()
                }
                Lifecycle.Event.ON_RESUME -> {
                    if (resumeAfterLifecycle) {
                        exoPlayer.play()
                        resumeAfterLifecycle = false
                    }
                }
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            exoPlayer.release()
        }
    }
    Box(Modifier.fillMaxSize().background(Color(0xFF05070A))) {
        AndroidView(
            factory = { viewContext -> PlayerView(viewContext).apply { this.player = exoPlayer; useController = false; setShutterBackgroundColor(android.graphics.Color.TRANSPARENT) } },
            update = { it.player = exoPlayer; it.useController = false },
            modifier = Modifier.fillMaxSize().pointerInput(uri) {
                detectTapGestures(onTap = { onTap() })
            }
        )
        AnimatedVisibility(
            visible = controlsVisible,
            modifier = Modifier.align(Alignment.BottomCenter).fillMaxWidth(),
            enter = fadeIn(tween(170)) + slideInVertically { it / 3 },
            exit = fadeOut(tween(120)) + slideOutVertically { it / 4 },
            label = "galleryVideoControls"
        ) {
            Column(
                Modifier.fillMaxWidth()
                    .background(Brush.verticalGradient(listOf(Color.Transparent, Color(0xE8090B10), Color(0xF5090B10))))
                    .padding(horizontal = 17.dp, vertical = 12.dp)
            ) {
                Slider(
                    value = if (durationMs > 0L) (positionMs.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f) else 0f,
                    onValueChange = { fraction ->
                        if (durationMs > 0L) {
                            seeking = true
                            positionMs = (durationMs * fraction).toLong()
                        }
                    },
                    onValueChangeFinished = {
                        if (durationMs > 0L) exoPlayer.seekTo(positionMs)
                        seeking = false
                    },
                    enabled = durationMs > 0L,
                    colors = SliderDefaults.colors(
                        thumbColor = Color(0xFFB8DEFF),
                        activeTrackColor = Color(0xFF8CCBFF),
                        inactiveTrackColor = Color(0x55FFFFFF)
                    ),
                    modifier = Modifier.fillMaxWidth().height(22.dp)
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    LuoGlassIconButton(onClick = {
                        if (exoPlayer.isPlaying) exoPlayer.pause() else exoPlayer.play()
                        playing = exoPlayer.isPlaying
                    }) {
                        Icon(
                            if (playing) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                            if (playing) "Pause video" else "Play video",
                            tint = GallerySilver,
                            modifier = Modifier.size(19.dp)
                        )
                    }
                    Spacer(Modifier.width(10.dp))
                    Text(galleryDuration(positionMs), color = GallerySilver, fontSize = 10.sp, fontWeight = FontWeight.Medium)
                    Spacer(Modifier.weight(1f))
                    Text(galleryDuration(durationMs), color = GalleryMuted, fontSize = 10.sp)
                }
            }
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

    fun read(collection: Uri, video: Boolean, trashedOnly: Boolean = false) {
        val bucketColumn = if (video) MediaStore.Video.VideoColumns.BUCKET_DISPLAY_NAME
            else MediaStore.Images.ImageColumns.BUCKET_DISPLAY_NAME
        val projection = buildList {
            add(MediaStore.MediaColumns._ID)
            add(MediaStore.MediaColumns.DISPLAY_NAME)
            add(MediaStore.MediaColumns.DATE_ADDED)
            add(MediaStore.MediaColumns.DATE_MODIFIED)
            add(MediaStore.MediaColumns.SIZE)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                add(if (video) MediaStore.Video.VideoColumns.DATE_TAKEN else MediaStore.Images.ImageColumns.DATE_TAKEN)
            }
            add(bucketColumn)
            if (video) add(MediaStore.Video.VideoColumns.DURATION)
        }.toTypedArray()
        try {
            val cursor = if (trashedOnly && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                val queryArgs = android.os.Bundle().apply {
                    putInt(MediaStore.QUERY_ARG_MATCH_TRASHED, MediaStore.MATCH_ONLY)
                    putString(android.content.ContentResolver.QUERY_ARG_SQL_SORT_ORDER, MediaStore.MediaColumns.DATE_ADDED + " DESC")
                }
                resolver.query(collection, projection, queryArgs, null)
            } else {
                resolver.query(collection, projection, null, null, MediaStore.MediaColumns.DATE_ADDED + " DESC")
            }
            cursor?.use { cursor ->
            val idColumn = cursor.getColumnIndex(MediaStore.MediaColumns._ID)
            val nameColumn = cursor.getColumnIndex(MediaStore.MediaColumns.DISPLAY_NAME)
            val dateAddedColumn = cursor.getColumnIndex(MediaStore.MediaColumns.DATE_ADDED)
            val dateModifiedColumn = cursor.getColumnIndex(MediaStore.MediaColumns.DATE_MODIFIED)
            val sizeColumn = cursor.getColumnIndex(MediaStore.MediaColumns.SIZE)
            val dateTakenColumn = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) cursor.getColumnIndex(if (video) MediaStore.Video.VideoColumns.DATE_TAKEN else MediaStore.Images.ImageColumns.DATE_TAKEN) else -1
            val albumColumn = cursor.getColumnIndex(bucketColumn)
            val durationColumn = if (video) cursor.getColumnIndex(MediaStore.Video.VideoColumns.DURATION) else -1
            while (cursor.moveToNext()) {
                if (idColumn < 0) continue
                val id = cursor.getLong(idColumn)
                val name = if (nameColumn >= 0) cursor.getString(nameColumn) ?: "Media" else "Media"
                val added = if (dateAddedColumn >= 0) cursor.getLong(dateAddedColumn) else 0L
                val modified = if (dateModifiedColumn >= 0) cursor.getLong(dateModifiedColumn) else 0L
                val takenMillis = if (dateTakenColumn >= 0 && !cursor.isNull(dateTakenColumn)) cursor.getLong(dateTakenColumn) else null
                val mediaDate = galleryPreferredTimestampSeconds(takenMillis, added, modified)
                val album = if (albumColumn >= 0) cursor.getString(albumColumn) ?: "Other" else "Other"
                val duration = if (video && durationColumn >= 0) cursor.getLong(durationColumn) else 0L
                val sizeBytes = if (sizeColumn >= 0 && !cursor.isNull(sizeColumn)) cursor.getLong(sizeColumn).coerceAtLeast(0L) else 0L
                result.add(
                    GalleryEntry(
                        android.content.ContentUris.withAppendedId(collection, id),
                        name,
                        video,
                        mediaDate,
                        album,
                        duration,
                        sizeBytes = sizeBytes,
                        isTrashed = trashedOnly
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
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
        read(imageCollection, false, trashedOnly = true)
        read(videoCollection, true, trashedOnly = true)
    }
    if (successfulQueries == 0) lastQueryFailure?.let { throw it }
    return result.distinctBy { it.uri }.sortedByDescending { it.date }
}

private data class GalleryMediaDetails(
    val mimeType: String?,
    val sizeBytes: Long?,
    val width: Int,
    val height: Int,
    val capturedAt: String?,
    val cameraModel: String?,
    val relativePath: String?,
    val ownerPackage: String?,
    val exifSoftware: String?,
    val exifDescription: String?,
    val origin: GalleryOriginResult
)

@Composable
private fun GalleryDetailRow(label: String, value: String) {
    Column(Modifier.fillMaxWidth().padding(bottom = 9.dp)) {
        Text(label, color = GalleryMuted, fontSize = 9.sp, letterSpacing = 1.1.sp)
        Text(value, color = GallerySilver, fontSize = 12.sp)
    }
}

private fun galleryEntryFromUri(resolver: android.content.ContentResolver, uri: Uri): GalleryEntry {
    val mime = runCatching { resolver.getType(uri) }.getOrNull()
    val video = mime?.startsWith("video/") == true
    var name = uri.lastPathSegment?.substringAfterLast('/') ?: "Shared media"
    var date = System.currentTimeMillis() / 1000L
    var album = "Shared"
    var duration = 0L
    var sizeBytes = 0L
    runCatching {
        val bucketColumn = if (video) MediaStore.Video.VideoColumns.BUCKET_DISPLAY_NAME else MediaStore.Images.ImageColumns.BUCKET_DISPLAY_NAME
        val projection = buildList {
            add(MediaStore.MediaColumns.DISPLAY_NAME)
            add(MediaStore.MediaColumns.DATE_ADDED)
            add(MediaStore.MediaColumns.SIZE)
            add(bucketColumn)
            if (video) add(MediaStore.Video.VideoColumns.DURATION)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) add(if (video) MediaStore.Video.VideoColumns.DATE_TAKEN else MediaStore.Images.ImageColumns.DATE_TAKEN)
        }.toTypedArray()
        resolver.query(uri, projection, null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) {
                cursor.getColumnIndex(MediaStore.MediaColumns.DISPLAY_NAME).takeIf { it >= 0 }?.let { name = cursor.getString(it) ?: name }
                val added = cursor.getColumnIndex(MediaStore.MediaColumns.DATE_ADDED).takeIf { it >= 0 }?.let { cursor.getLong(it) } ?: date
                val taken = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) cursor.getColumnIndex(if (video) MediaStore.Video.VideoColumns.DATE_TAKEN else MediaStore.Images.ImageColumns.DATE_TAKEN).takeIf { it >= 0 && !cursor.isNull(it) }?.let { cursor.getLong(it) } else null
                date = galleryPreferredTimestampSeconds(taken, added, added)
                cursor.getColumnIndex(MediaStore.MediaColumns.SIZE).takeIf { it >= 0 && !cursor.isNull(it) }?.let { sizeBytes = cursor.getLong(it).coerceAtLeast(0L) }
                cursor.getColumnIndex(bucketColumn).takeIf { it >= 0 }?.let { album = cursor.getString(it) ?: album }
                if (video) cursor.getColumnIndex(MediaStore.Video.VideoColumns.DURATION).takeIf { it >= 0 }?.let { duration = cursor.getLong(it) }
            }
        }
    }
    return GalleryEntry(uri, name, video, date, album, duration, mime, sizeBytes)
}

private fun readGalleryMediaDetails(resolver: android.content.ContentResolver, item: GalleryEntry): GalleryMediaDetails {
    var mime = item.mimeType
    var size: Long? = null
    var width = 0
    var height = 0
    var path: String? = null
    var owner: String? = null
    var software: String? = null
    var description: String? = null
    var extendedMetadata: String? = null
    var capturedAt: String? = null
    var cameraModel: String? = null
    runCatching {
        val columns = mutableListOf(
            MediaStore.MediaColumns.MIME_TYPE,
            MediaStore.MediaColumns.SIZE,
            MediaStore.MediaColumns.WIDTH,
            MediaStore.MediaColumns.HEIGHT
        )
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            columns += MediaStore.MediaColumns.RELATIVE_PATH
            columns += MediaStore.MediaColumns.OWNER_PACKAGE_NAME
            columns += if (item.video) MediaStore.Video.VideoColumns.DATE_TAKEN else MediaStore.Images.ImageColumns.DATE_TAKEN
        }
        resolver.query(item.uri, columns.toTypedArray(), null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) {
                fun string(column: String): String? = cursor.getColumnIndex(column).takeIf { it >= 0 }?.let { cursor.getString(it) }
                fun long(column: String): Long? = cursor.getColumnIndex(column).takeIf { it >= 0 && !cursor.isNull(it) }?.let { cursor.getLong(it) }
                fun int(column: String): Int = cursor.getColumnIndex(column).takeIf { it >= 0 && !cursor.isNull(it) }?.let { cursor.getInt(it) } ?: 0
                mime = string(MediaStore.MediaColumns.MIME_TYPE) ?: mime
                size = long(MediaStore.MediaColumns.SIZE)
                width = int(MediaStore.MediaColumns.WIDTH)
                height = int(MediaStore.MediaColumns.HEIGHT)
                path = string(MediaStore.MediaColumns.RELATIVE_PATH)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    owner = string(MediaStore.MediaColumns.OWNER_PACKAGE_NAME)
                    val taken = long(if (item.video) MediaStore.Video.VideoColumns.DATE_TAKEN else MediaStore.Images.ImageColumns.DATE_TAKEN)
                    if (taken != null && taken > 0L) capturedAt = Instant.ofEpochMilli(taken).atZone(ZoneId.systemDefault()).format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm"))
                }
            }
        }
    }
    if (!item.video) {
        runCatching {
            resolver.openInputStream(item.uri)?.use { stream ->
                val exif = ExifInterface(stream)
                software = exif.getAttribute(ExifInterface.TAG_SOFTWARE)
                description = exif.getAttribute(ExifInterface.TAG_IMAGE_DESCRIPTION)
                val creatorFields = listOf(
                    exif.getAttribute(ExifInterface.TAG_ARTIST),
                    exif.getAttribute(ExifInterface.TAG_COPYRIGHT),
                    exif.getAttribute(ExifInterface.TAG_USER_COMMENT)
                ).filterNotNull().filter { it.isNotBlank() }
                if (creatorFields.isNotEmpty()) extendedMetadata = creatorFields.joinToString(" ")
                cameraModel = listOfNotNull(exif.getAttribute(ExifInterface.TAG_MAKE), exif.getAttribute(ExifInterface.TAG_MODEL)).joinToString(" ").takeIf { it.isNotBlank() }
                capturedAt = exif.getAttribute(ExifInterface.TAG_DATETIME_ORIGINAL) ?: capturedAt
            }
        }
        extendedMetadata = listOfNotNull(extendedMetadata, readGalleryMetadataPrefix(resolver, item.uri)).joinToString(" ").takeIf { it.isNotBlank() }
    } else {
        extendedMetadata = readGalleryVideoMetadata(resolver, item.uri)
    }
    val origin = GalleryOriginAnalyzer.analyze(
        GalleryOriginSignals(ownerPackage = owner, fileName = item.name, relativePath = path ?: item.album, mimeType = mime, exifSoftware = software, exifDescription = description, embeddedMetadataText = extendedMetadata)
    )
    return GalleryMediaDetails(mime, size, width, height, capturedAt, cameraModel, path, owner, software, description, origin)
}

/** Reads standard container metadata for video without exposing raw values in the UI. */
private fun readGalleryVideoMetadata(resolver: android.content.ContentResolver, uri: Uri): String? = runCatching {
    val retriever = android.media.MediaMetadataRetriever()
    try {
        resolver.openFileDescriptor(uri, "r")?.use { descriptor ->
            retriever.setDataSource(descriptor.fileDescriptor)
            listOf(
                android.media.MediaMetadataRetriever.METADATA_KEY_TITLE,
                android.media.MediaMetadataRetriever.METADATA_KEY_ARTIST,
                android.media.MediaMetadataRetriever.METADATA_KEY_ALBUM,
                android.media.MediaMetadataRetriever.METADATA_KEY_AUTHOR,
                android.media.MediaMetadataRetriever.METADATA_KEY_GENRE,
                android.media.MediaMetadataRetriever.METADATA_KEY_DATE,
                android.media.MediaMetadataRetriever.METADATA_KEY_WRITER,
                android.media.MediaMetadataRetriever.METADATA_KEY_COMPOSER,
                android.media.MediaMetadataRetriever.METADATA_KEY_COMPILATION
            ).mapNotNull { key -> retriever.extractMetadata(key)?.takeIf { it.isNotBlank() } }
                .joinToString(" ").takeIf { it.isNotBlank() }
        }
    } finally {
        retriever.release()
    }
}.getOrNull()

/** Reads only the leading metadata area; never loads an entire high-resolution image into memory. */
private fun readGalleryMetadataPrefix(
    resolver: android.content.ContentResolver,
    uri: Uri,
    maxBytes: Int = 2 * 1024 * 1024
): String? = runCatching {
    resolver.openInputStream(uri)?.use { input ->
        val output = java.io.ByteArrayOutputStream()
        val buffer = ByteArray(16 * 1024)
        var remaining = maxBytes
        while (remaining > 0) {
            val read = readStreamChunkSafely(input, buffer, minOf(buffer.size, remaining))
            if (read <= 0) break
            output.write(buffer, 0, read)
            remaining -= read
        }
        String(output.toByteArray(), Charsets.ISO_8859_1)
    }
}.getOrNull()

private fun galleryFileSize(bytes: Long): String = when {
    bytes < 1024L -> "$bytes B"
    bytes < 1024L * 1024L -> "%.1f KB".format(bytes / 1024.0)
    bytes < 1024L * 1024L * 1024L -> "%.1f MB".format(bytes / (1024.0 * 1024.0))
    else -> "%.2f GB".format(bytes / (1024.0 * 1024.0 * 1024.0))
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
