package com.luo.apps

import org.junit.Assert.assertEquals
import org.junit.Test

class LuoAncientLauncherTest {
    @Test fun seventeenAppsFitInFiveRowsOnPhoneWidth() {
        val columns = luoAncientLauncherColumnCount(360f)
        assertEquals(4, columns)
        assertEquals(5, luoAncientLauncherRowCount(17, columns))
    }

    @Test fun gridAdaptsToTabletAndLargeScreens() {
        assertEquals(4, luoAncientLauncherColumnCount(360f))
        assertEquals(7, luoAncientLauncherColumnCount(600f))
        assertEquals(9, luoAncientLauncherColumnCount(768f))
    }

    @Test fun rowsScaleWithoutAnAppCountCeiling() {
        assertEquals(1, luoAncientLauncherRowCount(4, 4))
        assertEquals(2, luoAncientLauncherRowCount(5, 4))
        assertEquals(25, luoAncientLauncherRowCount(100, 4))
        assertEquals(167, luoAncientLauncherRowCount(1000, 6))
        assertEquals(1667, luoAncientLauncherRowCount(10000, 6))
    }

    @Test fun emptyAndInvalidInputsAreSafe() {
        assertEquals(0, luoAncientLauncherRowCount(0, 4))
        assertEquals(0, luoAncientLauncherRowCount(-1, 4))
        assertEquals(0, luoAncientLauncherRowCount(17, 0))
        assertEquals(1, luoAncientLauncherColumnCount(0f))
        assertEquals(1, luoAncientLauncherColumnCount(Float.NaN))
        assertEquals(1, luoAncientLauncherColumnCount(320f, 0f))
    }
}
