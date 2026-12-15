package com.luo.apps

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test
import java.io.IOException

class GalleryVideoProjectStoreTest {
    private fun draft(audioTrack: GallerySavedAudioTrack? = null) = GalleryVideoProjectDraft(
        sourceUri = "content://media/video/1",
        sourceDurationMs = 20_000L,
        sourceStartMs = 1_000L,
        sourceEndMs = 18_000L,
        clips = listOf(GallerySavedClip("content://media/video/2", 12_000L, 2_000L, 10_000L)),
        audioTrack = audioTrack,
        projectId = "project-test",
        projectName = "Test project"
    )

    @Test
    fun audioTrackRoundTripsAllIndependentEditSettings() {
        val audio = GallerySavedAudioTrack(
            uri = "content://media/audio/7",
            durationMs = 90_000L,
            startMs = 4_000L,
            endMs = 42_000L,
            timelineStartMs = 2_500L,
            volume = 0.65f,
            muted = true
        )

        val restored = GalleryVideoProjectStore.decode(GalleryVideoProjectStore.encode(draft(audio)))

        assertEquals(audio, restored.audioTrack)
        assertEquals("project-test", restored.projectId)
        assertEquals("Test project", restored.projectName)
    }

    @Test
    fun projectsWithoutAudioRemainValid() {
        val restored = GalleryVideoProjectStore.decode(GalleryVideoProjectStore.encode(draft()))
        assertNull(restored.audioTrack)
    }

    @Test
    fun versionTwoProjectsMigrateWithoutInventingAnAudioTrack() {
        val legacy = String(GalleryVideoProjectStore.encode(draft()), Charsets.UTF_8)
            .replace("\"version\":3", "\"version\":2")
            .replace(",\"audioTrack\":null", "")

        val restored = GalleryVideoProjectStore.decode(legacy.toByteArray(Charsets.UTF_8))

        assertNull(restored.audioTrack)
        assertEquals("project-test", restored.projectId)
    }

    @Test
    fun invalidAudioVolumeIsRejected() {
        val invalid = draft(GallerySavedAudioTrack(
            uri = "content://media/audio/7",
            durationMs = 90_000L,
            startMs = 0L,
            endMs = 40_000L,
            volume = 2.1f
        ))

        assertThrows(IOException::class.java) { GalleryVideoProjectStore.encode(invalid) }
    }
}
