package com.luo.apps

import android.content.Intent
import android.os.Environment
import java.io.File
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
        val fixtureRoot = File("/sdcard/LuoFilesInstrumentedTest")
        val fixtureFolder = File(fixtureRoot, "Workspace")
        val fixtureFile = File(fixtureFolder, "Readable-note.txt")
        val createdFolder = File(fixtureFolder, "CreatedByUITest")

        try {
            assertTrue(
                "CI must grant all-files access before instrumentation starts",
                Environment.isExternalStorageManager()
            )
            fixtureRoot.deleteRecursively()
            assertTrue("Test fixture folder must be created", fixtureFolder.mkdirs())
            fixtureFile.writeText("Original content visible to the user.")
            assertTrue("Test fixture file must exist before Files opens", fixtureFile.isFile)

            context.startActivity(Intent(context, FilesActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            assertTrue("Files home should open", device.wait(Until.hasObject(By.text("Search files and folders")), 20_000))

            // Search must find the fixture and keep the file list readable.
            val search = device.findObject(By.clazz("android.widget.EditText"))
            assertTrue("Search field should be present", search != null)
            search.text = "Workspace"
            assertTrue("Search should show the matching folder", device.wait(Until.hasObject(By.text("Workspace")), 5_000))
            // Keep the matching query active and dismiss only the IME. This tests
            // opening a real search result without relying on a clear-button gesture
            // whose behavior differs across Android keyboard implementations.
            device.pressBack()
            assertTrue("Workspace search result should remain visible", device.wait(Until.hasObject(By.text("Workspace")), 5_000))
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
            assertEquals("Edited content saved by Luo Files.", fixtureFile.readText().trim())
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
                    createdFolder.isDirectory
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
            runCatching { fixtureRoot.deleteRecursively() }
        }
    }
}
