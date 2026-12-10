package com.luo.apps

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class GalleryOriginAnalyzerTest {
    @Test fun identifiesSnapchatFromMediaStoreOwnerAttribution() {
        val result = GalleryOriginAnalyzer.analyze(GalleryOriginSignals(ownerPackage = "com.snapchat.android"))
        assertEquals("Saved by Snapchat", result.label)
        assertEquals("App attribution", result.confidence)
    }

    @Test fun identifiesInstagramFromMediaStoreOwnerAttribution() {
        val result = GalleryOriginAnalyzer.analyze(GalleryOriginSignals(ownerPackage = "com.instagram.android"))
        assertEquals("Saved by Instagram", result.label)
    }

    @Test fun marksAiMetadataAsAClueNotProof() {
        val result = GalleryOriginAnalyzer.analyze(GalleryOriginSignals(exifSoftware = "Stable Diffusion"))
        assertEquals("AI-related metadata detected", result.label)
        assertTrue(result.explanation.contains("not a verified"))
    }

    @Test fun aiMetadataAndSocialAppAttributionAreReportedSeparately() {
        val result = GalleryOriginAnalyzer.analyze(GalleryOriginSignals(ownerPackage = "com.instagram.android", exifSoftware = "Adobe Firefly"))
        assertEquals("AI-related metadata detected", result.label)
        assertEquals("Instagram", result.savingApp)
        assertEquals("Instagram (Android media attribution)", result.socialPlatformHint)
        assertEquals("adobe firefly", result.aiGenerationHint)
        assertTrue(result.evidence.any { it.contains("Adobe Firefly") })
    }

    @Test fun identifiesScreenshotFolderAsHint() {
        val result = GalleryOriginAnalyzer.analyze(GalleryOriginSignals(relativePath = "Pictures/Screenshots/"))
        assertEquals("Screenshot or screen capture", result.label)
    }

    @Test fun doesNotGuessWhenMetadataIsMissing() {
        val result = GalleryOriginAnalyzer.analyze(GalleryOriginSignals(fileName = "IMG_20261210.jpg", mimeType = "image/jpeg"))
        assertEquals("Unknown source", result.label)
        assertEquals("No reliable signal", result.confidence)
    }
}
