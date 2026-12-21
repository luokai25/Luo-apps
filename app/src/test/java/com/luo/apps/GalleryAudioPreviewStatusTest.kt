package com.luo.apps

import androidx.media3.common.Player
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class GalleryAudioPreviewStatusTest {
    @Test fun bufferingRemainsLoading() {
        assertEquals("Loading music preview…", galleryAudioPreviewStatus(Player.STATE_BUFFERING, false))
    }

    @Test fun readyStateReflectsActualPlayback() {
        assertEquals("Music preview ready", galleryAudioPreviewStatus(Player.STATE_READY, false))
        assertEquals("Music preview playing", galleryAudioPreviewStatus(Player.STATE_READY, true))
    }

    @Test fun endedStateReportsCompletion() {
        assertEquals("Music preview finished", galleryAudioPreviewStatus(Player.STATE_ENDED, false))
    }

    @Test fun idleAndUnknownStatesDoNotOverwriteTheCurrentStatus() {
        assertNull(galleryAudioPreviewStatus(Player.STATE_IDLE, false))
        assertNull(galleryAudioPreviewStatus(-1, false))
    }
}
