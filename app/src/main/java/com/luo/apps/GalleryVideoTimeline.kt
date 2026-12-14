package com.luo.apps

import kotlin.math.roundToLong

/** Track roles supported by Luo Gallery's multi-track video project model. */
enum class GalleryTrackKind { VIDEO, AUDIO, OVERLAY, TEXT, CAPTION, EFFECT }

/** Source-relative clip range mapped onto a project-relative timeline. All times are milliseconds. */
data class GalleryTimelineClip(
    val id: String,
    val sourceUri: String,
    val sourceDurationMs: Long,
    val sourceStartMs: Long = 0L,
    val sourceEndMs: Long = sourceDurationMs,
    val timelineStartMs: Long = 0L,
    val speed: Float = 1f,
    val volume: Float = 1f,
    val muted: Boolean = false
) {
    init {
        require(id.isNotBlank())
        require(sourceUri.isNotBlank())
        require(sourceDurationMs > 0L)
        require(sourceStartMs >= 0L && sourceEndMs <= sourceDurationMs && sourceEndMs > sourceStartMs)
        require(timelineStartMs >= 0L)
        require(speed.isFinite() && speed > 0f)
        require(volume.isFinite() && volume in 0f..2f)
    }

    val sourceLengthMs: Long get() = sourceEndMs - sourceStartMs
    val timelineDurationMs: Long get() = (sourceLengthMs / speed).toLong().coerceAtLeast(1L)
    val timelineEndMs: Long get() = timelineStartMs + timelineDurationMs
}

data class GalleryTimelineTrack(
    val id: String,
    val kind: GalleryTrackKind,
    val clips: List<GalleryTimelineClip> = emptyList(),
    val muted: Boolean = false,
    val locked: Boolean = false
) {
    init { require(id.isNotBlank()); require(clips.map { it.id }.distinct().size == clips.size) }
}

data class GalleryVideoProject(
    val id: String,
    val width: Int = 1080,
    val height: Int = 1920,
    val frameRate: Int = 30,
    val tracks: List<GalleryTimelineTrack> = emptyList()
) {
    init {
        require(id.isNotBlank())
        require(width > 0 && height > 0)
        require(frameRate in 1..120)
        require(tracks.map { it.id }.distinct().size == tracks.size)
    }

    val durationMs: Long get() = tracks.flatMap { it.clips }.maxOfOrNull { it.timelineEndMs } ?: 0L
}


/** Keep a clip's leading trim at least [minimumDurationMs] before its current out point. */
internal fun galleryClampClipTrimStart(
    requestedStartMs: Long,
    currentEndMs: Long,
    minimumDurationMs: Long = 250L
): Long {
    require(minimumDurationMs > 0L)
    return requestedStartMs.coerceIn(0L, (currentEndMs - minimumDurationMs).coerceAtLeast(0L))
}

/** Keep a clip's trailing trim at least [minimumDurationMs] after its current in point. */
internal fun galleryClampClipTrimEnd(
    requestedEndMs: Long,
    currentStartMs: Long,
    sourceDurationMs: Long,
    minimumDurationMs: Long = 250L
): Long {
    require(minimumDurationMs > 0L)
    val duration = sourceDurationMs.coerceAtLeast(0L)
    val minimumEnd = (currentStartMs + minimumDurationMs).coerceAtMost(duration)
    return requestedEndMs.coerceIn(minimumEnd, duration)
}

/** Trim the source's leading edge while keeping the clip's timeline end fixed. */
internal fun galleryTrimClipStart(clip: GalleryTimelineClip, newSourceStartMs: Long): GalleryTimelineClip {
    require(newSourceStartMs >= clip.sourceStartMs && newSourceStartMs < clip.sourceEndMs)
    val updatedDuration = ((clip.sourceEndMs - newSourceStartMs) / clip.speed).toLong().coerceAtLeast(1L)
    return clip.copy(sourceStartMs = newSourceStartMs, timelineStartMs = (clip.timelineEndMs - updatedDuration).coerceAtLeast(0L))
}

/** Trim the source's trailing edge while preserving its timeline start. */
internal fun galleryTrimClipEnd(clip: GalleryTimelineClip, newSourceEndMs: Long): GalleryTimelineClip {
    require(newSourceEndMs <= clip.sourceEndMs && newSourceEndMs > clip.sourceStartMs)
    return clip.copy(sourceEndMs = newSourceEndMs)
}

/** Split at a project-time position; returns null when the playhead is outside the clip. */
internal fun gallerySplitClipAt(clip: GalleryTimelineClip, timelinePositionMs: Long): Pair<GalleryTimelineClip, GalleryTimelineClip>? {
    if (timelinePositionMs <= clip.timelineStartMs || timelinePositionMs >= clip.timelineEndMs) return null
    val elapsedTimelineMs = timelinePositionMs - clip.timelineStartMs
    val sourceSplit = (clip.sourceStartMs + elapsedTimelineMs.toFloat() * clip.speed).roundToLong()
        .coerceIn(clip.sourceStartMs + 1L, clip.sourceEndMs - 1L)
    val left = clip.copy(id = "${clip.id}-a", sourceEndMs = sourceSplit)
    // Derive the second segment's start from the first segment's rounded duration.
    // This prevents a 1 ms gap/overlap when playback speed is fractional.
    val right = clip.copy(id = "${clip.id}-b", sourceStartMs = sourceSplit, timelineStartMs = left.timelineEndMs)
    return left to right
}

internal fun galleryMoveClip(clip: GalleryTimelineClip, newTimelineStartMs: Long): GalleryTimelineClip =
    clip.copy(timelineStartMs = newTimelineStartMs.coerceAtLeast(0L))
