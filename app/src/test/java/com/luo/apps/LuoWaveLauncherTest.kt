package com.luo.apps

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class LuoWaveLauncherTest {
    @Test fun twelveVisibleSlotsAreFourColumnsAcrossThreeRows() {
        val indices = (0..2).flatMap { row ->
            (0..3).map { column -> luoWaveAppIndex(row, column, 17) }
        }
        assertEquals((0..11).toList(), indices)
    }

    @Test fun movingVerticallyByOneRowAdvancesExactlyFourApps() {
        for (column in 0..3) {
            assertEquals(
                (luoWaveAppIndex(0, column, 17)!! + 4) % 17,
                luoWaveAppIndex(1, column, 17)
            )
        }
    }

    @Test fun horizontalMovementAdvancesOneAppPerColumn() {
        for (column in 0..2) {
            assertEquals(
                (luoWaveAppIndex(1, column, 17)!! + 1) % 17,
                luoWaveAppIndex(1, column + 1, 17)
            )
        }
    }

    @Test fun indexWrapsForSmallAppCollectionsAndHandlesEmptyCollections() {
        assertEquals(0, luoWaveAppIndex(0, 0, 1))
        assertEquals(0, luoWaveAppIndex(1, 0, 4))
        assertNull(luoWaveAppIndex(0, 0, 0))
    }
}
