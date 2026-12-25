package com.luo.apps

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test

class UpdateAssetSelectorTest {
    @Test fun prefersFirstSupportedDeviceSpecificApk() {
        val selection = UpdateAssetSelector.select(
            tag = "1.0.684",
            supportedAbis = listOf("arm64-v8a", "armeabi-v7a"),
            availableAssetNames = setOf(
                "Luo-Apps-1.0.684-universal.apk",
                "luo-apps-1.0.684-armeabi-v7a.apk",
                "luo-apps-1.0.684-arm64-v8a.apk",
                "luo-apps-1.0.684-arm64-v8a.apk.sha256"
            )
        )

        assertEquals("luo-apps-1.0.684-arm64-v8a.apk", selection.apkName)
        assertEquals("arm64-v8a", selection.abi)
        assertEquals("luo-apps-1.0.684-arm64-v8a.apk.sha256", selection.checksumName)
    }

    @Test fun recognizesPublishedUniversalApkAndChecksumCaseInsensitively() {
        val selection = UpdateAssetSelector.select(
            tag = "1.0.684",
            supportedAbis = listOf("x86"),
            availableAssetNames = setOf(
                "Luo-Apps-1.0.684-universal.apk",
                "Luo-Apps-1.0.684-universal.apk.sha256"
            )
        )

        assertEquals("Luo-Apps-1.0.684-universal.apk", selection.apkName)
        assertNull(selection.abi)
        assertEquals("luo-apps-1.0.684-universal.apk.sha256", selection.checksumName)
    }

    @Test fun recognizesStandardSingleApkAndChecksumCaseInsensitively() {
        val selection = UpdateAssetSelector.select(
            tag = "1.0.684",
            supportedAbis = listOf("arm64-v8a"),
            availableAssetNames = setOf("Luo-Apps-1.0.684.apk", "Luo-Apps-1.0.684.apk.sha256")
        )

        assertEquals("Luo-Apps-1.0.684.apk", selection.apkName)
        assertNull(selection.abi)
        assertEquals("luo-apps-1.0.684.apk.sha256", selection.checksumName)
    }

    @Test fun keepsPreviousUniversalAssetNameCompatible() {
        val selection = UpdateAssetSelector.select(
            tag = "1.0.684",
            supportedAbis = emptyList(),
            availableAssetNames = setOf("luo-apps-1.0.684-universal.apk")
        )

        assertNull(selection.checksumName)
    }

    @Test fun allowsGithubAssetDigestWhenChecksumSidecarIsAbsent() {
        val selection = UpdateAssetSelector.select(
            tag = "1.0.684",
            supportedAbis = emptyList(),
            availableAssetNames = setOf("Luo-Apps-1.0.684.apk")
        )

        assertNull(selection.checksumName)
    }

    @Test fun rejectsReleaseWithoutRecognizedApk() {
        assertThrows(IllegalStateException::class.java) {
            UpdateAssetSelector.select(
                tag = "1.0.684",
                supportedAbis = listOf("arm64-v8a"),
                availableAssetNames = setOf("APK-SIZE-REPORT.md")
            )
        }
    }
}
