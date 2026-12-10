package com.luo.apps

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class LuoAiCommandRouterTest {
    @Test fun routesEnglishCommandsToApps() {
        assertEquals("Files", LuoAiCommandRouter.route("Please open my files")?.target)
        assertEquals("Network", LuoAiCommandRouter.route("check battery and cpu")?.target)
        assertEquals("Paint", LuoAiCommandRouter.route("start drawing")?.target)
    }

    @Test fun routesArabicCommandsLocally() {
        assertEquals("Gallery", LuoAiCommandRouter.route("افتح معرض الصور")?.target)
        assertEquals("Notes", LuoAiCommandRouter.route("افتح ملاحظات")?.target)
        assertEquals("Planner", LuoAiCommandRouter.route("افتح التقويم")?.target)
        assertEquals("Files", LuoAiCommandRouter.route("افتح الملفات")?.target)
    }

    @Test fun reportsAmbiguousRequestsInsteadOfGuessing() {
        assertNull(LuoAiCommandRouter.route("open camera and gallery"))
        assertEquals(2, LuoAiCommandRouter.matchingRoutes("open camera and gallery").size)
    }

    @Test fun unknownOrEmptyCommandsDoNotTriggerActions() {
        assertNull(LuoAiCommandRouter.route("tell me a joke"))
        assertNull(LuoAiCommandRouter.route("   "))
    }
}
