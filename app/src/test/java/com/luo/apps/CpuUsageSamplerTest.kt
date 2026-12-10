package com.luo.apps

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class CpuUsageSamplerTest {
    @Test fun parsesAggregateCpuLine() {
        assertEquals(CpuTicks(570, 410), CpuUsageSampler.parse("cpu 100 20 30 400 10 5 3 2 99 88"))
    }

    @Test fun rejectsPerCoreAndMalformedLines() {
        assertNull(CpuUsageSampler.parse("cpu0 100 20 30 400"))
        assertNull(CpuUsageSampler.parse("cpu 1 2 x 4"))
        assertNull(CpuUsageSampler.parse("intr 1 2 3"))
    }

    @Test fun calculatesBusyPercentageFromCounterDeltas() {
        val previous = CpuTicks(1000, 700)
        val current = CpuTicks(1200, 800)
        assertEquals(50f, CpuUsageSampler.usagePercent(previous, current)!!, 0.001f)
    }

    @Test fun includesIoWaitAsIdleTime() {
        val previous = CpuUsageSampler.parse("cpu 10 0 0 40 10 0 0 0")!!
        val current = CpuUsageSampler.parse("cpu 20 0 0 70 20 0 0 0")!!
        assertEquals(20f, CpuUsageSampler.usagePercent(previous, current)!!, 0.001f)
    }

    @Test fun rejectsCounterResetAndZeroDelta() {
        assertNull(CpuUsageSampler.usagePercent(CpuTicks(100, 60), CpuTicks(100, 60)))
        assertNull(CpuUsageSampler.usagePercent(CpuTicks(200, 120), CpuTicks(100, 60)))
    }
}
