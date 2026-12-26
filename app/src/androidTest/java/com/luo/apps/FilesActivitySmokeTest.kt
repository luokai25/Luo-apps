package com.luo.apps

import android.content.Intent
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertFalse
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class FilesActivitySmokeTest {
    @Test
    fun filesHomeSurvivesInitialLoadWithoutStoragePermission() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val intent = Intent(context, FilesActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val activity = instrumentation.startActivitySync(intent) as FilesActivity

        try {
            instrumentation.waitForIdleSync()
            assertFalse("Luo Files must remain open when storage permission is not granted.", activity.isFinishing)
            Thread.sleep(1_500L)
            instrumentation.waitForIdleSync()
            assertFalse("Luo Files must not be destroyed during its initial empty-state load.", activity.isDestroyed)
            assertFalse("Luo Files must not finish during its initial empty-state load.", activity.isFinishing)
        } finally {
            instrumentation.runOnMainSync { activity.finish() }
            instrumentation.waitForIdleSync()
        }
    }
}
