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
    @Test fun gpsClustersUseApproximateLocalCoordinates() {
        assertEquals("30.04, 31.24", galleryGpsClusterKey(30.0444, 31.2357))
        assertEquals("-33.87, 151.21", galleryGpsClusterKey(-33.8688, 151.2093))
    }
    @Test fun invalidGpsCoordinatesAreRejected() {
        var rejected = false
        try { galleryGpsClusterKey(91.0, 0.0) } catch (_: IllegalArgumentException) { rejected = true }
        assertTrue(rejected)
    }
    @Test fun confidenceLanguageIsConservative() {
        assertEquals("High signal", galleryConfidence(90))
        assertEquals("Medium signal", galleryConfidence(65))
        assertEquals("Low signal", galleryConfidence(20))
    }
    @Test fun eventLabelsAreTrimmedAndWhitespaceNormalized() {
        assertEquals("Family trip", normalizeGalleryEventLabel("  Family   trip  "))
        assertEquals(64, normalizeGalleryEventLabel("A".repeat(90)).length)
    }
}
