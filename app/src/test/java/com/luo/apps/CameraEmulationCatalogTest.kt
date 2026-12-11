package com.luo.apps

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CameraEmulationCatalogTest {
    @Test fun profileIdsAreUniqueAndStable() {
        val ids = CameraEmulationCatalog.profiles.map { it.id }
        assertEquals(ids.size, ids.toSet().size)
        assertTrue(ids.all { it.matches(Regex("[a-z0-9-]+")) })
    }

    @Test fun everyProfileHasValidPhysicalRenderingParameters() {
        CameraEmulationCatalog.profiles.forEach { profile ->
            assertTrue(profile.saturation in 0f..2f)
            assertTrue(profile.contrast in 0.5f..1.8f)
            assertTrue(profile.warmth in -1f..1f)
            assertTrue(profile.grain in 0f..1f)
            assertTrue(profile.vignette in 0f..1f)
            assertTrue(profile.halation in 0f..1f)
            assertTrue(profile.softness in 0f..1f)
            assertTrue(profile.highlightRollOff in 0f..1f)
            assertTrue(profile.aspectRatio.matches(Regex("\\d+:\\d+")))
        }
    }

    @Test fun includesRecognizableSixtiesCameraModels() {
        val names = CameraEmulationCatalog.profiles.map { it.cameraName }
        assertTrue(names.contains("Leica M3"))
        assertTrue(names.contains("Nikon F"))
        assertTrue(names.contains("Olympus Trip 35"))
        assertTrue(names.contains("Hasselblad 500C"))
        assertTrue(names.contains("Rolleiflex 2.8F"))
    }

    @Test fun catalogCoversClassicInstantAndModernDigitalCameras() {
        val names = CameraEmulationCatalog.profiles.map { it.cameraName }
        assertTrue(names.contains("Kodak Retina IIIC"))
        assertTrue(names.contains("Canon P"))
        assertTrue(names.contains("Asahi Pentax Spotmatic"))
        assertTrue(names.contains("Mamiya C330"))
        assertTrue(names.contains("Polaroid SX-70"))
        assertTrue(names.contains("Olympus OM-1"))
        assertTrue(names.contains("Nikon F3"))
        assertTrue(names.contains("Fujifilm X100"))
        assertTrue(names.contains("Sony Cyber-shot RX100"))
        assertTrue(CameraEmulationCatalog.profiles.size >= 29)
    }

    @Test fun lookupUsesStableProfileId() {
        assertNotNull(CameraEmulationCatalog.find("leica-m3"))
        assertNull(CameraEmulationCatalog.find("unknown-camera"))
    }
}
