package com.luo.apps

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class MusicSleepTimerPolicyTest {
    @Test fun supportsThePublishedTimerPresets() {
        assertEquals(900_000L, MusicSleepTimerPolicy.durationMillis(15))
        assertEquals(1_800_000L, MusicSleepTimerPolicy.durationMillis(30))
        assertEquals(2_700_000L, MusicSleepTimerPolicy.durationMillis(45))
        assertEquals(3_600_000L, MusicSleepTimerPolicy.durationMillis(60))
    }

    @Test fun rejectsUnsupportedOrUnsafeDurations() {
        assertNull(MusicSleepTimerPolicy.durationMillis(0))
        assertNull(MusicSleepTimerPolicy.durationMillis(-5))
        assertNull(MusicSleepTimerPolicy.durationMillis(999))
    }
}
