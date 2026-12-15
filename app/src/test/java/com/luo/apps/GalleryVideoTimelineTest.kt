package com.luo.apps

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertNotNull
import org.junit.Test

class GalleryVideoTimelineTest {
    private fun clip(speed: Float = 1f) = GalleryTimelineClip(
        id = "clip-1", sourceUri = "content://media/1", sourceDurationMs = 20_000L,
        sourceStartMs = 2_000L, sourceEndMs = 12_000L, timelineStartMs = 5_000L, speed = speed
    )

    @Test fun timelineDurationRespectsPlaybackSpeed() {
        assertEquals(10_000L, clip().timelineDurationMs)
        assertEquals(5_000L, clip(speed = 2f).timelineDurationMs)
    }

    @Test fun trimStartKeepsTimelineEndFixed() {
        val original = clip()
        val trimmed = galleryTrimClipStart(original, 4_000L)
        assertEquals(7_000L, trimmed.timelineStartMs)
        assertEquals(original.timelineEndMs, trimmed.timelineEndMs)
    }

    @Test fun trimStartKeepsTimelineEndFixedAtFractionalSpeed() {
        val original = clip(speed = 1.333333f)
        val trimmed = galleryTrimClipStart(original, 4_000L)
        assertEquals(original.timelineEndMs, trimmed.timelineEndMs)
    }

    @Test fun trimEndKeepsTimelineStartFixed() {
        val original = clip()
        val trimmed = galleryTrimClipEnd(original, 9_000L)
        assertEquals(original.timelineStartMs, trimmed.timelineStartMs)
        assertEquals(7_000L, trimmed.timelineDurationMs)
    }

    @Test fun splitProducesAdjacentSourceAndTimelineSegments() {
        val parts = gallerySplitClipAt(clip(), 9_000L)
        assertNotNull(parts)
        val (left, right) = parts!!
        assertEquals(6_000L, left.sourceEndMs)
        assertEquals(6_000L, right.sourceStartMs)
        assertEquals(left.timelineEndMs, right.timelineStartMs)
        assertEquals("clip-1-a", left.id)
        assertEquals("clip-1-b", right.id)
    }

    @Test fun splitAtFractionalSpeedHasNoTimelineGapOrOverlap() {
        val original = clip(speed = 1.333333f)
        val parts = gallerySplitClipAt(original, original.timelineStartMs + 1_000L)
        assertNotNull(parts)
        val (left, right) = parts!!
        assertEquals(left.sourceEndMs, right.sourceStartMs)
        assertEquals(left.timelineEndMs, right.timelineStartMs)
    }

    @Test fun splitOutsideClipReturnsNull() {
        assertNull(gallerySplitClipAt(clip(), 5_000L))
        assertNull(gallerySplitClipAt(clip(), 15_000L))
    }

    @Test fun projectDurationUsesLatestTrackEnd() {
        val video = GalleryTimelineTrack("video-1", GalleryTrackKind.VIDEO, listOf(clip()))
        val audioClip = clip().copy(id = "audio-1", timelineStartMs = 20_000L)
        val audio = GalleryTimelineTrack("audio-1", GalleryTrackKind.AUDIO, listOf(audioClip))
        assertEquals(30_000L, GalleryVideoProject("project-1", tracks = listOf(video, audio)).durationMs)
    }


    @Test fun clipTrimStartNeverCrossesMinimumDuration() {
        assertEquals(7_750L, galleryClampClipTrimStart(9_000L, 8_000L))
        assertEquals(0L, galleryClampClipTrimStart(-100L, 8_000L))
        assertEquals(3_000L, galleryClampClipTrimStart(3_000L, 8_000L))
    }

    @Test fun clipTrimEndNeverCrossesMinimumDurationOrSourceEnd() {
        assertEquals(4_250L, galleryClampClipTrimEnd(3_000L, 4_000L, 9_000L))
        assertEquals(9_000L, galleryClampClipTrimEnd(12_000L, 4_000L, 9_000L))
        assertEquals(9_000L, galleryClampClipTrimEnd(1_000L, 9_500L, 9_000L))
    }

    @Test fun clipTrimBoundsCanUseCustomMinimumDuration() {
        assertEquals(6_000L, galleryClampClipTrimStart(8_000L, 7_000L, 1_000L))
        assertEquals(5_000L, galleryClampClipTrimEnd(4_000L, 3_000L, 10_000L, 2_000L))
    }


    @Test fun videoProjectStoreRoundTripsPrimaryAndOrderedClipRanges() {
        val project = GalleryVideoProjectDraft(
            sourceUri = "content://media/video/1", sourceDurationMs = 20_000L,
            sourceStartMs = 1_000L, sourceEndMs = 18_000L,
            clips = listOf(
                GallerySavedClip("content://media/video/2", 12_000L, 2_000L, 10_000L),
                GallerySavedClip("content://media/video/3", 8_000L, 500L, 7_500L)
            ), updatedAtEpochMs = 123_456L
        )
        assertEquals(project, GalleryVideoProjectStore.decode(GalleryVideoProjectStore.encode(project)))
    }


    @Test fun videoProjectStorePersistsToDiskAndLoadsSnapshot() {
        val source = "content://media/video/disk-round-trip"
        val project = GalleryVideoProjectDraft(
            source, 20_000L, 1_000L, 18_000L,
            listOf(GallerySavedClip("content://media/video/extra", 12_000L, 2_000L, 10_000L)),
            updatedAtEpochMs = 123_456L
        )
        val directory = java.nio.file.Files.createTempDirectory("luo-gallery-project").toFile()
        try {
            GalleryVideoProjectStore.save(directory, project)
            assertEquals(project, GalleryVideoProjectStore.load(directory, source))
        } finally {
            directory.deleteRecursively()
        }
    }

    @Test fun videoProjectStoreRecoversPreviousSnapshotWhenCurrentIsCorrupt() {
        val source = "content://media/video/backup-recovery"
        val first = GalleryVideoProjectDraft(source, 20_000L, 1_000L, 18_000L, emptyList(), updatedAtEpochMs = 1L)
        val second = first.copy(sourceStartMs = 2_000L, updatedAtEpochMs = 2L)
        val directory = java.nio.file.Files.createTempDirectory("luo-gallery-backup").toFile()
        try {
            GalleryVideoProjectStore.save(directory, first)
            GalleryVideoProjectStore.save(directory, second)
            val current = directory.listFiles()?.firstOrNull { it.name.endsWith(".lgp") }
                ?: throw AssertionError("Current project snapshot was not created")
            current.writeText("{corrupt snapshot")
            assertEquals(first, GalleryVideoProjectStore.load(directory, source))
            val backup = directory.listFiles()?.firstOrNull { it.name.endsWith(".bak") }
                ?: throw AssertionError("Recovery backup was not retained")
            backup.writeText("{corrupt backup")
            assertEquals(first, GalleryVideoProjectStore.load(directory, source))
        } finally {
            directory.deleteRecursively()
        }
    }


    @Test fun videoProjectLibrarySupportsRenameDuplicateAndDelete() {
        val source = "content://media/video/library"
        val original = GalleryVideoProjectDraft(source, 20_000L, 0L, 20_000L, emptyList(), updatedAtEpochMs = 10L)
        val directory = java.nio.file.Files.createTempDirectory("luo-gallery-library").toFile()
        try {
            GalleryVideoProjectStore.save(directory, original)
            assertEquals(1, GalleryVideoProjectStore.listProjects(directory).size)
            val renamed = GalleryVideoProjectStore.rename(directory, original.projectId, "  Launch Cut  ")
            assertEquals("Launch Cut", renamed.projectName)
            val duplicate = GalleryVideoProjectStore.duplicate(directory, original.projectId)
            assertNotNull(duplicate)
            assertEquals(original.sourceUri, duplicate.sourceUri)
            assertEquals("Copy of Launch Cut", duplicate.projectName)
            assertEquals(2, GalleryVideoProjectStore.listProjects(directory).size)
            assertEquals(true, GalleryVideoProjectStore.delete(directory, duplicate.projectId))
            assertEquals(listOf(original.projectId), GalleryVideoProjectStore.listProjects(directory).map { it.projectId })
        } finally { directory.deleteRecursively() }
    }





    @Test fun videoProjectLibraryFindsBackupWhenPrimarySnapshotIsMissing() {
        val project = GalleryVideoProjectDraft(
            sourceUri = "content://media/video/backup-only", sourceDurationMs = 20_000L,
            sourceStartMs = 0L, sourceEndMs = 20_000L, clips = emptyList(), updatedAtEpochMs = 1L
        )
        val directory = java.nio.file.Files.createTempDirectory("luo-gallery-backup-only").toFile()
        try {
            GalleryVideoProjectStore.save(directory, project)
            GalleryVideoProjectStore.save(directory, project.copy(sourceStartMs = 1_000L, updatedAtEpochMs = 2L))
            val current = directory.listFiles()?.firstOrNull { it.name.endsWith(".lgp") }
                ?: throw AssertionError("Primary snapshot missing")
            assertEquals(true, current.delete())
            assertEquals(listOf(project.projectId), GalleryVideoProjectStore.listProjects(directory).map { it.projectId })
            assertEquals(0L, GalleryVideoProjectStore.load(directory, project.sourceUri, project.projectId)?.sourceStartMs)
        } finally { directory.deleteRecursively() }
    }

    @Test fun videoProjectLibraryRelinksPrimarySourceWithoutLosingEdits() {
        val original = GalleryVideoProjectDraft(
            sourceUri = "content://media/video/missing", sourceDurationMs = 20_000L,
            sourceStartMs = 2_000L, sourceEndMs = 18_000L,
            clips = listOf(GallerySavedClip("content://media/video/extra", 10_000L, 1_000L, 9_000L)),
            updatedAtEpochMs = 10L
        )
        val directory = java.nio.file.Files.createTempDirectory("luo-gallery-primary-relink").toFile()
        try {
            GalleryVideoProjectStore.save(directory, original)
            val relinked = GalleryVideoProjectStore.relinkSource(directory, original.projectId, "content://media/video/replacement", 20_000L)
            assertEquals(original.projectId, relinked.projectId)
            assertEquals("content://media/video/replacement", relinked.sourceUri)
            assertEquals(original.sourceStartMs, relinked.sourceStartMs)
            assertEquals(original.sourceEndMs, relinked.sourceEndMs)
            assertEquals(original.clips, relinked.clips)
        } finally { directory.deleteRecursively() }
    }

    @Test fun videoProjectStoreReadsLegacyVersionOneSnapshots() {
        val source = "content://media/video/legacy"
        val legacy = """{"format":"LuoGalleryVideoProject","version":1,"sourceUri":"$source","sourceDurationMs":20000,"sourceStartMs":0,"sourceEndMs":20000,"updatedAtEpochMs":10,"clips":[]}""".toByteArray()
        val decoded = GalleryVideoProjectStore.decode(legacy)
        assertEquals(source, decoded.sourceUri)
        assertEquals("Video project", decoded.projectName)
        assertEquals(true, decoded.projectId.startsWith("legacy-"))
    }

    @Test fun videoProjectStoreRejectsInvalidClipRange() {
        val invalid = GalleryVideoProjectDraft(
            "content://media/video/1", 20_000L, 0L, 20_000L,
            listOf(GallerySavedClip("content://media/video/2", 10_000L, 10_000L, 10_000L))
        )
        try {
            GalleryVideoProjectStore.encode(invalid)
            throw AssertionError("Invalid clip range should be rejected")
        } catch (_: java.io.IOException) { }
    }

    @Test fun videoProjectStoreRejectsUnknownVersionAndOversizedInput() {
        val unknown = "{\"format\":\"LuoGalleryVideoProject\",\"version\":99}".toByteArray()
        try {
            GalleryVideoProjectStore.decode(unknown)
            throw AssertionError("Unknown version should be rejected")
        } catch (_: java.io.IOException) { }
        try {
            GalleryVideoProjectStore.decode(ByteArray(GalleryVideoProjectStore.MAX_PROJECT_BYTES + 1))
            throw AssertionError("Oversized project should be rejected")
        } catch (_: java.io.IOException) { }
    }

    @Test fun sequenceMoveReordersOnlyTheSelectedItem() {
        assertEquals(listOf("b", "c", "a", "d"), galleryMoveClipInSequence(listOf("a", "b", "c", "d"), 0, 2))
        assertEquals(listOf("a", "c", "d", "b"), galleryMoveClipInSequence(listOf("a", "b", "c", "d"), 1, 3))
    }

    @Test fun sequenceMoveKeepsInputUnchangedAndIgnoresInvalidIndices() {
        val original = listOf("a", "b", "c")
        assertEquals(listOf("a", "c", "b"), galleryMoveClipInSequence(original, 1, 2))
        assertEquals(listOf("a", "b", "c"), original)
        assertEquals(original, galleryMoveClipInSequence(original, -1, 2))
        assertEquals(original, galleryMoveClipInSequence(original, 1, 3))
    }

    @Test fun timelineSnapChoosesNearestAnchorOnlyWithinThreshold() {
        assertEquals(1_000L, gallerySnapTimelinePosition(1_090L, listOf(1_000L, 1_250L), 100L))
        assertEquals(1_090L, gallerySnapTimelinePosition(1_090L, listOf(1_000L, 1_250L), 80L))
        assertEquals(1_090L, gallerySnapTimelinePosition(1_090L, emptyList()))
    }

    @Test fun movingTimelineClipPreservesSourceRangeAndSnapsItsStart() {
        val original = clip()
        val track = GalleryTimelineTrack("video-track", GalleryTrackKind.VIDEO, listOf(original))
        val moved = galleryMoveTimelineClip(track, original.id, 9_090L, listOf(9_000L), 100L)
        assertEquals(9_000L, moved.clips.single().timelineStartMs)
        assertEquals(original.sourceStartMs, moved.clips.single().sourceStartMs)
        assertEquals(original.sourceEndMs, moved.clips.single().sourceEndMs)
    }

    @Test fun lockedTimelineTrackDoesNotMoveOrRemoveClips() {
        val original = clip()
        val track = GalleryTimelineTrack("locked-track", GalleryTrackKind.VIDEO, listOf(original), locked = true)
        assertEquals(track, galleryMoveTimelineClip(track, original.id, 12_000L))
        assertEquals(track, galleryRemoveTimelineClip(track, original.id))
        assertNull(gallerySplitTimelineClip(track, original.id, 8_000L))
    }

    @Test fun splittingTimelineTrackReplacesClipWithAdjacentUniqueSegments() {
        val original = clip()
        val collision = original.copy(id = "clip-1-a", timelineStartMs = 30_000L)
        val track = GalleryTimelineTrack("video-track", GalleryTrackKind.VIDEO, listOf(original, collision))
        val split = gallerySplitTimelineClip(track, original.id, 9_000L)!!
        assertEquals(listOf("clip-1-a-2", "clip-1-b", "clip-1-a"), split.clips.map { it.id })
        assertEquals(split.clips[0].timelineEndMs, split.clips[1].timelineStartMs)
        assertEquals(3, split.clips.map { it.id }.distinct().size)
    }

    @Test fun removingTimelineClipLeavesOtherClipsInOrder() {
        val first = clip()
        val second = first.copy(id = "clip-2", timelineStartMs = 20_000L)
        val track = GalleryTimelineTrack("video-track", GalleryTrackKind.VIDEO, listOf(first, second))
        assertEquals(listOf(second), galleryRemoveTimelineClip(track, first.id).clips)
        assertEquals(track, galleryRemoveTimelineClip(track, "missing"))
    }


    @Test fun timelineScrubMapsAcrossTrimmedPlaylistSegments() {
        val segments = listOf(GalleryPlaybackSegment(2_000L, 8_000L), GalleryPlaybackSegment(1_500L, 5_500L))
        assertEquals(0L, galleryTimelinePositionForPlayer(segments, 0, 2_000L))
        assertEquals(4_000L, galleryTimelinePositionForPlayer(segments, 0, 6_000L))
        assertEquals(7_000L, galleryTimelinePositionForPlayer(segments, 1, 2_500L))
        assertEquals(10_000L, galleryTimelinePositionForPlayer(segments, 1, 9_000L))
    }

    @Test fun timelineSeekMapsToCorrectSourceAndClampsAtEnds() {
        val segments = listOf(GalleryPlaybackSegment(2_000L, 8_000L), GalleryPlaybackSegment(1_500L, 5_500L))
        assertEquals(0 to 2_000L, galleryTimelineSeekTarget(segments, -500L))
        assertEquals(0 to 6_000L, galleryTimelineSeekTarget(segments, 4_000L))
        assertEquals(1 to 1_500L, galleryTimelineSeekTarget(segments, 6_000L))
        assertEquals(1 to 5_500L, galleryTimelineSeekTarget(segments, 99_000L))
        assertNull(galleryTimelineSeekTarget(emptyList(), 500L))
    }

}
