package com.luo.apps

import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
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
}
