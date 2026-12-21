package com.luo.apps

import android.content.Intent
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertFalse
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class NetworkActivitySmokeTest {
    @Test fun networkDashboardSurvivesRepeatedSystemServiceRefreshes() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val intent = Intent(context, NetworkActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val activity = instrumentation.startActivitySync(intent) as NetworkActivity
        try {
            assertFalse(activity.isFinishing)
            instrumentation.waitForIdleSync()
            // NetworkActivity samples connectivity, traffic and device-health services every 2 seconds.
            Thread.sleep(5_000L)
            instrumentation.waitForIdleSync()
            assertFalse(activity.isFinishing)
            assertFalse(activity.isDestroyed)
        } finally {
            instrumentation.runOnMainSync { activity.finish() }
            instrumentation.waitForIdleSync()
        }
    }
}
