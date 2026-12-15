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


/** A source-time window in the editor's sequential preview playlist. */
data class GalleryPlaybackSegment(val sourceStartMs: Long, val sourceEndMs: Long) {
    init { require(sourceStartMs >= 0L && sourceEndMs >= sourceStartMs) }
    val durationMs: Long get() = sourceEndMs - sourceStartMs
}

/** Convert an absolute source position in the active playlist item to project timeline time. */
internal fun galleryTimelinePositionForPlayer(
    segments: List<GalleryPlaybackSegment>, currentIndex: Int, sourcePositionMs: Long
): Long {
    if (segments.isEmpty() || currentIndex !in segments.indices) return 0L
    val offset = segments.take(currentIndex).sumOf { it.durationMs }
    val active = segments[currentIndex]
    val within = (sourcePositionMs - active.sourceStartMs).coerceIn(0L, active.durationMs)
    return offset + within
}

/** Convert project timeline time to an ExoPlayer playlist index and absolute source position. */
internal fun galleryTimelineSeekTarget(
    segments: List<GalleryPlaybackSegment>, requestedTimelineMs: Long
): Pair<Int, Long>? {
    if (segments.isEmpty()) return null
    val total = segments.sumOf { it.durationMs }
    val requested = requestedTimelineMs.coerceIn(0L, total)
    var offset = 0L
    segments.forEachIndexed { index, segment ->
        val end = offset + segment.durationMs
        if (requested < end || (index == segments.lastIndex && requested <= end)) {
            return index to (segment.sourceStartMs + (requested - offset).coerceIn(0L, segment.durationMs))
        }
        offset = end
    }
    val lastIndex = segments.lastIndex
    return lastIndex to segments.last().sourceEndMs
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


/** Move an item to another position while preserving the relative order of all other items. */
internal fun <T> galleryMoveClipInSequence(items: List<T>, fromIndex: Int, toIndex: Int): List<T> {
    if (fromIndex !in items.indices || toIndex !in items.indices || fromIndex == toIndex) return items
    return items.toMutableList().also { moved ->
        val item = moved.removeAt(fromIndex)
        moved.add(toIndex, item)
    }
}

/** Snap a requested timeline position to the nearest anchor within [thresholdMs]. */
internal fun gallerySnapTimelinePosition(
    requestedMs: Long,
    anchorsMs: Collection<Long>,
    thresholdMs: Long = 120L
): Long {
    require(requestedMs >= 0L)
    require(thresholdMs >= 0L)
    require(anchorsMs.all { it >= 0L })
    val nearest = anchorsMs.minByOrNull { kotlin.math.abs(it - requestedMs) } ?: return requestedMs
    return if (kotlin.math.abs(nearest - requestedMs) <= thresholdMs) nearest else requestedMs
}

/** Move one clip without changing its source range; locked tracks remain unchanged. */
internal fun galleryMoveTimelineClip(
    track: GalleryTimelineTrack,
    clipId: String,
    requestedStartMs: Long,
    snapAnchorsMs: Collection<Long> = emptyList(),
    snapThresholdMs: Long = 120L
): GalleryTimelineTrack {
    if (track.locked) return track
    val index = track.clips.indexOfFirst { it.id == clipId }
    if (index < 0) return track
    val moved = track.clips[index].copy(
        timelineStartMs = gallerySnapTimelinePosition(requestedStartMs.coerceAtLeast(0L), snapAnchorsMs, snapThresholdMs)
    )
    return track.copy(clips = track.clips.toMutableList().also { it[index] = moved })
}

/** Remove a clip by stable ID. Missing IDs and locked tracks are harmless no-ops. */
internal fun galleryRemoveTimelineClip(track: GalleryTimelineTrack, clipId: String): GalleryTimelineTrack {
    if (track.locked || track.clips.none { it.id == clipId }) return track
    return track.copy(clips = track.clips.filterNot { it.id == clipId })
}

/** Split a clip in-place in its track, preserving adjacency and avoiding generated-ID collisions. */
internal fun gallerySplitTimelineClip(
    track: GalleryTimelineTrack,
    clipId: String,
    playheadMs: Long
): GalleryTimelineTrack? {
    if (track.locked) return null
    val index = track.clips.indexOfFirst { it.id == clipId }
    if (index < 0) return null
    val original = track.clips[index]
    val parts = gallerySplitClipAt(original, playheadMs) ?: return null
    val existingIds = track.clips.mapTo(mutableSetOf()) { it.id }.apply { remove(original.id) }
    fun uniqueId(base: String): String {
        if (base !in existingIds) return base
        var suffix = 2
        while ("$base-$suffix" in existingIds) suffix++
        return "$base-$suffix"
    }
    val left = parts.first.copy(id = uniqueId("${original.id}-a"))
    existingIds += left.id
    val right = parts.second.copy(id = uniqueId("${original.id}-b"))
    val updated = track.clips.toMutableList().also {
        it.removeAt(index)
        it.add(index, left)
        it.add(index + 1, right)
    }
    return track.copy(clips = updated)
}
