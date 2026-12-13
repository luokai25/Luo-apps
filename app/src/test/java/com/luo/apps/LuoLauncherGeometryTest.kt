package com.luo.apps

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.sqrt

class LuoLauncherGeometryTest {
    @Test fun positionsStayUniqueAndUseExpectedHexRings() {
        val positions = luoLauncherPositions(17)
        assertEquals(17, positions.size)
        assertEquals(1, positions.count { it.ring == 0 })
        assertEquals(6, positions.count { it.ring == 1 })
        assertEquals(10, positions.count { it.ring == 2 })
        assertEquals(17, positions.map { it.x to it.y }.distinct().size)
        assertEquals(0f, positions.first().x, 0.0001f)
        assertEquals(0f, positions.first().y, 0.0001f)
    }

    @Test fun noTwoPackedIconsAreCloserThanOneLatticeUnit() {
        val positions = luoLauncherPositions(48)
        for (i in positions.indices) {
            for (j in i + 1 until positions.size) {
                val dx = positions[i].x - positions[j].x
                val dy = positions[i].y - positions[j].y
                val distance = sqrt(dx * dx + dy * dy)
                assertTrue("Positions $i and $j overlap: $distance", distance >= 0.999f)
            }
        }
    }

    @Test fun partialRingsPreserveMinimumSpacingAcrossGrowingAppCounts() {
        for (count in 1..120) {
            val positions = luoLauncherPositions(count)
            assertEquals("Wrong position count for $count apps", count, positions.size)
            for (i in positions.indices) {
                for (j in i + 1 until positions.size) {
                    val dx = positions[i].x - positions[j].x
                    val dy = positions[i].y - positions[j].y
                    val distance = sqrt(dx * dx + dy * dy)
                    assertTrue(
                        "Count $count: positions $i and $j are too close ($distance)",
                        distance >= 0.999f
                    )
                }
            }
        }
    }

    @Test fun handlesEmptySingleAndPartialRings() {
        assertTrue(luoLauncherPositions(0).isEmpty())
        assertEquals(1, luoLauncherPositions(1).size)
        assertEquals(8, luoLauncherPositions(8).size)
        assertEquals(25, luoLauncherPositions(25).size)
        assertEquals(4, luoLauncherPositions(5).count { it.ring == 1 })
    }
}
