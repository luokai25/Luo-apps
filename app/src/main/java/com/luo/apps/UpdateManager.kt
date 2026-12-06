package com.luo.apps

import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import org.json.JSONObject

data class ReleaseInfo(
    val version: String,
    val notes: String,
    val downloadUrl: String,
    val expectedDigest: String?
)

object UpdateManager {
    private const val RELEASE_API = "https://api.github.com/repos/luokai25/Luo-apps/releases/latest"
    private const val CONNECT_TIMEOUT = 12000
    private const val READ_TIMEOUT = 20000

    fun check(context: Context): ReleaseInfo? {
        val connection = (URL(RELEASE_API).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = CONNECT_TIMEOUT
            readTimeout = READ_TIMEOUT
            setRequestProperty("Accept", "application/vnd.github+json")
            setRequestProperty("User-Agent", "Luo-Apps-Android")
            setRequestProperty("X-GitHub-Api-Version", "2022-11-28")
        }
        try {
            if (connection.responseCode != HttpURLConnection.HTTP_OK) return null
            val release = JSONObject(connection.inputStream.bufferedReader().use { it.readText() })
            if (release.optBoolean("draft", false) || release.optBoolean("prerelease", false)) return null
            val tag = release.optString("tag_name").removePrefix("v").trim()
            if (tag.isBlank()) return null
            val current = context.packageManager.getPackageInfo(context.packageName, 0).versionName.orEmpty()
            if (compareVersions(tag, current) <= 0) return null

            val assets = release.optJSONArray("assets") ?: return null
            var apkUrl: String? = null
            var digest: String? = null
            for (index in 0 until assets.length()) {
                val asset = assets.optJSONObject(index) ?: continue
                val name = asset.optString("name")
                if (name.endsWith(".apk", ignoreCase = true)) {
                    apkUrl = asset.optString("browser_download_url")
                    digest = asset.optString("digest").takeIf { it.startsWith("sha256:") }?.removePrefix("sha256:")
                    break
                }
            }
            if (apkUrl.isNullOrBlank()) return null
            return ReleaseInfo(tag, release.optString("body"), apkUrl, digest)
        } finally {
            connection.disconnect()
        }
    }

    fun download(context: Context, release: ReleaseInfo): File {
        val folder = File(context.cacheDir, "updates").apply { mkdirs() }
        val target = File(folder, "LuoApps-${release.version}.apk")
        val connection = (URL(release.downloadUrl).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = CONNECT_TIMEOUT
            readTimeout = 60000
            instanceFollowRedirects = true
            setRequestProperty("User-Agent", "Luo-Apps-Android")
            setRequestProperty("Accept", "application/octet-stream")
        }
        try {
            if (connection.responseCode != HttpURLConnection.HTTP_OK) {
                error("GitHub returned HTTP ${connection.responseCode}")
            }
            val temporary = File(folder, "update.tmp")
            connection.inputStream.use { input ->
                temporary.outputStream().use { output -> input.copyTo(output) }
            }
            if (!temporary.exists() || temporary.length() < 1024) {
                temporary.delete()
                error("The downloaded APK is empty or incomplete")
            }
            release.expectedDigest?.let { expected ->
                val actual = sha256(temporary)
                if (!actual.equals(expected, ignoreCase = true)) {
                    temporary.delete()
                    error("APK integrity verification failed")
                }
            }
            if (target.exists()) target.delete()
            if (!temporary.renameTo(target)) {
                temporary.copyTo(target, overwrite = true)
                temporary.delete()
            }
            verifyPackage(context, target)
            return target
        } finally {
            connection.disconnect()
        }
    }

    private fun verifyPackage(context: Context, apk: File) {
        val info = context.packageManager.getPackageArchiveInfo(apk.absolutePath, PackageManager.GET_SIGNING_CERTIFICATES)
            ?: error("The downloaded file is not a valid Android package")
        if (info.packageName != context.packageName) error("This update belongs to a different application")
        val installed = context.packageManager.getPackageInfo(
            context.packageName,
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) PackageManager.GET_SIGNING_CERTIFICATES else PackageManager.GET_SIGNATURES
        )
        val installedSigners: Set<String>
        val newSigners: Set<String>
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            installedSigners = installed.signingInfo?.apkContentsSigners?.map { it.toCharsString() }?.toSet().orEmpty()
            newSigners = info.signingInfo?.apkContentsSigners?.map { it.toCharsString() }?.toSet().orEmpty()
        } else {
            @Suppress("DEPRECATION")
            installedSigners = installed.signatures?.map { it.toCharsString() }?.toSet().orEmpty()
            @Suppress("DEPRECATION")
            newSigners = info.signatures?.map { it.toCharsString() }?.toSet().orEmpty()
        }
        if (installedSigners.isNotEmpty() && newSigners.isNotEmpty() && installedSigners != newSigners) {
            error("The update signature does not match this installation")
        }
    }

    private fun sha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(8192)
            while (true) {
                val read = input.read(buffer)
                if (read < 0) break
                digest.update(buffer, 0, read)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    private fun compareVersions(left: String, right: String): Int {
        val a = left.split(".", "-", "+").map { it.toIntOrNull() ?: 0 }
        val b = right.split(".", "-", "+").map { it.toIntOrNull() ?: 0 }
        for (i in 0 until maxOf(a.size, b.size)) {
            val diff = (a.getOrElse(i) { 0 }).compareTo(b.getOrElse(i) { 0 })
            if (diff != 0) return diff
        }
        return 0
    }
}
