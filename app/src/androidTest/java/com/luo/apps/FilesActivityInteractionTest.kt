package com.luo.apps

import android.content.Intent
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class FilesActivityInteractionTest {
    @Test
    fun searchPreviewEditCreateFolderSortAndRefreshWorkOnDevice() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val device = UiDevice.getInstance(instrumentation)
        val packageName = context.packageName
        val fixtureRoot = "/sdcard/LuoFilesInstrumentedTest-" + System.currentTimeMillis()
        val fixtureFolder = "$fixtureRoot/Workspace"
        val fixtureFile = "$fixtureFolder/Readable-note.txt"
        val createdFolder = "$fixtureFolder/CreatedByUITest"

        // UiDevice executes commands through adb shell and returns stdout directly. Using
        // UiAutomation.executeShellCommand here produced an empty stream on the API 31 runner.
        fun runShell(command: String): String = device.executeShellCommand(command)

        try {
            val appOp = runShell("appops set $packageName MANAGE_EXTERNAL_STORAGE allow; echo appop-exit:${'$?'}")
            assertTrue("All-files access test app-op must be granted: $appOp", appOp.contains("appop-exit:0"))

            val fixtureSetup = runShell(
                "mkdir -p '$fixtureFolder' && printf '%s' 'Original content visible to the user.' > '$fixtureFile' && " +
                    "test -f '$fixtureFile' && echo fixture-ready"
            )
            assertTrue("Test fixture must be created: $fixtureSetup", fixtureSetup.contains("fixture-ready"))

            context.startActivity(Intent(context, FilesActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            assertTrue("Files home should open", device.wait(Until.hasObject(By.text("Search files and folders")), 20_000))

            // Search must find the fixture and keep the file list readable.
            val search = device.findObject(By.clazz("android.widget.EditText"))
            assertTrue("Search field should be present", search != null)
            search.text = "Workspace"
            assertTrue("Search should show the matching folder", device.wait(Until.hasObject(By.text("Workspace")), 5_000))
            search.clear()
            device.findObject(By.text("Workspace")).click()

            assertTrue("Folder contents should load", device.wait(Until.hasObject(By.text("Readable-note.txt")), 10_000))
            device.findObject(By.text("Readable-note.txt")).click()
            assertTrue("Text preview should open", device.wait(Until.hasObject(By.textContains("Original content visible")), 5_000))

            device.findObject(By.text("Edit text")).click()
            assertTrue("Text editor should open", device.wait(Until.hasObject(By.text("Save changes")), 5_000))
            val editor = device.findObject(By.clazz("android.widget.EditText"))
            assertTrue("Editor input should be available", editor != null)
            editor.text = "Edited content saved by Luo Files."
            device.findObject(By.text("Save changes")).click()
            assertTrue("Editor should save the updated file", device.wait(Until.hasObject(By.text("Edit text")), 5_000))
            assertEquals("Edited content saved by Luo Files.", runShell("cat '$fixtureFile'").trim())
            device.findObject(By.text("Close")).click()

            // Create-folder action must create a real directory, not only dismiss its dialog.
            device.findObject(By.desc("New folder")).click()
            assertTrue("New folder dialog should open", device.wait(Until.hasObject(By.text("Create")), 3_000))
            val folderInput = device.findObject(By.clazz("android.widget.EditText"))
            folderInput.text = "CreatedByUITest"
            device.findObject(By.text("Create")).click()
            assertTrue(
                "Created folder must exist on disk",
                device.wait(Until.hasObject(By.text("CreatedByUITest")), 5_000) &&
                    runShell("test -d '$createdFolder' && echo ready").contains("ready")
            )

            // Exercise filter, sort and refresh controls without leaving the workspace.
            device.findObject(By.text("Favorites")).click()
            device.findObject(By.text("All")).click()
            val recentLabels = device.findObjects(By.text("Recent"))
            if (recentLabels.isNotEmpty()) recentLabels.last().click()
            device.findObject(By.desc("Refresh folder")).click()
            assertTrue(
                "Files activity must remain open after control interactions",
                device.wait(Until.hasObject(By.text("Search files and folders")), 5_000)
            )
        } finally {
            runCatching { device.pressBack() }
            runCatching { runShell("rm -rf '$fixtureRoot'") }
            runCatching { runShell("appops set $packageName MANAGE_EXTERNAL_STORAGE default") }
        }
    }
}
