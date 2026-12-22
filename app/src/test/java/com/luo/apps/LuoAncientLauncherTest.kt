package com.luo.apps

import org.junit.Assert.assertEquals
import org.junit.Test

class LuoAncientLauncherTest {
    @Test fun seventeenAppsFitInFiveScrollableRows() {
        assertEquals(5, luoAncientLauncherRowCount(17, 4))
    }

    @Test fun rowCountHandlesEmptyAndInvalidColumns() {
        assertEquals(0, luoAncientLauncherRowCount(0, 4))
        assertEquals(0, luoAncientLauncherRowCount(17, 0))
        assertEquals(0, luoAncientLauncherRowCount(-1, 4))
    }

    @Test fun rowCountRoundsUpWithoutDroppingLastRow() {
        assertEquals(1, luoAncientLauncherRowCount(4, 4))
        assertEquals(2, luoAncientLauncherRowCount(5, 4))
        assertEquals(5, luoAncientLauncherRowCount(17, 4))
    }
}
