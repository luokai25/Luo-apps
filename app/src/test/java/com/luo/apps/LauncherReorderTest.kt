package com.luo.apps

import org.junit.Assert.assertEquals
import org.junit.Test

class LauncherReorderTest {
    @Test fun droppingIntoTrailingEmptySlotAppendsWithoutIndexCrash() {
        val original = listOf("camera", "files", "gallery", "music", "notes")
        assertEquals(
            listOf("files", "gallery", "music", "notes", "camera"),
            luoLauncherMoveItem(original, "camera", "empty-slot-0", emptyTarget = true)
        )
    }

    @Test fun droppingEarlierItemOnLaterAppUsesItsVisibleSlot() {
        val original = listOf("camera", "files", "gallery", "music")
        assertEquals(
            listOf("files", "gallery", "camera", "music"),
            luoLauncherMoveItem(original, "camera", "gallery")
        )
    }

    @Test fun droppingLaterItemOnEarlierAppUsesItsVisibleSlot() {
        val original = listOf("camera", "files", "gallery", "music")
        assertEquals(
            listOf("camera", "music", "files", "gallery"),
            luoLauncherMoveItem(original, "music", "files")
        )
    }

    @Test fun missingOrSameTargetDoesNotCorruptOrder() {
        val original = listOf("camera", "files", "gallery")
        assertEquals(original, luoLauncherMoveItem(original, "unknown", "files"))
        assertEquals(original, luoLauncherMoveItem(original, "files", "files"))
        assertEquals(listOf("camera", "gallery", "files"), luoLauncherMoveItem(original, "files", "stale-target"))
    }
}
