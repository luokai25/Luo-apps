package com.luo.apps

import android.Manifest
import android.content.ContentUris
import android.content.pm.PackageManager
import android.content.ComponentName
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.MediaStore
import android.provider.OpenableColumns
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import androidx.activity.compose.setContent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalLifecycleOwner
import java.util.concurrent.Executor
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

private val MusicBg get() = LuoPalette.background
private val MusicSilver get() = LuoPalette.text
private val MusicMuted get() = LuoPalette.muted
private data class MusicTrack(val uri: Uri, val title: String, val artist: String, val album: String, val durationMs: Long)

class MusicActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            MaterialTheme(colorScheme = darkColorScheme(background = MusicBg, surface = LuoPalette.surface, primary = MusicSilver)) {
                LuoMusicScreen(onClose = { finish() })
            }
        }
    }
}

@Composable
private fun LuoMusicScreen(onClose: () -> Unit) {
    val context = androidx.compose.ui.platform.LocalContext.current
    var tracks by remember { mutableStateOf<List<MusicTrack>>(emptyList()) }
    var currentTrack by remember { mutableStateOf<MusicTrack?>(null) }
    var swipedTrackKey by remember { mutableStateOf<String?>(null) }
    var player by remember { mutableStateOf<MediaController?>(null) }
    var playing by remember { mutableStateOf(false) }
    var prepared by remember { mutableStateOf(false) }
    var loading by remember { mutableStateOf(false) }
    var duration by remember { mutableIntStateOf(0) }
    var position by remember { mutableIntStateOf(0) }
    var search by remember { mutableStateOf("") }
    var favoritesOnly by remember { mutableStateOf(false) }
    val musicPrefs = remember { context.getSharedPreferences("luo_music", android.content.Context.MODE_PRIVATE) }
    var favoriteUris by remember {
        mutableStateOf(musicPrefs.getStringSet("favorite_uris", emptySet())?.toSet() ?: emptySet())
    }
    var error by remember { mutableStateOf<String?>(null) }
    var repeatMode by remember { mutableIntStateOf(musicPrefs.getInt("repeat_mode", if (musicPrefs.getBoolean("repeat_track", false)) 2 else 0).coerceIn(0, 2)) }
    var shuffleEnabled by remember { mutableStateOf(musicPrefs.getBoolean("shuffle_enabled", false)) }
    var queueUris by remember { mutableStateOf(loadMusicStringList(musicPrefs.getString("queue_uris", null))) }
    var queueCustomized by remember { mutableStateOf(musicPrefs.getBoolean("queue_customized", false)) }
    var playlists by remember { mutableStateOf(loadMusicPlaylists(musicPrefs.getString("playlists_json", null))) }
    var activePlaylist by remember { mutableStateOf<String?>(null) }
    var showCreatePlaylist by remember { mutableStateOf(false) }
    var showQueueDialog by remember { mutableStateOf(false) }
    var showSleepTimerDialog by remember { mutableStateOf(false) }
    var sleepTimerLabel by remember { mutableStateOf<String?>(null) }
    var showPlaylistManager by remember { mutableStateOf(false) }
    var showRenamePlaylist by remember { mutableStateOf(false) }
    var showDeletePlaylist by remember { mutableStateOf(false) }
    var renamePlaylistSource by remember { mutableStateOf<String?>(null) }
    var renamePlaylistText by remember { mutableStateOf("") }
    var playlistToDelete by remember { mutableStateOf<String?>(null) }
    var pendingPlaylistTrack by remember { mutableStateOf<MusicTrack?>(null) }
    var playlistSeedTrack by remember { mutableStateOf<MusicTrack?>(null) }
    var newPlaylistName by remember { mutableStateOf("") }
    var playlistNameError by remember { mutableStateOf<String?>(null) }
    var savedTrackUri by remember { mutableStateOf(musicPrefs.getString("last_track_uri", null)) }
    var savedPositionMs by remember { mutableIntStateOf(musicPrefs.getInt("last_position_ms", 0).coerceAtLeast(0)) }
    var lastPersistedPositionMs by remember { mutableIntStateOf(savedPositionMs) }
    var permissionGranted by remember { mutableStateOf(hasAudioPermission(context)) }
    var refreshTick by remember { mutableIntStateOf(0) }
    val latestTracks by rememberUpdatedState(tracks)
    val latestRepeatMode by rememberUpdatedState(repeatMode)
    val latestQueueUris by rememberUpdatedState(queueUris)
    val latestQueueCustomized by rememberUpdatedState(queueCustomized)
    val latestActivePlaylist by rememberUpdatedState(activePlaylist)
    val latestPlaylists by rememberUpdatedState(playlists)
    val latestFavoritesOnly by rememberUpdatedState(favoritesOnly)
    val latestFavoriteUris by rememberUpdatedState(favoriteUris)

    fun persistPlaybackPosition(positionMs: Int) {
        val safePosition = positionMs.coerceAtLeast(0)
        savedPositionMs = safePosition
        lastPersistedPositionMs = safePosition
        musicPrefs.edit().putInt("last_position_ms", safePosition).apply()
    }

    DisposableEffect(context) {
        var disposed = false
        val token = SessionToken(context, ComponentName(context, LuoMusicService::class.java))
        val controllerFuture = MediaController.Builder(context, token).buildAsync()
        controllerFuture.addListener({
            if (!disposed) player = runCatching { controllerFuture.get() }.getOrNull()
        }, Executor { command -> command.run() })
        onDispose {
            disposed = true
            MediaController.releaseFuture(controllerFuture)
            player = null
        }
    }

    DisposableEffect(player) {
        val controller = player
        if (controller == null) {
            onDispose { }
        } else {
            val listener = object : Player.Listener {
                override fun onPlaybackStateChanged(playbackState: Int) {
                    prepared = playbackState == Player.STATE_READY
                    loading = playbackState == Player.STATE_BUFFERING
                    duration = controller.duration.coerceAtLeast(0L).coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
                    if (playbackState == Player.STATE_ENDED) {
                        playing = false
                        position = duration
                        persistPlaybackPosition(0)
                    }
                }
                override fun onIsPlayingChanged(isPlaying: Boolean) { playing = isPlaying; musicPrefs.edit().putBoolean("widget_is_playing", isPlaying).apply(); LuoMusicWidgetProvider.refresh(context) }
                override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
                    val uri = mediaItem?.mediaId
                    val track = latestTracks.firstOrNull { it.uri.toString() == uri }
                        ?: tracks.firstOrNull { it.uri.toString() == uri }
                    if (track != null) {
                        currentTrack = track
                        savedTrackUri = track.uri.toString()
                        musicPrefs.edit().putString("last_track_uri", savedTrackUri).putString("last_track_title", track.title).putString("last_track_artist", track.artist).apply()
                        LuoMusicWidgetProvider.refresh(context)
                        duration = controller.duration.coerceAtLeast(0L).coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
                        position = controller.currentPosition.coerceAtLeast(0L).coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
                    }
                }
                override fun onPlayerError(errorValue: androidx.media3.common.PlaybackException) {
                    error = errorValue.localizedMessage ?: "This audio file could not be played."
                    playing = false
                    prepared = false
                    loading = false
                }
            }
            controller.addListener(listener)
            prepared = controller.playbackState == Player.STATE_READY
            playing = controller.isPlaying
            duration = controller.duration.coerceAtLeast(0L).coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
            onDispose { controller.removeListener(listener) }
        }
    }

    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                permissionGranted = hasAudioPermission(context)
                refreshTick++
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        permissionGranted = hasAudioPermission(context)
    }

    fun toggleFavorite(track: MusicTrack) {
        val key = track.uri.toString()
        val updated = if (key in favoriteUris) favoriteUris - key else favoriteUris + key
        favoriteUris = updated
        musicPrefs.edit().putStringSet("favorite_uris", updated.toMutableSet()).apply()
    }

    fun playTrack(track: MusicTrack, resumeAtMs: Int = 0, preferredQueueUris: List<String>? = null) {
        val controller = player
        if (controller == null) {
            error = "Music player is still starting. Please try again."
            return
        }
        runCatching {
            currentTrack = track
            savedTrackUri = track.uri.toString()
            savedPositionMs = resumeAtMs.coerceAtLeast(0)
            lastPersistedPositionMs = savedPositionMs
            musicPrefs.edit().putString("last_track_uri", savedTrackUri).putString("last_track_title", track.title).putString("last_track_artist", track.artist).putInt("last_position_ms", savedPositionMs).apply()
            LuoMusicWidgetProvider.refresh(context)
            playing = false
            prepared = false
            loading = true
            position = savedPositionMs
            duration = 0
            error = null
            val available = latestTracks.associateBy { it.uri.toString() }.toMutableMap()
            available[track.uri.toString()] = track
            val scopedUris = preferredQueueUris ?: when {
                latestQueueCustomized -> latestQueueUris
                latestActivePlaylist != null -> latestPlaylists[latestActivePlaylist].orEmpty()
                latestFavoritesOnly -> latestTracks.filter { it.uri.toString() in latestFavoriteUris }.map { it.uri.toString() }
                else -> latestTracks.map { it.uri.toString() }
            }
            val queue = scopedUris.distinct().mapNotNull { available[it] }.toMutableList()
            if (queue.none { it.uri == track.uri }) queue.add(0, track)
            val selectedIndex = queue.indexOfFirst { it.uri == track.uri }.coerceAtLeast(0)
            val mediaItems = queue.map { item ->
                MediaItem.Builder()
                    .setMediaId(item.uri.toString())
                    .setUri(item.uri)
                    .setMediaMetadata(MediaMetadata.Builder().setTitle(item.title).setArtist(item.artist).setAlbumTitle(item.album).build())
                    .build()
            }
            controller.repeatMode = when (latestRepeatMode) {
                1 -> Player.REPEAT_MODE_ALL
                2 -> Player.REPEAT_MODE_ONE
                else -> Player.REPEAT_MODE_OFF
            }
            // Queue order is authoritative; shuffle is applied to the queue itself.
            controller.shuffleModeEnabled = false
            controller.setMediaItems(mediaItems, selectedIndex, resumeAtMs.coerceAtLeast(0).toLong())
            controller.prepare()
            controller.play()
        }.onFailure {
            error = it.localizedMessage ?: "Unable to open this track."
            playing = false
            prepared = false
            loading = false
        }
    }

    fun syncPlaybackQueue(requestedUris: List<String>) {
        val controller = player ?: return
        val wasPlaying = controller.isPlaying
        val currentUri = controller.currentMediaItem?.mediaId ?: currentTrack?.uri?.toString()
        val available = latestTracks.associateBy { it.uri.toString() }.toMutableMap()
        currentTrack?.let { available[it.uri.toString()] = it }
        val orderedUris = normalizeMusicQueue(requestedUris, available.keys, currentUri)
        val queue = orderedUris.mapNotNull { available[it] }
        if (queue.isEmpty()) return
        val selectedIndex = musicQueueSelectedIndex(orderedUris, currentUri)
        val mediaItems = queue.map { item ->
            MediaItem.Builder().setMediaId(item.uri.toString()).setUri(item.uri)
                .setMediaMetadata(MediaMetadata.Builder().setTitle(item.title).setArtist(item.artist).setAlbumTitle(item.album).build()).build()
        }
        val resumePosition = controller.currentPosition.coerceAtLeast(0L)
        runCatching {
            controller.shuffleModeEnabled = false
            controller.setMediaItems(mediaItems, selectedIndex, resumePosition)
            controller.prepare()
            if (wasPlaying) controller.play() else controller.pause()
        }.onFailure { error = it.localizedMessage ?: "Unable to update the playback queue." }
    }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            val persistentAccess = runCatching {
                context.contentResolver.takePersistableUriPermission(uri, android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION)
                context.contentResolver.persistedUriPermissions.any { it.uri == uri && it.isReadPermission }
            }.getOrDefault(false)
            val name = runCatching {
                context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
                    if (cursor.moveToFirst()) cursor.getString(0) else null
                }
            }.getOrNull() ?: uri.lastPathSegment?.substringAfterLast('/') ?: "Imported audio"
            val imported = MusicTrack(uri, name.substringBeforeLast('.', name), "Imported track", "Device files", 0L)
            if (persistentAccess) {
                val savedImports = musicPrefs.getStringSet("imported_track_uris", emptySet())?.toMutableSet() ?: mutableSetOf()
                savedImports += uri.toString()
                musicPrefs.edit().putStringSet("imported_track_uris", savedImports).apply()
            }
            if (tracks.none { it.uri == uri }) tracks = listOf(imported) + tracks
            playTrack(imported)
            if (!persistentAccess) {
                error = "This provider did not grant lasting access. The track can play now, but may need to be imported again after leaving the app."
            }
        }
    }


    LaunchedEffect(permissionGranted, refreshTick) {
        loading = true
        val loadedTracks = withContext(Dispatchers.IO) {
            val deviceTracks = if (permissionGranted) loadAudioTracks(context.contentResolver) else emptyList()
            val importedTracks = loadImportedTracks(context)
            (deviceTracks + importedTracks).distinctBy { it.uri.toString() }
        }
        tracks = loadedTracks
        val sessionUri = player?.currentMediaItem?.mediaId
        val restoreUri = sessionUri ?: savedTrackUri
        if (restoreUri != null) {
            loadedTracks.firstOrNull { it.uri.toString() == restoreUri }?.let { restoredTrack ->
                currentTrack = restoredTrack
                duration = (player?.duration?.takeIf { it > 0L } ?: restoredTrack.durationMs)
                    .coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
                position = (player?.currentPosition?.takeIf { it > 0L } ?: savedPositionMs.toLong())
                    .coerceIn(0L, duration.toLong()).toInt()
                savedTrackUri = restoredTrack.uri.toString()
            }
        }
        loading = false
    }

    LaunchedEffect(player, tracks) {
        val activeUri = player?.currentMediaItem?.mediaId ?: return@LaunchedEffect
        val restoredTrack = tracks.firstOrNull { it.uri.toString() == activeUri } ?: return@LaunchedEffect
        currentTrack = restoredTrack
        savedTrackUri = activeUri
        duration = player?.duration?.coerceAtLeast(0L)?.coerceAtMost(Int.MAX_VALUE.toLong())?.toInt()
            ?: restoredTrack.durationMs.coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
        position = player?.currentPosition?.coerceAtLeast(0L)?.coerceAtMost(Int.MAX_VALUE.toLong())?.toInt() ?: 0
        musicPrefs.edit().putString("last_track_uri", activeUri).apply()
    }

    LaunchedEffect(playing, prepared) {
        while (playing && prepared) {
            player?.let { active ->
                position = active.currentPosition.coerceAtLeast(0L).coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
                savedPositionMs = position.coerceAtLeast(0)
                if (kotlin.math.abs(savedPositionMs - lastPersistedPositionMs) >= 2000) {
                    musicPrefs.edit().putInt("last_position_ms", savedPositionMs).apply()
                    lastPersistedPositionMs = savedPositionMs
                }
            }
            delay(500)
        }
    }

    val playlistUris = activePlaylist?.let { playlists[it] }
    val visibleTracks = tracks.filter { track ->
        (!favoritesOnly || track.uri.toString() in favoriteUris) &&
            (playlistUris == null || track.uri.toString() in playlistUris) &&
            (search.isBlank() || track.title.contains(search, true) || track.artist.contains(search, true) || track.album.contains(search, true))
    }
    val scopedQueueUris = when {
        queueCustomized -> queueUris
        activePlaylist != null -> playlists[activePlaylist].orEmpty()
        favoritesOnly -> tracks.filter { it.uri.toString() in favoriteUris }.map { it.uri.toString() }
        else -> tracks.map { it.uri.toString() }
    }
    val queueTracks = scopedQueueUris.distinct().mapNotNull { uri -> tracks.firstOrNull { it.uri.toString() == uri } }
    val queueIndex = queueTracks.indexOfFirst { it.uri == currentTrack?.uri }

    LuoGlassBackdrop {
        Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().imePadding().padding(horizontal = 20.dp)) {
            Row(Modifier.fillMaxWidth().padding(top = 12.dp, bottom = 22.dp), verticalAlignment = Alignment.CenterVertically) {
                MusicIcon(Icons.Rounded.ArrowBack, "Back", onClose)
                Column(Modifier.weight(1f).padding(start = 14.dp)) {
                    Text("LUO MUSIC", color = MusicSilver, fontSize = 13.sp, fontWeight = FontWeight.Bold, letterSpacing = 2.5.sp)
                    Text("Your personal music library", color = MusicMuted, fontSize = 11.sp)
                }
                MusicIcon(Icons.Rounded.Add, "Import audio") { picker.launch(arrayOf("audio/*")) }
            }
            Text("YOUR SOUNDSPACE", color = MusicMuted, fontSize = 10.sp, letterSpacing = 2.5.sp)
            Text("Listen beyond.", color = MusicSilver, fontSize = 29.sp, fontWeight = FontWeight.Light, modifier = Modifier.padding(top = 5.dp))
            OutlinedTextField(
                value = search, onValueChange = { search = it },
                modifier = Modifier.fillMaxWidth().padding(top = 16.dp, bottom = 10.dp),
                singleLine = true,
                placeholder = { Text("Search your music", color = MusicMuted) },
                leadingIcon = { Icon(Icons.Rounded.Search, null, tint = MusicMuted) },
                colors = OutlinedTextFieldDefaults.colors(focusedTextColor = MusicSilver, unfocusedTextColor = MusicSilver,
                    focusedBorderColor = LuoThemeColor(Color(0x66FFFFFF)), unfocusedBorderColor = LuoThemeColor(Color(0x35FFFFFF)), cursorColor = MusicSilver)
            )

            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(bottom = 8.dp), horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                FilterChip(selected = !favoritesOnly && activePlaylist == null, onClick = { favoritesOnly = false; activePlaylist = null }, label = { Text("ALL") })
                FilterChip(selected = favoritesOnly, onClick = { favoritesOnly = true; activePlaylist = null }, label = { Text("FAVOURITES") })
                playlists.keys.forEach { name ->
                    FilterChip(selected = activePlaylist == name, onClick = { activePlaylist = if (activePlaylist == name) null else name; favoritesOnly = false }, label = { Text(name, maxLines = 1) })
                }
                AssistChip(onClick = { newPlaylistName = ""; playlistSeedTrack = null; showCreatePlaylist = true }, label = { Text("+ Playlist") })
                if (playlists.isNotEmpty()) AssistChip(onClick = { showPlaylistManager = true }, label = { Text("Manage") })
            }

            when {
                !permissionGranted -> {
                    Column(Modifier.weight(1f).fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                        Icon(Icons.Rounded.LibraryMusic, null, tint = MusicMuted, modifier = Modifier.size(54.dp))
                        Text("Your music, all in one place", color = MusicSilver, fontSize = 17.sp, modifier = Modifier.padding(top = 14.dp))
                        Text("Grant audio access to build your local library.", color = MusicMuted, fontSize = 12.sp, textAlign = TextAlign.Center, modifier = Modifier.padding(top = 7.dp))
                        Button(onClick = { permission.launch(audioPermissionName()) }, modifier = Modifier.padding(top = 18.dp)) { Text("Grant audio access") }
                        TextButton(onClick = { picker.launch(arrayOf("audio/*")) }) { Text("Choose a single audio file", color = MusicMuted) }
                    }
                }
                loading -> Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) { CircularProgressIndicator(color = MusicSilver) }
                visibleTracks.isEmpty() -> {
                    Column(Modifier.weight(1f).fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                        Icon(Icons.Rounded.MusicOff, null, tint = MusicMuted, modifier = Modifier.size(48.dp))
                        Text(
                            when {
                                favoritesOnly && favoriteUris.isEmpty() -> "No favourites yet"
                                favoritesOnly -> "No favourite tracks match"
                                tracks.isEmpty() -> "No music found on this device"
                                else -> "No matching tracks"
                            },
                            color = MusicSilver, fontSize = 16.sp, modifier = Modifier.padding(top = 12.dp)
                        )
                        Text(
                            when {
                                favoritesOnly && favoriteUris.isEmpty() -> "Star a track to build your favourites."
                                favoritesOnly -> "Try another search or browse your full library."
                                else -> "Import audio files to add them to your library."
                            },
                            color = MusicMuted, fontSize = 12.sp, textAlign = TextAlign.Center,
                            modifier = Modifier.padding(top = 6.dp)
                        )
                        if (favoritesOnly) {
                            TextButton(onClick = { favoritesOnly = false }) { Text("Browse all music", color = MusicSilver) }
                        } else {
                            TextButton(onClick = { picker.launch(arrayOf("audio/*")) }) { Text("Import music", color = MusicSilver) }
                        }
                    }
                }
                else -> {
                    Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text("ALL TRACKS", color = MusicMuted, fontSize = 10.sp, letterSpacing = 2.sp, modifier = Modifier.weight(1f))
                        Text("${visibleTracks.size} tracks", color = MusicMuted, fontSize = 10.sp)
                    }
                    LazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(bottom = 12.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                        items(visibleTracks, key = { it.uri.toString() }) { item ->
                            Row(
                                Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp))
                                    .background(if (currentTrack?.uri == item.uri) LuoThemeColor(Color(0x332F3A49)) else LuoThemeColor(Color(0x00171B22)))
                                    .luoMotionGestures(
                                        swipeDirections = setOf(LuoMotionSwipe.LEFT, LuoMotionSwipe.RIGHT),
                                        onSwipe = { direction ->
                                            swipedTrackKey = if (direction == LuoMotionSwipe.LEFT) item.uri.toString() else null
                                        },
                                        onLongPress = {
                                            if (!LuoShare.shareUris(context, listOf(item.uri), "audio/*", "Share track")) {
                                                Toast.makeText(context, "Couldn't share this track.", Toast.LENGTH_LONG).show()
                                            }
                                        }
                                    )
                                    .clickable {
                                        swipedTrackKey = null
                                        val chosen = visibleTracks.map { it.uri.toString() }
                                        queueUris = if (shuffleEnabled) chosen.shuffled() else chosen
                                        queueCustomized = true
                                        musicPrefs.edit().putString("queue_uris", musicStringListJson(queueUris))
                                            .putBoolean("queue_customized", true).apply()
                                        playTrack(item, preferredQueueUris = queueUris)
                                    }.padding(horizontal = 12.dp, vertical = 11.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Box(Modifier.size(42.dp).clip(RoundedCornerShape(12.dp)).background(LuoThemeColor(Color(0x333B3E44))), contentAlignment = Alignment.Center) {
                                    Icon(if (currentTrack?.uri == item.uri && playing) Icons.Rounded.GraphicEq else Icons.Rounded.MusicNote, null, tint = MusicSilver)
                                }
                                Column(Modifier.weight(1f).padding(start = 12.dp)) {
                                    Text(item.title, color = MusicSilver, fontSize = 13.sp, fontWeight = FontWeight.Medium, maxLines = 1)
                                    Text(item.artist + " · " + item.album, color = MusicMuted, fontSize = 10.sp, maxLines = 1)
                                }
                                Text(timeLabel(item.durationMs), color = MusicMuted, fontSize = 10.sp)
                                if (swipedTrackKey == item.uri.toString()) {
                                    IconButton(onClick = {
                                        if (!LuoShare.shareUris(context, listOf(item.uri), "audio/*", "Share track")) {
                                            Toast.makeText(context, "Couldn't share this track.", Toast.LENGTH_LONG).show()
                                        }
                                        swipedTrackKey = null
                                    }) { Icon(Icons.Rounded.Share, "Share track", tint = MusicSilver) }
                                    IconButton(onClick = {
                                        val activeName = activePlaylist
                                        if (activeName != null) {
                                            playlists = playlists + (activeName to playlists[activeName].orEmpty().filterNot { it == item.uri.toString() })
                                            val root = org.json.JSONObject()
                                            playlists.forEach { (playlistName, uris) -> root.put(playlistName, org.json.JSONArray().apply { uris.forEach { put(it) } }) }
                                            musicPrefs.edit().putString("playlists_json", root.toString()).apply()
                                        } else pendingPlaylistTrack = item
                                        swipedTrackKey = null
                                    }) {
                                        Icon(
                                            if (activePlaylist != null) Icons.Rounded.PlaylistRemove else Icons.Rounded.PlaylistAdd,
                                            if (activePlaylist != null) "Remove from playlist" else "Add track to playlist",
                                            tint = MusicMuted
                                        )
                                    }
                                    IconButton(onClick = { toggleFavorite(item); swipedTrackKey = null }) {
                                        Icon(
                                            if (item.uri.toString() in favoriteUris) Icons.Rounded.Star else Icons.Rounded.StarBorder,
                                            contentDescription = if (item.uri.toString() in favoriteUris) "Remove favourite" else "Add favourite",
                                            tint = if (item.uri.toString() in favoriteUris) LuoThemeColor(Color(0xFFFFD66B)) else MusicMuted
                                        )
                                    }
                                    IconButton(onClick = { swipedTrackKey = null }) {
                                        Icon(Icons.Rounded.Close, "Close track actions", tint = MusicMuted)
                                    }
                                } else {
                                    IconButton(onClick = { swipedTrackKey = item.uri.toString() }) {
                                        Icon(Icons.Rounded.MoreHoriz, "Track actions", tint = MusicMuted)
                                    }
                                }
                            }
                        }
                    }
                }
            }

            LuoGlassPanel(Modifier.fillMaxWidth().padding(top = 8.dp, bottom = 10.dp), radius = 24.dp) {
                Column(Modifier.padding(horizontal = 15.dp, vertical = 13.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.size(44.dp).clip(RoundedCornerShape(12.dp)).background(Brush.linearGradient(listOf(LuoThemeColor(Color(0xFF73777F)), LuoThemeColor(Color(0xFF202124))))), contentAlignment = Alignment.Center) {
                            Icon(Icons.Rounded.GraphicEq, null, tint = MusicSilver, modifier = Modifier.size(24.dp))
                        }
                        Column(Modifier.weight(1f).padding(start = 11.dp)) {
                            Text(currentTrack?.title ?: "Nothing playing", color = MusicSilver, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
                            Text(currentTrack?.artist ?: "Choose a track from your library", color = MusicMuted, fontSize = 10.sp, maxLines = 1)
                        }
                        IconButton(onClick = { showQueueDialog = true }, enabled = queueTracks.isNotEmpty()) {
                            Icon(Icons.Rounded.QueueMusic, "Open playback queue", tint = if (queueTracks.isNotEmpty()) MusicSilver else MusicMuted)
                        }
                        IconButton(onClick = { showSleepTimerDialog = true }) {
                            Icon(Icons.Rounded.Bedtime, "Sleep timer", tint = if (sleepTimerLabel != null) MusicSilver else MusicMuted)
                        }
                        currentTrack?.let { track ->
                            IconButton(onClick = { toggleFavorite(track) }) {
                                Icon(
                                    if (track.uri.toString() in favoriteUris) Icons.Rounded.Star else Icons.Rounded.StarBorder,
                                    contentDescription = "Toggle favourite",
                                    tint = if (track.uri.toString() in favoriteUris) LuoThemeColor(Color(0xFFFFD66B)) else MusicMuted
                                )
                            }
                        }
                        IconButton(onClick = {
                            val enabled = !shuffleEnabled
                            shuffleEnabled = enabled
                            val currentUri = currentTrack?.uri?.toString()
                            val existing = scopedQueueUris
                                .filter { uri -> tracks.any { it.uri.toString() == uri } }.distinct()
                            val currentFirst = currentUri?.takeIf { it in existing }
                            val remaining = existing.filterNot { it == currentFirst }
                            queueUris = if (enabled) listOfNotNull(currentFirst) + remaining.shuffled()
                                else listOfNotNull(currentFirst) + tracks.map { it.uri.toString() }.filter { it in remaining }
                            queueCustomized = true
                            musicPrefs.edit().putBoolean("shuffle_enabled", enabled)
                                .putString("queue_uris", musicStringListJson(queueUris))
                                .putBoolean("queue_customized", true).apply()
                            syncPlaybackQueue(queueUris)
                        }) {
                            Icon(Icons.Rounded.Shuffle, "Toggle shuffle", tint = if (shuffleEnabled) MusicSilver else MusicMuted)
                        }
                        IconButton(onClick = {
                            repeatMode = (repeatMode + 1) % 3
                            player?.repeatMode = when (repeatMode) {
                                1 -> Player.REPEAT_MODE_ALL
                                2 -> Player.REPEAT_MODE_ONE
                                else -> Player.REPEAT_MODE_OFF
                            }
                            musicPrefs.edit().putInt("repeat_mode", repeatMode).putBoolean("repeat_track", repeatMode == 2).apply()
                        }) {
                            Icon(if (repeatMode == 2) Icons.Rounded.RepeatOne else Icons.Rounded.Repeat,
                                "Repeat mode: ${listOf("Off", "All", "One")[repeatMode]}",
                                tint = if (repeatMode == 0) MusicMuted else MusicSilver)
                        }
                    }
                    Slider(value = if (duration > 0) position.coerceIn(0, duration).toFloat() else 0f,
                        onValueChange = { position = it.toInt() }, onValueChangeFinished = { if (prepared) { player?.seekTo(position.toLong()); persistPlaybackPosition(position) } },
                        valueRange = 0f..duration.coerceAtLeast(1).toFloat(), enabled = prepared)
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text(timeLabel(position.toLong()), color = MusicMuted, fontSize = 9.sp)
                        Text(timeLabel(duration.toLong()), color = MusicMuted, fontSize = 9.sp)
                    }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly, verticalAlignment = Alignment.CenterVertically) {
                        val canGoPrevious = queueIndex > 0 || (repeatMode == 1 && queueTracks.size > 1 && queueIndex == 0)
                        IconButton(onClick = {
                            val target = when {
                                queueIndex > 0 -> queueIndex - 1
                                repeatMode == 1 && queueTracks.isNotEmpty() -> queueTracks.lastIndex
                                else -> -1
                            }
                            if (target >= 0) playTrack(queueTracks[target])
                        }, enabled = canGoPrevious) {
                            Icon(Icons.Rounded.SkipPrevious, "Previous track", tint = if (canGoPrevious) MusicSilver else MusicMuted)
                        }
                        MusicIcon(Icons.Rounded.Replay10, "Back ten seconds") {
                            if (prepared) {
                                val target = (position - 10000).coerceAtLeast(0)
                                player?.seekTo(target.toLong())
                                position = target
                                persistPlaybackPosition(target)
                            }
                        }
                        Surface(Modifier.size(58.dp).clickable(enabled = currentTrack != null) {
                            if (!prepared) {
                                currentTrack?.let { playTrack(it, position) }
                            } else {
                                val active = player ?: return@clickable
                                if (active.isPlaying) {
                                    active.pause()
                                    playing = false
                                    persistPlaybackPosition(active.currentPosition.toInt())
                                } else {
                                    active.play()
                                }
                            }
                        }, shape = CircleShape, color = MusicSilver) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(if (playing) Icons.Rounded.Pause else Icons.Rounded.PlayArrow, null, tint = MusicBg, modifier = Modifier.size(32.dp))
                            }
                        }
                        MusicIcon(Icons.Rounded.Forward10, "Forward ten seconds") {
                            if (prepared) {
                                val target = (position + 10000).coerceAtMost(duration)
                                player?.seekTo(target.toLong())
                                position = target
                                persistPlaybackPosition(target)
                            }
                        }
                        val canGoNext = queueIndex >= 0 && (queueIndex < queueTracks.lastIndex || (repeatMode == 1 && queueTracks.size > 1))
                        IconButton(onClick = {
                            val target = when {
                                queueIndex < queueTracks.lastIndex -> queueIndex + 1
                                repeatMode == 1 && queueTracks.isNotEmpty() -> 0
                                else -> -1
                            }
                            if (target >= 0) playTrack(queueTracks[target])
                        }, enabled = canGoNext) {
                            Icon(Icons.Rounded.SkipNext, "Next track", tint = if (canGoNext) MusicSilver else MusicMuted)
                        }
                    }
                }
            }
            if (error != null) Text(error!!, color = LuoThemeColor(Color(0xFFFFB4AB)), fontSize = 11.sp, modifier = Modifier.padding(bottom = 8.dp))
            if (showPlaylistManager) {
                AlertDialog(
                    onDismissRequest = { showPlaylistManager = false },
                    title = { Text("Manage playlists") },
                    text = {
                        Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                            playlists.forEach { (name, uris) ->
                                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                    Column(Modifier.weight(1f)) {
                                        Text(name, color = MusicSilver, fontSize = 12.sp, maxLines = 1)
                                        Text("${uris.size} saved tracks", color = MusicMuted, fontSize = 10.sp)
                                    }
                                    IconButton(onClick = {
                                        renamePlaylistSource = name
                                        renamePlaylistText = name
                                        playlistNameError = null
                                        showPlaylistManager = false
                                        showRenamePlaylist = true
                                    }) { Icon(Icons.Rounded.Edit, "Rename playlist", tint = MusicSilver) }
                                    IconButton(onClick = {
                                        playlistToDelete = name
                                        showPlaylistManager = false
                                        showDeletePlaylist = true
                                    }) { Icon(Icons.Rounded.Delete, "Delete playlist", tint = LuoThemeColor(Color(0xFFFFB4AB))) }
                                }
                            }
                        }
                    },
                    confirmButton = { TextButton(onClick = { showPlaylistManager = false }) { Text("Done") } }
                )
            }
            if (showRenamePlaylist) {
                AlertDialog(
                    onDismissRequest = { showRenamePlaylist = false; renamePlaylistSource = null; playlistNameError = null },
                    title = { Text("Rename playlist") },
                    text = {
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            OutlinedTextField(value = renamePlaylistText, onValueChange = { renamePlaylistText = it.take(32); playlistNameError = null }, singleLine = true, label = { Text("New name") }, isError = playlistNameError != null)
                            playlistNameError?.let { Text(it, color = LuoThemeColor(Color(0xFFFFB4AB)), fontSize = 11.sp) }
                        }
                    },
                    confirmButton = {
                        TextButton(onClick = {
                            val oldName = renamePlaylistSource
                            val newName = renamePlaylistText.trim()
                            when {
                                oldName == null -> { showRenamePlaylist = false }
                                newName.isEmpty() -> playlistNameError = "Enter a playlist name."
                                newName != oldName && playlists.containsKey(newName) -> playlistNameError = "That playlist name is already in use."
                                else -> {
                                    val contents = playlists[oldName].orEmpty()
                                    playlists = playlists.toMutableMap().apply { remove(oldName); put(newName, contents) }
                                    val root = org.json.JSONObject()
                                    playlists.forEach { (playlistName, uris) -> root.put(playlistName, org.json.JSONArray().apply { uris.forEach { put(it) } }) }
                                    musicPrefs.edit().putString("playlists_json", root.toString()).apply()
                                    if (activePlaylist == oldName) activePlaylist = newName
                                    showRenamePlaylist = false
                                    renamePlaylistSource = null
                                    playlistNameError = null
                                }
                            }
                        }) { Text("Save") }
                    },
                    dismissButton = { TextButton(onClick = { showRenamePlaylist = false; renamePlaylistSource = null; playlistNameError = null }) { Text("Cancel") } }
                )
            }
            if (showDeletePlaylist) {
                AlertDialog(
                    onDismissRequest = { showDeletePlaylist = false; playlistToDelete = null },
                    title = { Text("Delete playlist?") },
                    text = { Text("This removes the playlist only. Your audio files remain on the device.") },
                    confirmButton = {
                        TextButton(onClick = {
                            val name = playlistToDelete
                            if (name != null) {
                                playlists = playlists - name
                                val root = org.json.JSONObject()
                                playlists.forEach { (playlistName, uris) -> root.put(playlistName, org.json.JSONArray().apply { uris.forEach { put(it) } }) }
                                musicPrefs.edit().putString("playlists_json", root.toString()).apply()
                                if (activePlaylist == name) activePlaylist = null
                            }
                            showDeletePlaylist = false
                            playlistToDelete = null
                        }) { Text("Delete", color = LuoThemeColor(Color(0xFFFFB4AB))) }
                    },
                    dismissButton = { TextButton(onClick = { showDeletePlaylist = false; playlistToDelete = null }) { Text("Cancel") } }
                )
            }
            pendingPlaylistTrack?.let { track ->
                AlertDialog(
                    onDismissRequest = { pendingPlaylistTrack = null },
                    title = { Text("Add to playlist") },
                    text = {
                        if (playlists.isEmpty()) Text("Create a playlist first, then add songs from your library.")
                        else Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                            playlists.keys.forEach { name ->
                                val alreadyAdded = track.uri.toString() in playlists[name].orEmpty()
                                TextButton(
                                    onClick = {
                                        if (!alreadyAdded) {
                                            playlists = playlists + (name to (playlists[name].orEmpty() + track.uri.toString()))
                                            val root = org.json.JSONObject()
                                            playlists.forEach { (playlistName, uris) ->
                                                root.put(playlistName, org.json.JSONArray().apply { uris.forEach { put(it) } })
                                            }
                                            musicPrefs.edit().putString("playlists_json", root.toString()).apply()
                                        }
                                        pendingPlaylistTrack = null
                                    },
                                    enabled = !alreadyAdded,
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Text(if (alreadyAdded) "$name · Added" else name, modifier = Modifier.fillMaxWidth())
                                }
                            }
                        }
                    },
                    confirmButton = { TextButton(onClick = { pendingPlaylistTrack = null }) { Text("Done") } },
                    dismissButton = {
                        TextButton(onClick = {
                            newPlaylistName = ""
                            playlistNameError = null
                            playlistSeedTrack = pendingPlaylistTrack
                            pendingPlaylistTrack = null
                            showCreatePlaylist = true
                        }) { Text("New playlist") }
                    }
                )
            }
            if (showQueueDialog) {
                AlertDialog(
                    onDismissRequest = { showQueueDialog = false },
                    title = { Text("Up next · ${queueTracks.size}") },
                    text = {
                        if (queueTracks.isEmpty()) {
                            Text("Your playback queue is empty.")
                        } else {
                            LazyColumn(Modifier.heightIn(max = 420.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                                itemsIndexed(queueTracks, key = { _, item -> item.uri.toString() }) { index, item ->
                                    Row(
                                        Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp))
                                            .background(if (item.uri == currentTrack?.uri) LuoThemeColor(Color(0x332F3A49)) else Color.Transparent)
                                            .clickable { playTrack(item) }.padding(9.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Text(if (item.uri == currentTrack?.uri) "NOW" else "${index + 1}", color = MusicMuted, fontSize = 9.sp, modifier = Modifier.width(34.dp))
                                        Column(Modifier.weight(1f)) {
                                            Text(item.title, color = MusicSilver, fontSize = 12.sp, maxLines = 1)
                                            Text(item.artist, color = MusicMuted, fontSize = 10.sp, maxLines = 1)
                                        }
                                        IconButton(onClick = {
                                            val updated = queueTracks.toMutableList()
                                            if (index > 0) {
                                                java.util.Collections.swap(updated, index, index - 1)
                                                queueUris = updated.map { it.uri.toString() }
                                                queueCustomized = true
                                                musicPrefs.edit().putString("queue_uris", musicStringListJson(queueUris)).putBoolean("queue_customized", true).apply()
                                                syncPlaybackQueue(queueUris)
                                            }
                                        }, enabled = index > 0) {
                                            Icon(Icons.Rounded.KeyboardArrowUp, "Move up", tint = if (index > 0) MusicSilver else MusicMuted)
                                        }
                                        IconButton(onClick = {
                                            val updated = queueTracks.toMutableList()
                                            if (index < updated.lastIndex) {
                                                java.util.Collections.swap(updated, index, index + 1)
                                                queueUris = updated.map { it.uri.toString() }
                                                queueCustomized = true
                                                musicPrefs.edit().putString("queue_uris", musicStringListJson(queueUris)).putBoolean("queue_customized", true).apply()
                                                syncPlaybackQueue(queueUris)
                                            }
                                        }, enabled = index < queueTracks.lastIndex) {
                                            Icon(Icons.Rounded.KeyboardArrowDown, "Move down", tint = if (index < queueTracks.lastIndex) MusicSilver else MusicMuted)
                                        }
                                        IconButton(onClick = {
                                            val updated = queueTracks.toMutableList().apply { removeAt(index) }
                                            queueUris = updated.map { it.uri.toString() }
                                            queueCustomized = true
                                            musicPrefs.edit().putString("queue_uris", musicStringListJson(queueUris)).putBoolean("queue_customized", true).apply()
                                            syncPlaybackQueue(queueUris)
                                        }) {
                                            Icon(Icons.Rounded.Close, "Remove from queue", tint = MusicMuted)
                                        }
                                    }
                                }
                            }
                        }
                    },
                    confirmButton = { TextButton(onClick = { showQueueDialog = false }) { Text("Done") } },
                    dismissButton = {
                        TextButton(onClick = {
                            queueUris = emptyList()
                            queueCustomized = true
                            musicPrefs.edit().putString("queue_uris", "[]").putBoolean("queue_customized", true).apply()
                            syncPlaybackQueue(emptyList())
                            showQueueDialog = false
                        }, enabled = queueTracks.isNotEmpty()) { Text("Clear queue") }
                    }
                )
            }
            if (showSleepTimerDialog) {
                AlertDialog(
                    onDismissRequest = { showSleepTimerDialog = false },
                    title = { Text("Sleep timer") },
                    text = {
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text("Luo Music will pause playback after the selected time, even if you leave this screen.", color = MusicMuted)
                            MusicSleepTimerPolicy.supportedMinutes.forEach { minutes ->
                                TextButton(
                                    onClick = {
                                        val duration = MusicSleepTimerPolicy.durationMillis(minutes)
                                        if (duration != null) {
                                            runCatching {
                                                context.startService(Intent(context, LuoMusicService::class.java)
                                                    .setAction(LuoMusicService.ACTION_SET_SLEEP_TIMER)
                                                    .putExtra(LuoMusicService.EXTRA_SLEEP_TIMER_MINUTES, minutes))
                                            }.onSuccess { sleepTimerLabel = "$minutes min" }
                                                .onFailure { error = "Couldn't start the sleep timer. Please try again." }
                                        }
                                        showSleepTimerDialog = false
                                    },
                                    modifier = Modifier.fillMaxWidth()
                                ) { Text("Pause after $minutes minutes", modifier = Modifier.fillMaxWidth()) }
                            }
                            if (sleepTimerLabel != null) {
                                TextButton(
                                    onClick = {
                                        runCatching { context.startService(Intent(context, LuoMusicService::class.java).setAction(LuoMusicService.ACTION_CANCEL_SLEEP_TIMER)) }
                                            .onSuccess { sleepTimerLabel = null }
                                            .onFailure { error = "Couldn't cancel the sleep timer." }
                                        showSleepTimerDialog = false
                                    },
                                    modifier = Modifier.fillMaxWidth()
                                ) { Text("Cancel active timer") }
                            }
                        }
                    },
                    confirmButton = { TextButton(onClick = { showSleepTimerDialog = false }) { Text("Close") } }
                )
            }
            if (showCreatePlaylist) {
                AlertDialog(
                    onDismissRequest = { showCreatePlaylist = false; playlistSeedTrack = null; playlistNameError = null },
                    title = { Text("Create playlist") },
                    text = {
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            OutlinedTextField(value = newPlaylistName, onValueChange = { newPlaylistName = it.take(32); playlistNameError = null }, singleLine = true, label = { Text("Playlist name") }, isError = playlistNameError != null)
                            playlistNameError?.let { Text(it, color = LuoThemeColor(Color(0xFFFFB4AB)), fontSize = 11.sp) }
                        }
                    },
                    confirmButton = {
                        TextButton(onClick = {
                            val name = newPlaylistName.trim()
                            when {
                                name.isEmpty() -> playlistNameError = "Enter a playlist name."
                                playlists.containsKey(name) -> playlistNameError = "A playlist with this name already exists."
                                tracks.isEmpty() && playlistSeedTrack == null -> playlistNameError = "No tracks are available yet."
                                else -> {
                                    val selectedTrack = playlistSeedTrack
                                    val initialUris = if (selectedTrack != null) listOf(selectedTrack.uri.toString())
                                        else tracks.map { it.uri.toString() }
                                    playlists = playlists + (name to initialUris)
                                    playlistSeedTrack = null
                                    val root = org.json.JSONObject()
                                    playlists.forEach { (playlistName, uris) -> root.put(playlistName, org.json.JSONArray().apply { uris.forEach { put(it) } }) }
                                    musicPrefs.edit().putString("playlists_json", root.toString()).apply()
                                    activePlaylist = name
                                    favoritesOnly = false
                                    showCreatePlaylist = false
                                }
                            }
                        }) { Text("Create") }
                    },
                    dismissButton = { TextButton(onClick = { showCreatePlaylist = false; playlistSeedTrack = null; playlistNameError = null }) { Text("Cancel") } }
                )
            }
        }
    }
}

private fun hasAudioPermission(context: android.content.Context): Boolean {
    val permission = if (Build.VERSION.SDK_INT >= 33) Manifest.permission.READ_MEDIA_AUDIO else Manifest.permission.READ_EXTERNAL_STORAGE
    return ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED
}

private fun audioPermissionName(): String =
    if (Build.VERSION.SDK_INT >= 33) Manifest.permission.READ_MEDIA_AUDIO else Manifest.permission.READ_EXTERNAL_STORAGE

private fun loadImportedTracks(context: android.content.Context): List<MusicTrack> {
    val prefs = context.getSharedPreferences("luo_music", android.content.Context.MODE_PRIVATE)
    val savedUris = prefs.getStringSet("imported_track_uris", emptySet())?.toSet().orEmpty()
    val validUris = linkedSetOf<String>()
    val tracks = savedUris.mapNotNull { raw ->
        runCatching {
            val uri = Uri.parse(raw)
            require(uri.scheme == "content" || uri.scheme == "file") { "Unsupported imported audio URI." }
            context.contentResolver.openFileDescriptor(uri, "r")?.use { } 
                ?: throw IllegalStateException("Imported audio is no longer accessible.")
            val name = context.contentResolver.query(
                uri,
                arrayOf(OpenableColumns.DISPLAY_NAME),
                null,
                null,
                null
            )?.use { cursor ->
                if (cursor.moveToFirst()) cursor.getString(0) else null
            } ?: uri.lastPathSegment?.substringAfterLast('/') ?: "Imported audio"
            validUris += raw
            MusicTrack(uri, name.substringBeforeLast('.', name), "Imported track", "Device files", 0L)
        }.getOrNull()
    }
    if (validUris != savedUris) {
        prefs.edit().putStringSet("imported_track_uris", validUris).apply()
    }
    return tracks
}

private fun loadAudioTracks(resolver: android.content.ContentResolver): List<MusicTrack> {
    val collection = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) MediaStore.Audio.Media.getContentUri(MediaStore.VOLUME_EXTERNAL)
    else MediaStore.Audio.Media.EXTERNAL_CONTENT_URI
    val projection = arrayOf(MediaStore.Audio.Media._ID, MediaStore.Audio.Media.TITLE, MediaStore.Audio.Media.ARTIST,
        MediaStore.Audio.Media.ALBUM, MediaStore.Audio.Media.DURATION)
    val tracks = mutableListOf<MusicTrack>()
    runCatching {
        resolver.query(collection, projection, MediaStore.Audio.Media.IS_MUSIC + " != 0", null,
            MediaStore.Audio.Media.TITLE + " COLLATE NOCASE ASC")
    }.getOrNull()?.use { cursor ->
        val id = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media._ID)
        val title = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.TITLE)
        val artist = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.ARTIST)
        val album = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.ALBUM)
        val duration = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.DURATION)
        while (cursor.moveToNext()) {
            val mediaId = cursor.getLong(id)
            tracks.add(MusicTrack(ContentUris.withAppendedId(collection, mediaId),
                cursor.getString(title) ?: "Unknown track",
                cursor.getString(artist)?.takeUnless { it == "<unknown>" } ?: "Unknown artist",
                cursor.getString(album)?.takeUnless { it == "<unknown>" } ?: "Unknown album",
                cursor.getLong(duration)))
        }
    }
    return tracks
}


private fun loadMusicStringList(raw: String?): List<String> = runCatching {
    val array = org.json.JSONArray(raw ?: "[]")
    (0 until array.length()).map { array.getString(it) }
}.getOrDefault(emptyList())

private fun musicStringListJson(values: List<String>): String =
    org.json.JSONArray().apply { values.forEach { put(it) } }.toString()

private fun loadMusicPlaylists(raw: String?): Map<String, List<String>> = runCatching {
    val root = org.json.JSONObject(raw ?: "{}")
    root.keys().asSequence().associateWith { name ->
        val array = root.getJSONArray(name)
        (0 until array.length()).map { array.getString(it) }
    }
}.getOrDefault(emptyMap())

private fun timeLabel(milliseconds: Long): String {
    val seconds = (milliseconds / 1000).coerceAtLeast(0)
    return "%d:%02d".format(seconds / 60, seconds % 60)
}

@Composable
private fun MusicIcon(icon: androidx.compose.ui.graphics.vector.ImageVector, description: String, onClick: () -> Unit) {
    Surface(Modifier.size(42.dp).clickable(onClick = onClick), shape = CircleShape, color = LuoThemeColor(Color(0x35FFFFFF)),
        border = androidx.compose.foundation.BorderStroke(1.dp, LuoThemeColor(Color(0x44FFFFFF)))) {
        Box(contentAlignment = Alignment.Center) { Icon(icon, description, tint = MusicSilver, modifier = Modifier.size(20.dp)) }
    }
}
