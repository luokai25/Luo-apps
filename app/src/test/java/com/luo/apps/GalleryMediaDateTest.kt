package com.luo.apps

import org.junit.Assert.assertEquals
import org.junit.Test

class GalleryMediaDateTest {
    @Test fun prefersOriginalCaptureTimeOverImportTime() {
        assertEquals(1_700_000_000L, galleryPreferredTimestampSeconds(1_700_000_000_000L, 1_710_000_000L, 1_715_000_000L))
    }

    @Test fun fallsBackToMostRecentAvailableFileTimestamp() {
        assertEquals(1_715_000_000L, galleryPreferredTimestampSeconds(null, 1_710_000_000L, 1_715_000_000L))
    }

    @Test fun ignoresInvalidCaptureTimesAndNeverReturnsNegativeFallback() {
        assertEquals(0L, galleryPreferredTimestampSeconds(0L, -2L, -1L))
    }
}
