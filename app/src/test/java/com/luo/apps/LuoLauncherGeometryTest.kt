package com.luo.apps

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.sqrt

class LuoLauncherGeometryTest {
    @Test fun firstTwelveAppsUseExactFourByThreeGrid() {
        val positions = luoLauncherPositions(12)
        assertEquals(12, positions.size)
        assertEquals(4, positions.count { it.y == -1f })
        assertEquals(4, positions.count { it.y == 0f })
        assertEquals(4, positions.count { it.y == 1f })
        assertEquals(setOf(-1.5f, -0.5f, 0.5f, 1.5f), positions.filter { it.y == 0f }.map { it.x }.toSet())
        assertEquals(12, positions.map { it.x to it.y }.distinct().size)
    }

    @Test fun extraAppsCreateVerticalColumnsBesideTheCoreGrid() {
        val positions = luoLauncherPositions(17)
        val extras = positions.drop(12)
        assertEquals(5, extras.size)
        assertTrue(extras.all { kotlin.math.abs(it.x) >= 2.5f })
        assertEquals(-2.5f, extras[0].x, 0.0001f)
        assertEquals(0f, extras[0].y, 0.0001f)
        assertEquals(-2.5f, extras[1].x, 0.0001f)
        assertEquals(-1f, extras[1].y, 0.0001f)
        assertEquals(-2.5f, extras[2].x, 0.0001f)
        assertEquals(1f, extras[2].y, 0.0001f)
    }

    @Test fun noTwoIconsAreCloserThanOneGridUnitForUpTo120Apps() {
        for (count in 1..120) {
            val positions = luoLauncherPositions(count)
            assertEquals(count, positions.size)
            for (i in positions.indices) for (j in i + 1 until positions.size) {
                val dx = positions[i].x - positions[j].x
                val dy = positions[i].y - positions[j].y
                val distance = sqrt(dx * dx + dy * dy)
                assertTrue("Count $count: positions $i and $j collide ($distance)", distance >= 0.999f)
            }
        }
    }

    @Test fun handlesEmptyAndSmallCounts() {
        assertTrue(luoLauncherPositions(0).isEmpty())
        assertEquals(1, luoLauncherPositions(1).size)
        assertEquals(8, luoLauncherPositions(8).size)
        assertEquals(12, luoLauncherPositions(12).size)
        assertEquals(13, luoLauncherPositions(13).size)
    }
}
