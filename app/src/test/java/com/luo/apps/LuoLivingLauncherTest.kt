package com.luo.apps

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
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


    @Test fun allSeventeenBuiltInAppsFitAcrossTwoOrbitRings() {
        val slots = (0 until 17).mapNotNull { luoLauncherOrbitSlot(it, 17) }
        assertEquals(17, slots.size)
        assertEquals(8, slots.count { it.ring == 0 })
        assertEquals(9, slots.count { it.ring == 1 })
        assertEquals((0 until 8).toList(), slots.filter { it.ring == 0 }.map { it.index })
        assertEquals((0 until 9).toList(), slots.filter { it.ring == 1 }.map { it.index })
    }

    @Test fun orbitSlotRejectsInvalidIndicesAndEmptyCollections() {
        assertNull(luoLauncherOrbitSlot(-1, 17))
        assertNull(luoLauncherOrbitSlot(17, 17))
        assertNull(luoLauncherOrbitSlot(0, 0))
    }

    @Test fun invalidSpaceCountDoesNotCrash() {
        assertEquals(0, luoLauncherSpaceAfterSwipe(2, -100f, 0))
    }
}
