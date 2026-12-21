package com.luo.apps

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LuoWidgetSecurityTest {
    @Test
    fun onlySupportedAppActivitiesCanBeOpenedFromWidgets() {
        assertEquals(CameraActivity::class.java, resolveLuoWidgetTarget("CameraActivity"))
        assertEquals(RecorderActivity::class.java, resolveLuoWidgetTarget("RecorderActivity"))
        assertEquals(MusicActivity::class.java, resolveLuoWidgetTarget("MusicActivity"))
        assertEquals(NotesActivity::class.java, resolveLuoWidgetTarget("NotesActivity"))
        assertEquals(PlannerActivity::class.java, resolveLuoWidgetTarget("PlannerActivity"))
    }

    @Test
    fun unknownAndSettingsTargetsAreRejected() {
        assertNull(resolveLuoWidgetTarget("SettingsActivity"))
        assertNull(resolveLuoWidgetTarget("android.app.Activity"))
        assertNull(resolveLuoWidgetTarget(""))
    }

    @Test
    fun widgetAppLaunchesUseTheGlobalAppLockWhenEnabled() {
        assertTrue(shouldRouteLuoWidgetThroughAppLock(appLockEnabled = true))
        assertFalse(shouldRouteLuoWidgetThroughAppLock(appLockEnabled = false))
    }

    @Test
    fun musicPlaybackStateIsHiddenWhenAppLockIsEnabled() {
        assertFalse(shouldShowLuoWidgetPlaybackState(appLockEnabled = true))
        assertTrue(shouldShowLuoWidgetPlaybackState(appLockEnabled = false))
    }

    @Test
    fun privateWidgetPreviewsAreHiddenWhenAppLockIsEnabled() {
        assertTrue(shouldHideLuoWidgetPreview(appLockEnabled = true))
        assertFalse(shouldHideLuoWidgetPreview(appLockEnabled = false))
    }
}
