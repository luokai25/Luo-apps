package com.luo.apps

import android.content.ContentValues
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Bundle
import android.os.Build
import android.provider.MediaStore
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ArrowBack
import androidx.compose.material.icons.rounded.ContentCut
import androidx.compose.material.icons.rounded.Movie
import androidx.compose.material.icons.rounded.SaveAlt
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.audio.ChannelMixingAudioProcessor
import androidx.media3.common.audio.ChannelMixingMatrix
import androidx.media3.common.audio.ToInt16PcmAudioProcessor
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView
import androidx.media3.transformer.ProgressHolder
import androidx.media3.transformer.Transformer
import androidx.media3.transformer.Composition
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.EditedMediaItemSequence
import androidx.media3.transformer.ExportResult
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.Effects
import kotlinx.coroutines.delay
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.launch
import java.io.File
import java.io.FileInputStream
import java.util.Locale

private val VideoEditorBg = Color(0xFF090B10)
private val VideoEditorSurface = Color(0xFF171B22)
private val VideoEditorSilver = Color(0xFFE9EDF4)
private val VideoEditorMuted = Color(0xFFA3ADBA)
private val VideoEditorBlue = Color(0xFF8CCBFF)

private fun clippedVideoItem(uri: Uri, range: Pair<Long, Long>? = null): MediaItem {
    val builder = MediaItem.Builder().setUri(uri)
    if (range != null && range.second > range.first) {
        builder.setClippingConfiguration(
            MediaItem.ClippingConfiguration.Builder()
                .setStartPositionMs(range.first)
                .setEndPositionMs(range.second)
                .build()
        )
    }
    return builder.build()
}

private fun readVideoDurationMs(context: android.content.Context, uri: Uri): Long {
    val retriever = MediaMetadataRetriever()
    return try {
        retriever.setDataSource(context, uri)
        retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull()?.coerceAtLeast(0L) ?: 0L
    } catch (_: Exception) {
        0L
    } finally {
        retriever.release()
    }
}

private fun readAudioDurationMs(context: android.content.Context, uri: Uri): Long {
    val retriever = MediaMetadataRetriever()
    return try {
        retriever.setDataSource(context, uri)
        retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull()?.coerceAtLeast(0L) ?: 0L
    } catch (_: Exception) {
        0L
    } finally {
        retriever.release()
    }
}

@OptIn(UnstableApi::class)
private fun normalizedAudioEffects(volume: Float): Effects {
    val mixer = ChannelMixingAudioProcessor()
    for (channels in 1..8) {
        val coefficients = FloatArray(channels * 2)
        coefficients[0] = volume
        if (channels == 1) coefficients[1] = volume
        if (channels > 1) coefficients[3] = volume
        for (channel in 2 until channels) {
            coefficients[channel * 2] = volume * 0.35f
            coefficients[channel * 2 + 1] = volume * 0.35f
        }
        mixer.putChannelMixingMatrix(ChannelMixingMatrix(channels, 2, coefficients))
    }
    return Effects(listOf(ToInt16PcmAudioProcessor(), mixer), emptyList())
}

private fun clippedAudioItem(uri: Uri, startMs: Long, endMs: Long): MediaItem =
    MediaItem.Builder().setUri(uri)
        .setClippingConfiguration(
            MediaItem.ClippingConfiguration.Builder()
                .setStartPositionMs(startMs)
                .setEndPositionMs(endMs)
                .build()
        )
        .build()

class GalleryVideoEditorActivity : ComponentActivity() {
    companion object {
        const val EXTRA_SOURCE_URI = "com.luo.apps.gallery.video.SOURCE_URI"
        const val EXTRA_PROJECT_ID = "com.luo.apps.gallery.video.PROJECT_ID"
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val source = intent.data ?: intent.getStringExtra(EXTRA_SOURCE_URI)?.let(Uri::parse)
        if (source == null) {
            finish()
            return
        }
        setContent {
            MaterialTheme(colorScheme = darkColorScheme(background = VideoEditorBg, surface = VideoEditorSurface, primary = VideoEditorBlue)) {
                GalleryVideoEditorScreen(
                    source = source,
                    requestedProjectId = intent.getStringExtra(EXTRA_PROJECT_ID),
                    onClose = { finish() }
                )
            }
        }
    }
}

@OptIn(UnstableApi::class)
@Composable
private fun GalleryVideoEditorScreen(source: Uri, requestedProjectId: String?, onClose: () -> Unit) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    var durationMs by remember(source) { mutableLongStateOf(0L) }
    LaunchedEffect(source) {
        durationMs = withContext(Dispatchers.IO) { readVideoDurationMs(context, source) }
    }
    var extraClips by remember(source) { mutableStateOf<List<Uri>>(emptyList()) }
    var extraClipRanges by remember(source) { mutableStateOf<Map<Uri, Pair<Long, Long>>>(emptyMap()) }
    var extraClipDurations by remember(source) { mutableStateOf<Map<Uri, Long>>(emptyMap()) }
    var missingSavedClips by remember(source) { mutableStateOf<Map<Uri, GallerySavedClip>>(emptyMap()) }
    var savedAudioTrack by remember(source) { mutableStateOf<GallerySavedAudioTrack?>(null) }
    var relinkingClipUri by remember(source) { mutableStateOf<Uri?>(null) }
    var selectedExtraClip by remember(source) { mutableIntStateOf(-1) }
    var trimStartMs by remember(source) { mutableLongStateOf(0L) }
    var trimEndMs by remember(source, durationMs) { mutableLongStateOf(durationMs) }
    var timelinePositionMs by remember(source) { mutableLongStateOf(0L) }
    var isTimelineScrubbing by remember(source) { mutableStateOf(false) }
    var resumePlaybackAfterScrub by remember(source) { mutableStateOf(false) }
    var projectRestored by remember(source) { mutableStateOf(false) }
    var projectId by remember(source) { mutableStateOf<String?>(requestedProjectId) }
    var projectName by remember(source) { mutableStateOf("Video project") }
    var projectLoadFailed by remember(source) { mutableStateOf(false) }
    var projectStatus by remember(source) { mutableStateOf<String?>(null) }

    LaunchedEffect(source, durationMs) {
        if (durationMs <= 0L) {
            projectRestored = true
            return@LaunchedEffect
        }
        val loadResult = withContext(Dispatchers.IO) {
            runCatching { GalleryVideoProjectStore.load(context.filesDir, source.toString(), requestedProjectId) }
        }
        val saved = loadResult.getOrNull()
        if (loadResult.isFailure) {
            projectLoadFailed = true
            projectStatus = "The saved project could not be recovered. Autosave is paused to protect the previous data."
        } else if (saved != null && saved.sourceDurationMs != durationMs) {
            projectLoadFailed = true
            projectStatus = "The source duration changed. The previous project is preserved and autosave is paused."
        } else if (saved != null) {
            savedAudioTrack = saved.audioTrack
            projectId = saved.projectId
            projectName = saved.projectName
            trimStartMs = saved.sourceStartMs.coerceIn(0L, (durationMs - 250L).coerceAtLeast(0L))
            trimEndMs = saved.sourceEndMs.coerceIn((trimStartMs + 250L).coerceAtMost(durationMs), durationMs)
            val missing = linkedMapOf<Uri, GallerySavedClip>()
            val restored = saved.clips.mapNotNull { clip ->
                val uri = runCatching { Uri.parse(clip.uri) }.getOrNull() ?: return@mapNotNull null
                val currentDuration = withContext(Dispatchers.IO) { readVideoDurationMs(context, uri) }
                val normalized = clip.copy(
                    startMs = clip.startMs.coerceIn(0L, clip.durationMs),
                    endMs = clip.endMs.coerceIn(0L, clip.durationMs)
                )
                if (currentDuration <= 0L || currentDuration != clip.durationMs) missing[uri] = normalized
                uri to normalized
            }
            extraClips = restored.map { it.first }
            extraClipRanges = restored.associate { it.first to (it.second.startMs to it.second.endMs) }
            extraClipDurations = restored.associate { it.first to it.second.durationMs }
            missingSavedClips = missing
            projectStatus = if (missing.isNotEmpty()) "${missing.size} saved clip(s) need relinking. Their order and trim ranges are preserved." else "Project restored"
        } else {
            savedAudioTrack = null
            projectId = requestedProjectId ?: java.util.UUID.randomUUID().toString()
            projectName = "Video project"
        }
        projectRestored = true
    }

    LaunchedEffect(source, projectId, projectName, projectRestored, projectLoadFailed, trimStartMs, trimEndMs, extraClips, extraClipRanges, extraClipDurations, missingSavedClips, savedAudioTrack) {
        if (!projectRestored || projectLoadFailed || durationMs <= 0L) return@LaunchedEffect
        delay(450)
        val saved = withContext(Dispatchers.IO) {
            runCatching {
                val snapshot = GalleryVideoProjectDraft(
                    sourceUri = source.toString(),
                    sourceDurationMs = durationMs,
                    sourceStartMs = trimStartMs,
                    sourceEndMs = trimEndMs,
                    clips = extraClips.mapNotNull { uri ->
                        missingSavedClips[uri]?.let { return@mapNotNull it }
                        val range = extraClipRanges[uri] ?: return@mapNotNull null
                        val clipDuration = extraClipDurations[uri] ?: readVideoDurationMs(context, uri)
                        if (clipDuration <= 0L || range.first < 0L || range.second > clipDuration || range.second <= range.first) null
                        else GallerySavedClip(uri.toString(), clipDuration, range.first, range.second)
                    },
                    audioTrack = savedAudioTrack,
                    projectId = projectId ?: return@runCatching,
                    projectName = projectName
                )
                GalleryVideoProjectStore.save(context.filesDir, snapshot)
            }.isSuccess
        }
        if (saved) projectStatus = if (missingSavedClips.isNotEmpty()) {
            "${missingSavedClips.size} saved clip(s) still need relinking. Their order and trim ranges are preserved."
        } else "Project saved automatically"
    }

    var exporting by remember { mutableStateOf(false) }
    val saveScope = rememberCoroutineScope()
    val closeEditor: () -> Unit = {
        saveScope.launch {
            if (!projectRestored || projectLoadFailed || durationMs <= 0L) {
                onClose()
            } else {
                val saved = withContext(Dispatchers.IO) {
                    runCatching {
                        val clips = extraClips.mapNotNull { uri ->
                            missingSavedClips[uri]?.let { return@mapNotNull it }
                            val range = extraClipRanges[uri] ?: return@mapNotNull null
                            val clipDuration = extraClipDurations[uri] ?: readVideoDurationMs(context, uri)
                            if (clipDuration <= 0L || range.first < 0L || range.second > clipDuration || range.second <= range.first) null
                            else GallerySavedClip(uri.toString(), clipDuration, range.first, range.second)
                        }
                        GalleryVideoProjectStore.save(
                            context.filesDir,
                            GalleryVideoProjectDraft(
                                sourceUri = source.toString(),
                                sourceDurationMs = durationMs,
                                sourceStartMs = trimStartMs,
                                sourceEndMs = trimEndMs,
                                clips = clips,
                                audioTrack = savedAudioTrack,
                                projectId = projectId ?: return@runCatching,
                                projectName = projectName
                            )
                        )
                    }.isSuccess
                }
                if (saved) onClose() else projectStatus = "Couldn't save the latest edits. Please try again before leaving."
            }
        }
    }
    BackHandler(enabled = !exporting) { closeEditor() }
    var exportProgress by remember { mutableFloatStateOf(0f) }
    var exportMessage by remember { mutableStateOf<String?>(null) }
    var activeTransformer by remember { mutableStateOf<Transformer?>(null) }
    var pendingLegacyOutput by remember { mutableStateOf<File?>(null) }
    val latestTransformer = rememberUpdatedState(activeTransformer)
    val latestLegacyOutput = rememberUpdatedState(pendingLegacyOutput)
    val playableExtraClips = remember(extraClips, missingSavedClips) {
        extraClips.filterNot { it in missingSavedClips }
    }
    val playbackSegments = remember(source, trimStartMs, trimEndMs, playableExtraClips, extraClipRanges, extraClipDurations) {
        buildList {
            add(GalleryPlaybackSegment(trimStartMs, trimEndMs))
            playableExtraClips.forEach { uri ->
                val range = extraClipRanges[uri] ?: (0L to (extraClipDurations[uri] ?: 0L))
                add(GalleryPlaybackSegment(range.first.coerceAtLeast(0L), range.second.coerceAtLeast(range.first)))
            }
        }
    }
    val timelineDurationMs = remember(playbackSegments) { playbackSegments.sumOf { it.durationMs } }

    var audioTrackStatus by remember(source) { mutableStateOf<String?>(null) }
    val player = remember(source) {
        ExoPlayer.Builder(context).build().apply {
            setMediaItem(MediaItem.fromUri(source))
            prepare()
            playWhenReady = false
        }
    }

    val audioPlayer = remember(source) {
        ExoPlayer.Builder(context).build().apply { playWhenReady = false }
    }
    DisposableEffect(audioPlayer) {
        val listener = object : Player.Listener {
            override fun onPlaybackStateChanged(playbackState: Int) {
                when (playbackState) {
                    Player.STATE_BUFFERING -> audioTrackStatus = "Loading music preview…"
                    Player.STATE_READY -> audioTrackStatus = "Music preview ready"
                    Player.STATE_ENDED -> audioTrackStatus = "Music preview finished"
                }
            }

            override fun onIsPlayingChanged(isPlaying: Boolean) {
                if (isPlaying) {
                    audioTrackStatus = "Music preview playing"
                } else if (audioPlayer.playbackState == Player.STATE_READY) {
                    audioTrackStatus = "Music preview ready"
                }
            }

            override fun onPlayerError(error: PlaybackException) {
                audioTrackStatus = "Can't preview this music file. Check file access or choose another file."
            }
        }
        audioPlayer.addListener(listener)
        onDispose { audioPlayer.removeListener(listener) }
    }
    LaunchedEffect(audioPlayer, savedAudioTrack?.uri, savedAudioTrack?.startMs, savedAudioTrack?.endMs) {
        audioPlayer.pause()
        val track = savedAudioTrack
        if (track == null) {
            audioPlayer.clearMediaItems()
            audioTrackStatus = null
        } else {
            val uri = runCatching { Uri.parse(track.uri) }.getOrNull()
            if (uri == null) {
                audioTrackStatus = "The saved music source is invalid. Remove it and add it again."
            } else {
                runCatching {
                    audioPlayer.setMediaItem(clippedAudioItem(uri, track.startMs, track.endMs))
                    audioPlayer.volume = if (track.muted) 0f else track.volume.coerceIn(0f, 1f)
                    audioTrackStatus = "Loading music preview…"
                    audioPlayer.prepare()
                }.onFailure {
                    audioTrackStatus = "Music file unavailable. Re-add the audio file to restore access."
                }
            }
        }
    }

    LaunchedEffect(player, playableExtraClips) {
        val playlist = buildList {
            add(MediaItem.fromUri(source))
            playableExtraClips.forEach { uri -> add(MediaItem.fromUri(uri)) }
        }
        player.setMediaItems(playlist, true)
        player.prepare()
        player.playWhenReady = false
        player.seekTo(0, trimStartMs)
    }
    DisposableEffect(player, lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_PAUSE) {
                player.pause()
                audioPlayer.pause()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            player.release()
            audioPlayer.release()
            latestTransformer.value?.cancel()
            latestLegacyOutput.value?.delete()
        }
    }

    LaunchedEffect(player, trimStartMs, trimEndMs, playableExtraClips, extraClipRanges, playbackSegments) {
        while (true) {
            if (player.isPlaying) {
                val index = player.currentMediaItemIndex
                if (index == 0) {
                    if (player.currentPosition < trimStartMs) player.seekTo(0, trimStartMs)
                    else if (player.currentPosition >= trimEndMs) {
                        if (playableExtraClips.isNotEmpty()) {
                            val nextUri = playableExtraClips.first()
                            player.seekTo(1, extraClipRanges[nextUri]?.first ?: 0L)
                        } else player.seekTo(0, trimStartMs)
                    }
                } else if (index in 1..playableExtraClips.size) {
                    val uri = playableExtraClips[index - 1]
                    val range = extraClipRanges[uri] ?: (0L to 0L)
                    if (range.second > range.first && player.currentPosition < range.first) {
                        player.seekTo(index, range.first)
                    } else if (range.second > range.first && player.currentPosition >= range.second) {
                        if (index < playableExtraClips.size) {
                            val nextUri = playableExtraClips[index]
                            player.seekTo(index + 1, extraClipRanges[nextUri]?.first ?: 0L)
                        } else player.seekTo(0, trimStartMs)
                    }
                }
            }
            if (!isTimelineScrubbing) {
                timelinePositionMs = galleryTimelinePositionForPlayer(
                    playbackSegments, player.currentMediaItemIndex, player.currentPosition
                )
            }
            val music = savedAudioTrack
            if (music != null && !music.muted && !exporting) {
                val musicTimelineEnd = music.timelineStartMs + (music.endMs - music.startMs)
                val projectPosition = timelinePositionMs
                if (projectPosition >= music.timelineStartMs && projectPosition < musicTimelineEnd) {
                    // ExoPlayer exposes positions relative to the clipped media window.
                    val expectedAudioPosition = projectPosition - music.timelineStartMs
                    if (kotlin.math.abs(audioPlayer.currentPosition - expectedAudioPosition) > 250L) {
                        audioPlayer.seekTo(expectedAudioPosition.coerceAtLeast(0L))
                    }
                    audioPlayer.volume = music.volume.coerceIn(0f, 1f)
                    if (player.isPlaying && !isTimelineScrubbing) audioPlayer.play() else audioPlayer.pause()
                } else {
                    audioPlayer.pause()
                    if (projectPosition < music.timelineStartMs && audioPlayer.currentPosition != 0L) {
                        audioPlayer.seekTo(0L)
                    }
                }
            } else {
                audioPlayer.pause()
            }
            delay(100)
        }
    }

    LaunchedEffect(exporting, activeTransformer) {
        while (exporting) {
            val holder = ProgressHolder()
            val state = activeTransformer?.getProgress(holder) ?: Transformer.PROGRESS_STATE_NOT_STARTED
            if (state == Transformer.PROGRESS_STATE_AVAILABLE) exportProgress = holder.progress / 100f
            delay(350)
        }
    }

    val addAudioLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { selectedUri ->
        if (selectedUri != null) {
            val retained = runCatching {
                context.contentResolver.takePersistableUriPermission(selectedUri, android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION)
                true
            }.getOrDefault(false)
            if (!retained) {
                audioTrackStatus = "Android could not retain access to this audio file. Choose another provider or file."
            } else {
                saveScope.launch {
                    val audioDuration = withContext(Dispatchers.IO) { readAudioDurationMs(context, selectedUri) }
                    if (audioDuration <= 250L) {
                        audioTrackStatus = "This audio file is too short or has no readable duration."
                    } else {
                        savedAudioTrack = GallerySavedAudioTrack(
                            uri = selectedUri.toString(),
                            durationMs = audioDuration,
                            startMs = 0L,
                            endMs = audioDuration,
                            timelineStartMs = 0L,
                            volume = 0.8f,
                            muted = false
                        )
                        audioTrackStatus = "Music track added"
                    }
                }
            }
        }
    }

    val addClipsLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { selectedUris ->
        val candidates = selectedUris.filterNot { it == source || it in extraClips }
        val accepted = candidates.filter { uri ->
            runCatching {
                context.contentResolver.takePersistableUriPermission(uri, android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION)
                true
            }.getOrDefault(false)
        }
        val rejected = candidates.size - accepted.size
        if (accepted.isEmpty()) {
            exportMessage = if (rejected > 0) "Android could not retain access to the selected files. Choose files from a provider that supports persistent access." else "No additional clips selected."
        } else {
            saveScope.launch {
                val durations = withContext(Dispatchers.IO) {
                    accepted.associateWith { uri -> readVideoDurationMs(context, uri) }
                }
                extraClipDurations = extraClipDurations + durations
                extraClipRanges = extraClipRanges + accepted.associateWith { uri -> 0L to (durations[uri] ?: 0L) }
                extraClips = extraClips + accepted
                exportMessage = buildString {
                    append("${accepted.size} clip(s) added to the sequence.")
                    if (rejected > 0) append(" $rejected skipped because persistent file access was unavailable.")
                }
            }
        }
    }

    val relinkClipLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { replacement ->
        val oldUri = relinkingClipUri
        relinkingClipUri = null
        if (replacement == null || oldUri == null) return@rememberLauncherForActivityResult
        val permissionRetained = runCatching {
            context.contentResolver.takePersistableUriPermission(replacement, android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION)
            true
        }.getOrDefault(false)
        if (!permissionRetained) {
            projectStatus = "Android could not retain access to that file. Choose a source that supports persistent access."
            return@rememberLauncherForActivityResult
        }
        saveScope.launch {
            val expected = missingSavedClips[oldUri] ?: return@launch
            if (replacement != oldUri && replacement in extraClips) {
                projectStatus = "That file is already in this timeline. Choose a different source."
                return@launch
            }
            val replacementDuration = withContext(Dispatchers.IO) { readVideoDurationMs(context, replacement) }
            if (replacementDuration <= 0L || replacementDuration != expected.durationMs) {
                projectStatus = "The replacement must have the same duration as the missing source."
                return@launch
            }
            val index = extraClips.indexOf(oldUri)
            if (index < 0) return@launch
            extraClips = extraClips.toMutableList().also { it[index] = replacement }
            extraClipRanges = (extraClipRanges - oldUri) + (replacement to (expected.startMs to expected.endMs))
            extraClipDurations = (extraClipDurations - oldUri) + (replacement to replacementDuration)
            missingSavedClips = missingSavedClips - oldUri
            projectStatus = "Missing clip relinked. Its timeline position and trim range were restored."
        }
    }

    val legacySaveLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("video/mp4")) { destination ->
        val output = pendingLegacyOutput
        pendingLegacyOutput = null
        if (destination == null || output == null) {
            output?.delete()
            exportMessage = "Save cancelled."
            exporting = false
        } else {
            runCatching {
                context.contentResolver.openOutputStream(destination)?.use { sink ->
                    FileInputStream(output).use { input -> input.copyTo(sink) }
                } ?: error("The selected location could not be opened.")
                exportMessage = "Saved to the selected location."
            }.onFailure { error ->
                exportMessage = error.message ?: "The edited video could not be saved."
            }
            output.delete()
            exporting = false
        }
    }

    fun exportTrim() {
        if (exporting || durationMs <= 0L || trimEndMs <= trimStartMs) return
        player.pause()
        audioPlayer.pause()
        if (missingSavedClips.isNotEmpty()) {
            exportMessage = "Relink or remove missing clips before exporting this project."
            return
        }
        exporting = true
        exportProgress = 0f
        exportMessage = null
        val output = File(context.cacheDir, "luo-gallery-${System.currentTimeMillis()}.mp4")
        val editedItems = buildList {
            add(
                EditedMediaItem.Builder(clippedVideoItem(source, trimStartMs to trimEndMs))
                    .setEffects(normalizedAudioEffects(1f))
                    .build()
            )
            extraClips.forEach { uri ->
                add(
                    EditedMediaItem.Builder(clippedVideoItem(uri, extraClipRanges[uri]))
                        .setEffects(normalizedAudioEffects(1f))
                        .build()
                )
            }
        }
        val videoSequence = EditedMediaItemSequence.Builder(editedItems).build()
        val sequences = mutableListOf(videoSequence)
        val music = savedAudioTrack
        if (music != null && !music.muted && music.volume > 0f && music.timelineStartMs < timelineDurationMs) {
            val musicUri = Uri.parse(music.uri)
            val effectiveAudioEndMs = minOf(music.endMs, music.startMs + (timelineDurationMs - music.timelineStartMs))
            val audioItem = EditedMediaItem.Builder(
                clippedAudioItem(musicUri, music.startMs, effectiveAudioEndMs)
            ).setRemoveVideo(true)
                .setEffects(normalizedAudioEffects(music.volume.coerceIn(0f, 1f)))
                .build()
            val audioSequenceBuilder = EditedMediaItemSequence.Builder()
            if (music.timelineStartMs > 0L) audioSequenceBuilder.addGap(music.timelineStartMs * 1000L)
            audioSequenceBuilder.addItem(audioItem)
            sequences.add(audioSequenceBuilder.build())
        }
        val composition = Composition.Builder(sequences).build()
        val listener = object : Transformer.Listener {
            override fun onCompleted(composition: Composition, exportResult: ExportResult) {
                if (!output.exists() || output.length() <= 0L) {
                    output.delete()
                    exportMessage = "The video renderer returned an empty file."
                    exporting = false
                    activeTransformer = null
                    return
                }
                if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
                    pendingLegacyOutput = output
                    exportMessage = "Choose where to save your edited video."
                    activeTransformer = null
                    legacySaveLauncher.launch("Luo_Edit_${System.currentTimeMillis()}.mp4")
                    return
                }
                var destination: Uri? = null
                runCatching {
                    val values = ContentValues().apply {
                        put(MediaStore.Video.Media.DISPLAY_NAME, "Luo_Edit_${System.currentTimeMillis()}.mp4")
                        put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
                        put("relative_path", "Movies/Luo Gallery")
                        put("is_pending", 1)
                    }
                    destination = context.contentResolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, values)
                        ?: error("Android could not create the output video.")
                    context.contentResolver.openOutputStream(destination!!)?.use { sink ->
                        FileInputStream(output).use { input -> input.copyTo(sink) }
                    } ?: error("Android could not open the output video.")
                    val published = ContentValues().apply { put("is_pending", 0) }
                    context.contentResolver.update(destination!!, published, null, null)
                    exportMessage = "Saved to Movies / Luo Gallery"
                }.onFailure { error ->
                    destination?.let { runCatching { context.contentResolver.delete(it, null, null) } }
                    exportMessage = error.message ?: "The edited video could not be saved."
                }
                output.delete()
                exporting = false
                activeTransformer = null
            }

            override fun onError(composition: Composition, exportResult: ExportResult, exportException: ExportException) {
                output.delete()
                exportMessage = exportException.message ?: "Video export failed on this device."
                exporting = false
                activeTransformer = null
            }
        }
        runCatching {
            val transformer = Transformer.Builder(context).addListener(listener).build()
            activeTransformer = transformer
            transformer.start(composition, output.absolutePath)
        }.onFailure { error ->
            output.delete()
            exportMessage = error.message ?: "Could not start video export."
            exporting = false
            activeTransformer = null
        }
    }

    Column(
        Modifier.fillMaxSize().background(VideoEditorBg).statusBarsPadding().navigationBarsPadding()
            .verticalScroll(rememberScrollState()).padding(horizontal = 18.dp, vertical = 10.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
            IconButton(onClick = closeEditor, enabled = !exporting) {
                Icon(Icons.Rounded.ArrowBack, contentDescription = "Back", tint = VideoEditorSilver)
            }
            Column(Modifier.weight(1f)) {
                Text("VIDEO STUDIO", color = VideoEditorSilver, fontSize = 12.sp, fontWeight = FontWeight.Bold, letterSpacing = 2.sp)
                Text("Trim · Preview · Export", color = VideoEditorMuted, fontSize = 11.sp)
            }
            Icon(Icons.Rounded.Movie, contentDescription = null, tint = VideoEditorBlue)
        }
        Spacer(Modifier.height(14.dp))
        AndroidView(
            factory = { PlayerView(it).apply { this.player = player; useController = true } },
            update = { it.player = player },
            modifier = Modifier.fillMaxWidth().height(220.dp)
                .background(Color.Black, RoundedCornerShape(22.dp))
        )
        Spacer(Modifier.height(8.dp))
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(formatVideoEditorTime(timelinePositionMs), color = VideoEditorBlue, fontSize = 11.sp)
            Spacer(Modifier.weight(1f))
            Text(formatVideoEditorTime(timelineDurationMs), color = VideoEditorMuted, fontSize = 11.sp)
        }
        Slider(
            value = timelinePositionMs.coerceIn(0L, timelineDurationMs.coerceAtLeast(0L)).toFloat(),
            onValueChange = { value ->
                if (!isTimelineScrubbing) {
                    resumePlaybackAfterScrub = player.isPlaying
                    player.pause()
                    isTimelineScrubbing = true
                }
                timelinePositionMs = value.toLong().coerceIn(0L, timelineDurationMs)
            },
            onValueChangeFinished = {
                galleryTimelineSeekTarget(playbackSegments, timelinePositionMs)?.let { (index, sourcePosition) ->
                    player.seekTo(index, sourcePosition)
                }
                isTimelineScrubbing = false
                if (resumePlaybackAfterScrub) player.play()
                resumePlaybackAfterScrub = false
            },
            valueRange = 0f..timelineDurationMs.coerceAtLeast(1L).toFloat(),
            enabled = !exporting && timelineDurationMs > 0L,
            colors = SliderDefaults.colors(thumbColor = VideoEditorBlue, activeTrackColor = VideoEditorBlue)
        )
        Spacer(Modifier.height(14.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Rounded.ContentCut, contentDescription = null, tint = VideoEditorBlue)
            Spacer(Modifier.width(8.dp))
            Text("TRIM CLIP", color = VideoEditorSilver, fontWeight = FontWeight.SemiBold, fontSize = 13.sp, letterSpacing = 1.5.sp)
            Spacer(Modifier.weight(1f))
            Text("${formatVideoEditorTime(trimEndMs - trimStartMs)} selected", color = VideoEditorMuted, fontSize = 11.sp)
        }
        Spacer(Modifier.height(10.dp))
        Box(Modifier.fillMaxWidth().height(44.dp).background(VideoEditorSurface, RoundedCornerShape(12.dp)).padding(horizontal = 8.dp), contentAlignment = Alignment.Center) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
                repeat(28) { index ->
                    val position = index / 28f
                    val safeDuration = durationMs.coerceAtLeast(1L).toFloat()
                    val selected = position >= trimStartMs.toFloat() / safeDuration && position <= trimEndMs.toFloat() / safeDuration
                    Box(Modifier.weight(1f).height(if (index % 3 == 0) 24.dp else 15.dp).background(if (selected) VideoEditorBlue else Color(0xFF414A56), RoundedCornerShape(3.dp)))
                }
            }
        }
        Spacer(Modifier.height(12.dp))
        if (durationMs > 250L) {
            Text("IN  ·  ${formatVideoEditorTime(trimStartMs)}", color = VideoEditorMuted, fontSize = 11.sp)
            Slider(
                value = trimStartMs.toFloat(),
                onValueChange = { trimStartMs = it.toLong().coerceAtMost((trimEndMs - 250L).coerceAtLeast(0L)) },
                valueRange = 0f..(durationMs - 250L).toFloat(),
                enabled = !exporting,
                colors = SliderDefaults.colors(thumbColor = VideoEditorBlue, activeTrackColor = VideoEditorBlue)
            )
            Text("OUT  ·  ${formatVideoEditorTime(trimEndMs)}", color = VideoEditorMuted, fontSize = 11.sp)
            Slider(
                value = trimEndMs.toFloat(),
                onValueChange = { trimEndMs = it.toLong().coerceAtLeast(trimStartMs + 250L).coerceAtMost(durationMs) },
                valueRange = 250f..durationMs.toFloat(),
                enabled = !exporting,
                colors = SliderDefaults.colors(thumbColor = VideoEditorBlue, activeTrackColor = VideoEditorBlue)
            )
        } else {
            Text(
                if (durationMs == 0L) "Video duration could not be read. This file cannot be exported yet."
                else "This clip is shorter than the minimum trim interval.",
                color = VideoEditorMuted,
                fontSize = 11.sp
            )
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text("Original  ${formatVideoEditorTime(durationMs)}", color = VideoEditorMuted, fontSize = 10.sp)
            Text("Output  ${formatVideoEditorTime(trimEndMs - trimStartMs)}", color = VideoEditorBlue, fontSize = 10.sp, fontWeight = FontWeight.SemiBold)
        }
        Spacer(Modifier.height(22.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("TIMELINE", color = VideoEditorMuted, fontSize = 10.sp, letterSpacing = 2.sp, modifier = Modifier.weight(1f))
            TextButton(onClick = { addClipsLauncher.launch(arrayOf("video/*")) }, enabled = !exporting) {
                Text("＋ Add clips", color = VideoEditorBlue)
            }
        }
        Spacer(Modifier.height(8.dp))
        VideoTrackRow("VIDEO", "Clip 1 · trimmed source", VideoEditorBlue)
        extraClips.forEachIndexed { index, uri ->
            val range = extraClipRanges[uri] ?: (0L to 0L)
            val currentRowIndex by rememberUpdatedState(index)
            val currentClips by rememberUpdatedState(extraClips)
            val currentSelection by rememberUpdatedState(selectedExtraClip)
            val currentExporting by rememberUpdatedState(exporting)
            val dragThresholdPx = with(androidx.compose.ui.platform.LocalDensity.current) { 48.dp.toPx() }
            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(vertical = 3.dp)
                    .background(VideoEditorSurface, RoundedCornerShape(10.dp))
                    .pointerInput(uri) {
                        var accumulatedDrag = 0f
                        detectDragGesturesAfterLongPress(
                            onDragEnd = { accumulatedDrag = 0f },
                            onDragCancel = { accumulatedDrag = 0f }
                        ) { change, dragAmount ->
                            change.consume()
                            if (currentExporting) return@detectDragGesturesAfterLongPress
                            accumulatedDrag += dragAmount.y
                            val from = currentRowIndex
                            if (accumulatedDrag >= dragThresholdPx && from < currentClips.lastIndex) {
                                val to = from + 1
                                extraClips = galleryMoveClipInSequence(currentClips, from, to)
                                selectedExtraClip = when (currentSelection) {
                                    from -> to
                                    to -> from
                                    else -> currentSelection
                                }
                                accumulatedDrag -= dragThresholdPx
                            } else if (accumulatedDrag <= -dragThresholdPx && from > 0) {
                                val to = from - 1
                                extraClips = galleryMoveClipInSequence(currentClips, from, to)
                                selectedExtraClip = when (currentSelection) {
                                    from -> to
                                    to -> from
                                    else -> currentSelection
                                }
                                accumulatedDrag += dragThresholdPx
                            }
                        }
                    }
                    .padding(horizontal = 12.dp, vertical = 7.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("CLIP ${index + 2}", color = VideoEditorBlue, fontSize = 9.sp, fontWeight = FontWeight.Bold, modifier = Modifier.width(58.dp))
                Text(
                    if (range.second > range.first) "${formatVideoEditorTime(range.second - range.first)} · trimmed" else "Duration unavailable",
                    color = VideoEditorSilver, fontSize = 10.sp, modifier = Modifier.weight(1f)
                )
                if (uri in missingSavedClips) {
                    TextButton(
                        onClick = { relinkingClipUri = uri; relinkClipLauncher.launch(arrayOf("video/*")) },
                        enabled = !exporting,
                        contentPadding = PaddingValues(horizontal = 5.dp, vertical = 0.dp)
                    ) { Text("Relink", color = VideoEditorBlue, fontSize = 10.sp) }
                } else {
                    TextButton(
                        onClick = {
                            val playlistIndex = playableExtraClips.indexOf(uri)
                            if (playlistIndex >= 0) {
                                val projectOffset = playbackSegments.take(playlistIndex + 1).sumOf { it.durationMs }
                                player.seekTo(playlistIndex + 1, range.first)
                                timelinePositionMs = projectOffset
                            }
                        },
                        enabled = !exporting && uri in playableExtraClips,
                        contentPadding = PaddingValues(horizontal = 5.dp, vertical = 0.dp)
                    ) { Text("Preview", color = VideoEditorBlue, fontSize = 10.sp) }
                    TextButton(onClick = { selectedExtraClip = if (selectedExtraClip == index) -1 else index }, enabled = !exporting,
                        contentPadding = PaddingValues(horizontal = 5.dp, vertical = 0.dp)
                    ) { Text(if (selectedExtraClip == index) "Done" else "Edit", color = VideoEditorBlue, fontSize = 10.sp) }
                }
                Text("⠿", color = VideoEditorMuted, fontSize = 18.sp, modifier = Modifier.padding(horizontal = 5.dp))
                TextButton(onClick = {
                    extraClips = extraClips.toMutableList().also { it.removeAt(index) }
                    extraClipRanges = extraClipRanges - uri
                    extraClipDurations = extraClipDurations - uri
                    missingSavedClips = missingSavedClips - uri
                    if (selectedExtraClip == index) selectedExtraClip = -1
                    else if (selectedExtraClip > index) selectedExtraClip -= 1
                }, enabled = !exporting) {
                    Text("Remove", color = Color(0xFFFFA2A2), fontSize = 10.sp)
                }
            }
            if (selectedExtraClip == index && uri !in missingSavedClips) {
                val clipDuration = extraClipDurations[uri] ?: 0L
                if (clipDuration > 250L) {
                    Text("CLIP ${index + 2} IN · ${formatVideoEditorTime(range.first)}", color = VideoEditorMuted, fontSize = 10.sp)
                    Slider(
                        value = range.first.toFloat(),
                        onValueChange = { value ->
                            val start = galleryClampClipTrimStart(value.toLong(), range.second)
                            extraClipRanges = extraClipRanges + (uri to (start to range.second))
                        },
                        valueRange = 0f..(range.second - 250L).coerceAtLeast(0L).toFloat(),
                        enabled = !exporting,
                        colors = SliderDefaults.colors(thumbColor = VideoEditorBlue, activeTrackColor = VideoEditorBlue)
                    )
                    Text("CLIP ${index + 2} OUT · ${formatVideoEditorTime(range.second)}", color = VideoEditorMuted, fontSize = 10.sp)
                    Slider(
                        value = range.second.toFloat(),
                        onValueChange = { value ->
                            val end = galleryClampClipTrimEnd(value.toLong(), range.first, clipDuration)
                            extraClipRanges = extraClipRanges + (uri to (range.first to end))
                        },
                        valueRange = 250f..clipDuration.toFloat(),
                        enabled = !exporting,
                        colors = SliderDefaults.colors(thumbColor = VideoEditorBlue, activeTrackColor = VideoEditorBlue)
                    )
                } else {
                    Text("This clip's duration could not be read, so trim controls are unavailable.", color = VideoEditorMuted, fontSize = 10.sp)
                }
            }
        }
        VideoTrackRow("AUDIO", "Source clip sound", Color(0xFF9BC9A8))
        Row(
            Modifier.fillMaxWidth().padding(top = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(Modifier.weight(1f)) {
                Text("MUSIC TRACK", color = VideoEditorSilver, fontSize = 11.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.sp)
                Text(
                    savedAudioTrack?.let { "Independent audio · starts ${formatVideoEditorTime(it.timelineStartMs)}" } ?: "Add a separate music or audio file",
                    color = VideoEditorMuted, fontSize = 10.sp
                )
            }
            TextButton(onClick = { addAudioLauncher.launch(arrayOf("audio/*")) }, enabled = !exporting) {
                Text(if (savedAudioTrack == null) "Add audio" else "Replace", color = VideoEditorBlue)
            }
            if (savedAudioTrack != null) {
                TextButton(onClick = {
                    audioPlayer.pause()
                    savedAudioTrack = null
                    audioTrackStatus = "Music track removed"
                }, enabled = !exporting) { Text("Remove", color = Color(0xFFFFA2A2)) }
            }
        }
        savedAudioTrack?.let { track ->
            Text("IN  ·  ${formatVideoEditorTime(track.startMs)}", color = VideoEditorMuted, fontSize = 10.sp)
            Slider(
                value = track.startMs.toFloat(),
                onValueChange = { value ->
                    val start = value.toLong().coerceIn(0L, (track.endMs - 1L).coerceAtLeast(0L))
                    savedAudioTrack = track.copy(startMs = start)
                },
                valueRange = 0f..(track.durationMs - 1L).coerceAtLeast(0L).toFloat(),
                enabled = !exporting && track.durationMs > 1L,
                colors = SliderDefaults.colors(thumbColor = VideoEditorBlue, activeTrackColor = VideoEditorBlue)
            )
            Text("OUT  ·  ${formatVideoEditorTime(track.endMs)}", color = VideoEditorMuted, fontSize = 10.sp)
            Slider(
                value = track.endMs.toFloat(),
                onValueChange = { value ->
                    savedAudioTrack = track.copy(endMs = value.toLong().coerceIn(track.startMs + 1L, track.durationMs))
                },
                valueRange = (track.startMs + 1L).toFloat()..track.durationMs.toFloat(),
                enabled = !exporting && track.durationMs > 1L,
                colors = SliderDefaults.colors(thumbColor = VideoEditorBlue, activeTrackColor = VideoEditorBlue)
            )
            Text("TIMELINE START  ·  ${formatVideoEditorTime(track.timelineStartMs)}", color = VideoEditorMuted, fontSize = 10.sp)
            Slider(
                value = track.timelineStartMs.coerceIn(0L, timelineDurationMs.coerceAtLeast(0L)).toFloat(),
                onValueChange = { value ->
                    savedAudioTrack = track.copy(timelineStartMs = value.toLong().coerceIn(0L, timelineDurationMs))
                },
                valueRange = 0f..timelineDurationMs.coerceAtLeast(1L).toFloat(),
                enabled = !exporting && timelineDurationMs > 0L,
                colors = SliderDefaults.colors(thumbColor = VideoEditorBlue, activeTrackColor = VideoEditorBlue)
            )
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("VOLUME", color = VideoEditorMuted, fontSize = 10.sp)
                Slider(
                    modifier = Modifier.weight(1f),
                    value = track.volume.coerceIn(0f, 1f),
                    onValueChange = { value -> savedAudioTrack = track.copy(volume = value) },
                    valueRange = 0f..1f,
                    enabled = !exporting,
                    colors = SliderDefaults.colors(thumbColor = VideoEditorBlue, activeTrackColor = VideoEditorBlue)
                )
                Text("${(track.volume.coerceIn(0f, 1f) * 100).toInt()}%", color = VideoEditorSilver, fontSize = 10.sp)
                TextButton(onClick = { savedAudioTrack = track.copy(muted = !track.muted) }, enabled = !exporting) {
                    Text(if (track.muted) "Muted" else "Mute", color = VideoEditorBlue)
                }
            }
        }
        audioTrackStatus?.let { Text(it, color = VideoEditorMuted, fontSize = 10.sp, modifier = Modifier.padding(top = 4.dp)) }
        Text("Independent music is mixed during export. Crossfades and multiple independent audio tracks are not supported yet.", color = VideoEditorMuted, fontSize = 10.sp, modifier = Modifier.padding(top = 8.dp))
        Spacer(Modifier.height(20.dp))
        if (exporting) {
            LinearProgressIndicator(progress = { exportProgress }, modifier = Modifier.fillMaxWidth(), color = VideoEditorBlue)
            Text("Rendering edited video… ${(exportProgress * 100).toInt()}%", color = VideoEditorMuted, fontSize = 11.sp, modifier = Modifier.padding(top = 8.dp))
        }
        projectStatus?.let {
            Text(it, color = if (projectLoadFailed || missingSavedClips.isNotEmpty()) Color(0xFFFFC078) else Color(0xFF9BC9A8), fontSize = 10.sp, modifier = Modifier.padding(bottom = 6.dp))
        }
        exportMessage?.let {
            Text(it, color = if (it.startsWith("Saved")) Color(0xFF9BC9A8) else Color(0xFFFFA2A2), fontSize = 12.sp, modifier = Modifier.padding(bottom = 10.dp))
        }
        Button(
            onClick = { exportTrim() },
            enabled = !exporting && missingSavedClips.isEmpty() && trimEndMs > trimStartMs && durationMs > 0L,
            modifier = Modifier.fillMaxWidth().height(54.dp),
            shape = RoundedCornerShape(18.dp),
            colors = ButtonDefaults.buttonColors(containerColor = VideoEditorBlue, contentColor = Color(0xFF081018))
        ) {
            if (exporting) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp, color = Color(0xFF081018))
            else Icon(Icons.Rounded.SaveAlt, contentDescription = null)
            Spacer(Modifier.width(9.dp))
            Text(if (exporting) "Exporting…" else "Export edited video", fontWeight = FontWeight.Bold)
        }
        Spacer(Modifier.height(24.dp))
    }
}

@Composable
private fun VideoTrackRow(label: String, description: String, tint: Color) {
    Row(
        Modifier.fillMaxWidth().padding(vertical = 4.dp).background(VideoEditorSurface, RoundedCornerShape(12.dp)).padding(12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(label, color = tint, fontSize = 9.sp, fontWeight = FontWeight.Bold, modifier = Modifier.width(58.dp))
        Box(Modifier.weight(1f).height(24.dp).background(tint.copy(alpha = 0.16f), RoundedCornerShape(6.dp)), contentAlignment = Alignment.CenterStart) {
            Text(description, color = VideoEditorSilver, fontSize = 10.sp, modifier = Modifier.padding(horizontal = 8.dp))
        }
    }
}

private fun formatVideoEditorTime(timeMs: Long): String {
    val totalSeconds = (timeMs.coerceAtLeast(0L) / 1000L)
    return String.format(Locale.US, "%d:%02d", totalSeconds / 60L, totalSeconds % 60L)
}
