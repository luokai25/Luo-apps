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

    @Test fun detectsAiToolMarkersInsideExtendedXmpMetadata() {
        val result = GalleryOriginAnalyzer.analyze(GalleryOriginSignals(embeddedMetadataText = "<xmp:CreatorTool>ComfyUI / Stable Diffusion XL</xmp:CreatorTool>"))
        assertEquals("AI-related metadata detected", result.label)
        assertTrue(result.aiGenerationHint.orEmpty().contains("comfyui"))
    }

    @Test fun detectsContentCredentialsWithoutCallingThemProofOfAiGeneration() {
        val result = GalleryOriginAnalyzer.analyze(GalleryOriginSignals(embeddedMetadataText = "c2pa manifest: content credentials"))
        assertEquals("C2PA / Content Credentials metadata detected; inspect the credential for creator and edit history", result.contentCredentialsHint)
        assertEquals("Unknown source", result.label)
    }

    @Test fun recognizesIptcAlgorithmicMediaDeclarationSeparately() {
        val result = GalleryOriginAnalyzer.analyze(GalleryOriginSignals(embeddedMetadataText = "Iptc4xmpExt:DigitalSourceType=trainedAlgorithmicMedia"))
        assertTrue(result.contentCredentialsHint.orEmpty().contains("algorithmic media"))
    }

    @Test fun recognizesAdditionalSocialAppsFromMediaStoreAttribution() {
        assertEquals("Saved by Threads", GalleryOriginAnalyzer.analyze(GalleryOriginSignals(ownerPackage = "com.instagram.barcelona")).label)
        assertEquals("Saved by BeReal", GalleryOriginAnalyzer.analyze(GalleryOriginSignals(ownerPackage = "com.bereal.ft")).label)
        assertEquals("Saved by Reddit", GalleryOriginAnalyzer.analyze(GalleryOriginSignals(ownerPackage = "com.reddit.frontpage")).label)
        assertEquals("Saved by Signal", GalleryOriginAnalyzer.analyze(GalleryOriginSignals(ownerPackage = "org.thoughtcrime.securesms")).label)
    }

    @Test fun recognizesXiaomiCameraAttributionSeparatelyFromSocialApps() {
        val result = GalleryOriginAnalyzer.analyze(GalleryOriginSignals(ownerPackage = "com.miui.camera"))
        assertEquals("Saved by Xiaomi Camera", result.label)
        assertEquals("Xiaomi Camera", result.cameraAppHint)
        assertEquals(null, result.socialPlatformHint)
    }

    @Test fun recognizesAiVideoToolMarkersFromContainerMetadata() {
        val result = GalleryOriginAnalyzer.analyze(GalleryOriginSignals(mimeType = "video/mp4", embeddedMetadataText = "title: Sora generated clip; author: OpenAI"))
        assertEquals("AI-related metadata detected", result.label)
        assertTrue(result.aiGenerationHint.orEmpty().contains("sora"))
    }

    @Test fun doesNotGuessWhenMetadataIsMissing() {
        val result = GalleryOriginAnalyzer.analyze(GalleryOriginSignals(fileName = "IMG_20261210.jpg", mimeType = "image/jpeg"))
        assertEquals("Unknown source", result.label)
        assertEquals("No reliable signal", result.confidence)
    }
    @Test fun doesNotTreatOrdinaryWordsContainingLineAsTheLINEApp() {
        val result = GalleryOriginAnalyzer.analyze(GalleryOriginSignals(fileName = "outline_drawing.jpg"))
        assertEquals("Unknown source", result.label)
        assertEquals(null, result.socialPlatformHint)
    }

    @Test fun recognizesLINEWhenItAppearsAsAStandaloneFilenameMarker() {
        val result = GalleryOriginAnalyzer.analyze(GalleryOriginSignals(fileName = "LINE_export.jpg"))
        assertEquals("Possible LINE media", result.label)
        assertEquals("Possible LINE (filename or metadata hint)", result.socialPlatformHint)
    }
    @Test fun uppercaseOriginMarkersAreLocaleIndependent() {
        val previous = java.util.Locale.getDefault()
        java.util.Locale.setDefault(java.util.Locale("tr", "TR"))
        try {
            val ai = GalleryOriginAnalyzer.analyze(GalleryOriginSignals(exifSoftware = "MIDJOURNEY"))
            assertEquals("AI-related metadata detected", ai.label)
            val social = GalleryOriginAnalyzer.analyze(GalleryOriginSignals(fileName = "INSTAGRAM_export.jpg"))
            assertEquals("Possible Instagram media", social.label)
        } finally {
            java.util.Locale.setDefault(previous)
        }
    }
}
