package com.luo.apps

import org.junit.Assert.assertEquals
import org.junit.Test

class LuoLivingLauncherTest {
    @Test fun horizontalSwipeAdvancesAndReversesAcrossAllFourSpaces() {
        assertEquals(1, luoLauncherSpaceAfterSwipe(0, -120f))
        assertEquals(3, luoLauncherSpaceAfterSwipe(0, 120f))
        assertEquals(0, luoLauncherSpaceAfterSwipe(3, -120f))
        assertEquals(2, luoLauncherSpaceAfterSwipe(3, 120f))
    }

    @Test fun launcherSpaceSwipeWrapsFromEveryBoundary() {
        for (index in 0..3) {
            assertEquals((index + 1) % 4, luoLauncherSpaceAfterSwipe(index, -1f))
            assertEquals(Math.floorMod(index - 1, 4), luoLauncherSpaceAfterSwipe(index, 1f))
        }
    }

    @Test fun invalidSpaceCountDoesNotCrash() {
        assertEquals(0, luoLauncherSpaceAfterSwipe(2, -100f, 0))
    }
}
