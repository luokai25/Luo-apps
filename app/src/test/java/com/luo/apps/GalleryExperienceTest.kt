package com.luo.apps

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId

class GalleryExperienceTest {
    @Test fun timelineSupportsYearMonthAndDayZoom() {
        val zone = ZoneId.of("UTC")
        val timestamp = LocalDate.of(2024, 5, 19).atStartOfDay(zone).toEpochSecond()
        assertEquals("2024", galleryTimelineBucket(timestamp, 0, zone))
        assertEquals("May 2024", galleryTimelineBucket(timestamp, 1, zone))
        assertEquals("19 May 2024", galleryTimelineBucket(timestamp, 2, zone))
    }
    @Test fun contentClassificationUsesExplicitMetadataOnly() {
        assertTrue("Screenshot" in galleryContentClues("Screenshot_1.png", "Camera", "image/png"))
        assertTrue("Document" in galleryContentClues("scan_01.tiff", "Scans", "image/tiff"))
        assertTrue("Meme clue" in galleryContentClues("funny-reaction.jpg", "Downloads", "image/jpeg"))
        assertTrue(galleryContentClues("IMG_1001.jpg", "Camera", "image/jpeg").isEmpty())
    }
    @Test fun confidenceLanguageIsConservative() {
        assertEquals("High signal", galleryConfidence(90))
        assertEquals("Medium signal", galleryConfidence(65))
        assertEquals("Low signal", galleryConfidence(20))
    }
}
