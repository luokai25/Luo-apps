package com.luo.apps

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GalleryMediaFiltersTest {
    private val now = 1_800_000_000L

    @Test fun screenshotsMatchAlbumOrFilename() {
        assertTrue(galleryMatchesCategory("SCREENSHOTS", "image.png", "Screenshots", false, false, now, now))
        assertTrue(galleryMatchesCategory("SCREENSHOTS", "Screenshot_01.png", "Pictures", false, false, now, now))
        assertFalse(galleryMatchesCategory("SCREENSHOTS", "image.png", "Camera", false, false, now, now))
    }

    @Test fun downloadsMatchDownloadAlbum() {
        assertTrue(galleryMatchesCategory("DOWNLOADS", "clip.mp4", "Downloads", true, false, now, now))
        assertFalse(galleryMatchesCategory("DOWNLOADS", "clip.mp4", "Camera", true, false, now, now))
    }

    @Test fun recentUsesUnixSecondsAndThirtyDayWindow() {
        assertTrue(galleryMatchesCategory("RECENT", "a.jpg", "Camera", false, false, now - 1L, now))
        assertFalse(galleryMatchesCategory("RECENT", "a.jpg", "Camera", false, false, now - 31L * 24L * 60L * 60L, now))
        assertFalse(galleryMatchesCategory("RECENT", "a.jpg", "Camera", false, false, 0L, now))
    }

    @Test fun standardCategoriesAndAllRemainAvailable() {
        assertTrue(galleryMatchesCategory("PHOTOS", "a.jpg", "Camera", false, false, now, now))
        assertFalse(galleryMatchesCategory("PHOTOS", "a.mp4", "Camera", true, false, now, now))
        assertTrue(galleryMatchesCategory("VIDEOS", "a.mp4", "Camera", true, false, now, now))
        assertTrue(galleryMatchesCategory("FAVOURITES", "a.jpg", "Camera", false, true, now, now))
        assertTrue(galleryMatchesCategory("ALL", "a.jpg", "Camera", false, false, now, now))
    }
    @Test fun screenshotAndDownloadMatchingIsIndependentOfDeviceLocale() {
        val previous = java.util.Locale.getDefault()
        java.util.Locale.setDefault(java.util.Locale("tr", "TR"))
        try {
            assertTrue(galleryMatchesCategory("SCREENSHOTS", "SCREENSHOT_01.png", "Camera", false, false, now, now))
            assertTrue(galleryMatchesCategory("DOWNLOADS", "file.jpg", "DOWNLOADS", false, false, now, now))
        } finally {
            java.util.Locale.setDefault(previous)
        }
    }

    @Test fun recentWindowRemainsSafeForExtremeClockValues() {
        assertFalse(galleryMatchesCategory("RECENT", "a.jpg", "Camera", false, false, 1L, Long.MIN_VALUE))
        assertFalse(galleryMatchesCategory("RECENT", "future.jpg", "Camera", false, false, now + 1L, now))
    }
}
