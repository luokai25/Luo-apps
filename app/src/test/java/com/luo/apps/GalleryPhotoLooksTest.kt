package com.luo.apps

import org.junit.Assert.assertEquals
import org.junit.Test

class GalleryPhotoLooksTest {
    @Test fun originalLookIsNeutral() {
        assertEquals(GalleryPhotoLook(), galleryPhotoLook(0))
    }

    @Test fun monochromeRemovesSaturation() {
        assertEquals(0f, galleryPhotoLook(1).saturationMultiplier)
    }

    @Test fun warmAndCoolMoveTemperatureInOppositeDirections() {
        assertEquals(0.35f, galleryPhotoLook(2).temperatureOffset)
        assertEquals(-0.35f, galleryPhotoLook(3).temperatureOffset)
    }

    @Test fun vividAndFadeUseDistinctColorProfiles() {
        assertEquals(1.25f, galleryPhotoLook(4).saturationMultiplier)
        assertEquals(1.08f, galleryPhotoLook(4).contrastMultiplier)
        assertEquals(0.82f, galleryPhotoLook(5).contrastMultiplier)
        assertEquals(0.06f, galleryPhotoLook(5).exposureOffset)
    }
}
