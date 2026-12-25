package com.luo.apps

/**
 * Resolves the release APK and checksum names without Android dependencies so
 * the updater's asset-selection contract can be covered by local unit tests.
 */
internal data class UpdateAssetSelection(
    val apkName: String,
    val abi: String?,
    val checksumName: String?
)

internal object UpdateAssetSelector {
    fun select(
        tag: String,
        supportedAbis: List<String>,
        availableAssetNames: Set<String>
    ): UpdateAssetSelection {
        val normalizedNames = availableAssetNames.associateBy { it.lowercase() }
        supportedAbis.firstNotNullOfOrNull { abi ->
            val name = "luo-apps-$tag-$abi.apk"
            normalizedNames[name.lowercase()]?.let {
                return UpdateAssetSelection(
                    apkName = it,
                    abi = abi,
                    checksumName = "$name.sha256"
                )
            }
        }

        val universalName = "luo-apps-$tag-universal.apk"
        val legacyName = "luo-apps-$tag.apk"
        val selectedUniversal = normalizedNames[universalName]
            ?: normalizedNames[legacyName]
            ?: error(
                "The latest release does not contain a recognized APK asset. " +
                    "Expected Luo-Apps-$tag-universal.apk or a device-specific ABI APK."
            )
        val checksumName = when {
            normalizedNames["$universalName.sha256"] != null -> "$universalName.sha256"
            normalizedNames["$legacyName.sha256"] != null -> "$legacyName.sha256"
            else -> null
        }
        return UpdateAssetSelection(
            apkName = selectedUniversal,
            abi = null,
            checksumName = checksumName
        )
    }
}
