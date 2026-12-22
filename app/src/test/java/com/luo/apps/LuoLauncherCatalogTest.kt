package com.luo.apps

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LuoLauncherCatalogTest {
    @Test fun launcherContainsTheSeventeenPublishedAppExperiences() {
        assertEquals(17, LuoApp.entries.size)
        assertTrue(LuoApp.entries.any { it == LuoApp.Scanner })
        assertEquals("Luo MD Scanner", LuoApp.Scanner.title)
        assertFalse(LuoApp.entries.any { it.title == "Luo Word" })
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
