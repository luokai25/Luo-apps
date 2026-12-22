package com.luo.apps

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LuoLauncherCatalogTest {
    @Test fun launcherContainsExactlyTheSeventeenPublishedAppExperiences() {
        val expectedTitles = setOf(
            "Luo Gallery", "Luo Camera", "Luo Music", "Luo Notes", "Luo Settings",
            "Luo Files", "Luo Planner", "Luo Recorder", "Luo Network", "Luo AI",
            "Luo Browser", "Luo Mail", "Luo Paint", "Luo Share", "Luo Calculator",
            "Luo Code", "Luo MD Scanner"
        )
        assertEquals(17, LuoApp.entries.size)
        assertEquals(expectedTitles, LuoApp.entries.map { it.title }.toSet())
        assertTrue(LuoApp.entries.any { it == LuoApp.Scanner })
    }

    @Test fun scannerLauncherEntryOpensTheRegisteredScannerActivity() {
        assertEquals(LuoScannerActivity::class.java, luoLauncherTarget(LuoApp.Scanner))
    }

    @Test fun everyBuiltInEntryHasARealActivityTarget() {
        LuoApp.entries.forEach { app ->
            assertTrue(app.title + " has no activity target", luoLauncherTarget(app).name.startsWith("com.luo.apps."))
        }
    }
}
