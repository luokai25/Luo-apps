package com.luo.apps

import org.junit.Assert.assertEquals
import org.junit.Test

class LuoSpatialLauncherTest {
    @Test fun horizontalFlickAdvancesOneFourIconWindow() {
        assertEquals(4, luoLauncherRotationAfterSwipe(0, -120f, 17))
        assertEquals(13, luoLauncherRotationAfterSwipe(0, 120f, 17))
    }

    @Test fun rotationWrapsInBothDirections() {
        assertEquals(1, luoLauncherRotationAfterSwipe(14, -90f, 17))
        assertEquals(13, luoLauncherRotationAfterSwipe(0, 90f, 17))
        assertEquals(0, luoLauncherRotationAfterSwipe(0, -90f, 4))
    }

    @Test fun emptyCollectionsAndInvalidPageSizesAreSafe() {
        assertEquals(0, luoLauncherRotationAfterSwipe(8, -90f, 0))
        assertEquals(1, luoLauncherRotationAfterSwipe(0, -90f, 4, pageSize = 0))
    }

    @Test fun aSingleAppAlwaysRemainsInTheOnlyAvailableSlot() {
        assertEquals(0, luoLauncherRotationAfterSwipe(0, -90f, 1))
        assertEquals(0, luoLauncherRotationAfterSwipe(0, 90f, 1))
    }
}
