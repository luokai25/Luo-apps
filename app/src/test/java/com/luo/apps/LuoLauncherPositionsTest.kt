package com.luo.apps

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LuoLauncherPositionsTest {
    @Test fun emptyAndNegativeCountsReturnNoPositions() {
        assertTrue(luoLauncherPositions(0).isEmpty())
        assertTrue(luoLauncherPositions(-3).isEmpty())
    }

    @Test fun firstTwelveAppsFormFourColumnsAndThreeRows() {
        val positions = luoLauncherPositions(12)

        assertEquals(12, positions.size)
        assertEquals(
            listOf(-1.5f, -0.5f, 0.5f, 1.5f),
            positions.take(4).map { it.x }
        )
        assertEquals(listOf(-1f, 0f, 1f), positions.map { it.y }.distinct())
        assertEquals(4, positions.groupBy { it.y }.values.maxOf { it.size })
    }

    @Test fun extraAppsExtendOutwardInSideColumns() {
        val positions = luoLauncherPositions(22)

        assertEquals(22, positions.size)
        assertEquals(-2.5f, positions[12].x)
        assertEquals(2.5f, positions[17].x)
        assertEquals(-3.5f, positions[22 - 1].x)
    }

    @Test fun generatedPositionsNeverOverlapAcrossLargeAppCounts() {
        val positions = luoLauncherPositions(250)
        val uniqueCoordinates = positions.map { it.x to it.y }.toSet()

        assertEquals(250, positions.size)
        assertEquals(positions.size, uniqueCoordinates.size)
    }
}
