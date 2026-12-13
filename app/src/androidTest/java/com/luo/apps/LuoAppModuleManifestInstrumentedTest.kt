package com.luo.apps

import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class LuoAppModuleManifestInstrumentedTest {
    @Test
    fun acceptsOfflineModuleAndOptionalLocalIcon() {
        val minimal = LuoAppModuleStore.parseManifest(
            """{"id":"focus-timer","name":"Focus Timer","version":"1.0.0","entry":"index.html","permissions":[]}"""
        )
        assertEquals("focus-timer", minimal.id)
        assertNull(minimal.icon)

        val withIcon = LuoAppModuleStore.parseManifest(
            """{"id":"focus-timer","name":"Focus Timer","version":"1.0.1","entry":"index.html","icon":"assets/icon.webp","permissions":[]}"""
        )
        assertEquals("assets/icon.webp", withIcon.icon)
    }

    @Test
    fun rejectsDevicePermissionsAndMalformedManifestTypes() {
        assertThrows(IllegalArgumentException::class.java) {
            LuoAppModuleStore.parseManifest(
                """{"id":"camera-app","name":"Camera App","version":"1.0.0","entry":"index.html","permissions":["camera"]}"""
            )
        }
        assertThrows(IllegalArgumentException::class.java) {
            LuoAppModuleStore.parseManifest(
                """{"id":"camera-app","name":"Camera App","version":"1.0.0","entry":"index.html","permissions":"camera"}"""
            )
        }
        assertThrows(IllegalArgumentException::class.java) {
            LuoAppModuleStore.parseManifest(
                """{"id":123,"name":"Camera App","version":"1.0.0","entry":"index.html","permissions":[]}"""
            )
        }
    }

    @Test
    fun rejectsUnsafeOrRemoteIcons() {
        for (icon in listOf("../secret.png", "/tmp/icon.png", "https://example.com/icon.png", "assets/icon.svg")) {
            assertThrows(IllegalArgumentException::class.java) {
                LuoAppModuleStore.parseManifest(
                    """{"id":"sample-app","name":"Sample App","version":"1.0.0","entry":"index.html","icon":"$icon","permissions":[]}"""
                )
            }
        }
        assertTrue(
            LuoAppModuleStore.parseManifest(
                """{"id":"sample-app","name":"Sample App","version":"1.0.0","entry":"index.html","icon":"icon.png","permissions":[]}"""
            ).icon == "icon.png"
        )
    }
    @Test
    fun previewRecoversInterruptedInstallBeforeCheckingUpgradePolicy() {
        val context = androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().targetContext
        val id = "recovery-check"
        val root = File(context.filesDir, "luo_modules")
        val active = File(root, id)
        val backup = File(root, ".$id.previous")
        val source = File(context.cacheDir, "module-$id")
        runCatching { File(root, ".$id.rollback").deleteRecursively() }
        active.deleteRecursively()
        backup.deleteRecursively()
        source.deleteRecursively()
        try {
            assertTrue(backup.mkdirs())
            File(backup, "luo.app.json").writeText(
                """ + '"""' + """{"id":"recovery-check","name":"Recovery Check","version":"1.0.0","entry":"index.html","permissions":[]}""" + '"""' + """)
            assertTrue(source.mkdirs())
            File(source, "luo.app.json").writeText(
                """ + '"""' + """{"id":"recovery-check","name":"Recovery Check","version":"1.0.1","entry":"index.html","permissions":[]}""" + '"""' + """)
            File(source, "index.html").writeText("<html><head></head><body>ok</body></html>")

            val preview = LuoAppModuleStore.preview(context, androidx.documentfile.provider.DocumentFile.fromFile(source))
            assertEquals("1.0.0", preview.installed?.version)
            assertTrue(preview.allowed)
            assertTrue(active.isDirectory)
            assertTrue(!backup.exists())
        } finally {
            active.deleteRecursively()
            backup.deleteRecursively()
            source.deleteRecursively()
        }
    }

    @Test
    fun previewDoesNotTreatCorruptInstalledModuleAsFreshInstall() {
        val context = androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().targetContext
        val id = "corrupt-check"
        val root = File(context.filesDir, "luo_modules")
        val active = File(root, id)
        val source = File(context.cacheDir, "module-$id")
        active.deleteRecursively()
        source.deleteRecursively()
        try {
            assertTrue(active.mkdirs())
            File(active, "luo.app.json").writeText("{not valid json")
            assertTrue(source.mkdirs())
            File(source, "luo.app.json").writeText(
                """ + '"""' + """{"id":"corrupt-check","name":"Corrupt Check","version":"1.0.1","entry":"index.html","permissions":[]}""" + '"""' + """)
            File(source, "index.html").writeText("<html><head></head><body>ok</body></html>")

            assertThrows(IllegalStateException::class.java) {
                LuoAppModuleStore.preview(context, androidx.documentfile.provider.DocumentFile.fromFile(source))
            }
            assertTrue(active.isDirectory)
        } finally {
            active.deleteRecursively()
            source.deleteRecursively()
        }
    }

}
