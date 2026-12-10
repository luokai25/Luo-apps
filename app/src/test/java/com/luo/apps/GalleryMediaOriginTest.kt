package com.luo.apps

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class GalleryMediaOriginCoverageTest {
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

    @Test fun savingAppAndAiGenerationSignalRemainIndependent() {
        val result = GalleryOriginAnalyzer.analyze(GalleryOriginSignals(ownerPackage = "com.instagram.android", exifSoftware = "Adobe Firefly"))
        assertEquals("AI-related metadata detected", result.label)
        assertEquals("Instagram", result.savingApp)
        assertEquals("Instagram (Android media attribution)", result.socialPlatformHint)
        assertEquals("adobe firefly", result.aiGenerationHint)
        assertTrue(result.evidence.any { it.contains("Adobe Firefly") })
    }

    @Test fun cameraAppIsNotConfusedWithSocialOrAiOrigin() {
        val result = GalleryOriginAnalyzer.analyze(GalleryOriginSignals(ownerPackage = "com.google.android.GoogleCamera"))
        assertEquals("Google Camera", result.savingApp)
        assertEquals("Google Camera", result.cameraAppHint)
        assertEquals(null, result.socialPlatformHint)
        assertEquals(null, result.aiGenerationHint)
    }

    @Test fun identifiesScreenshotFolderAsHint() {
        val result = GalleryOriginAnalyzer.analyze(GalleryOriginSignals(relativePath = "Pictures/Screenshots/"))
        assertEquals("Screenshot or screen capture", result.label)
    }

    @Test fun recognizesMoreSocialAndEditingAppsFromAndroidAttribution() {
        assertEquals("Saved by TikTok", GalleryOriginAnalyzer.analyze(GalleryOriginSignals(ownerPackage = "com.zhiliaoapp.musically")).label)
        assertEquals("Saved by Telegram", GalleryOriginAnalyzer.analyze(GalleryOriginSignals(ownerPackage = "org.telegram.messenger")).label)
        assertEquals("Saved by CapCut", GalleryOriginAnalyzer.analyze(GalleryOriginSignals(ownerPackage = "com.lemon.lvoverseas")).label)
        assertEquals("Saved by Google Camera", GalleryOriginAnalyzer.analyze(GalleryOriginSignals(ownerPackage = "com.google.android.GoogleCamera")).label)
        assertEquals("Google Camera", GalleryOriginAnalyzer.appDisplayName("COM.GOOGLE.ANDROID.GOOGLECAMERA"))
    }

    @Test fun recognizesNewAiToolMarkersAsUnverifiedMetadataClues() {
        val result = GalleryOriginAnalyzer.analyze(GalleryOriginSignals(exifSoftware = "Flux.1 / Recraft"))
        assertEquals("AI-related metadata detected", result.label)
        assertEquals("Metadata clue", result.confidence)
        assertTrue(result.explanation.contains("not a verified"))
    }

    @Test fun doesNotGuessWhenMetadataIsMissing() {
        val result = GalleryOriginAnalyzer.analyze(GalleryOriginSignals(fileName = "IMG_20261210.jpg", mimeType = "image/jpeg"))
        assertEquals("Unknown source", result.label)
        assertEquals("No reliable signal", result.confidence)
    }
}
