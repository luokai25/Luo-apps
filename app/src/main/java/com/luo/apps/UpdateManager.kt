package com.luo.apps

import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.StatFs
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import org.json.JSONObject

data class ReleaseInfo(
    val version: String,
    val notes: String,
    val downloadUrl: String,
    val expectedDigest: String?,
    val checksumUrl: String?
)

object UpdateManager {
    private const val RELEASE_API = "https://api.github.com/repos/luokai25/Luo-apps/releases/latest"
    private const val CONNECT_TIMEOUT = 15000
    private const val READ_TIMEOUT = 120000

    fun check(context: Context): ReleaseInfo? {
        val connection = (URL(RELEASE_API).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = CONNECT_TIMEOUT
            readTimeout = 30000
            setRequestProperty("Accept", "application/vnd.github+json")
            setRequestProperty("User-Agent", "Luo-Apps-Android")
            setRequestProperty("X-GitHub-Api-Version", "2022-11-28")
        }
        try {
            if (connection.responseCode != HttpURLConnection.HTTP_OK) {
                error("Update service returned HTTP ${connection.responseCode}")
            }
            val release = JSONObject(connection.inputStream.bufferedReader().use { it.readText() })
            if (release.optBoolean("draft", false) || release.optBoolean("prerelease", false)) return null
            val tag = release.optString("tag_name").removePrefix("v").trim()
            if (tag.isBlank()) return null
            val current = context.packageManager.getPackageInfo(context.packageName, 0).versionName.orEmpty()
            if (compareVersions(tag, current) <= 0) return null

            val assets = release.optJSONArray("assets") ?: return null
            val apkExpectedName = "Luo-Apps-$tag.apk"
            var apkUrl: String? = null
            var digest: String? = null
            var checksumUrl: String? = null
            var fallbackApk: String? = null
            var fallbackDigest: String? = null
            for (index in 0 until assets.length()) {
                val asset = assets.optJSONObject(index) ?: continue
                val name = asset.optString("name")
                val url = asset.optString("browser_download_url")
                if (name.equals(apkExpectedName, ignoreCase = true)) {
                    apkUrl = url
                    digest = asset.optString("digest").takeIf { it.startsWith("sha256:") }?.removePrefix("sha256:")
                } else if (name.endsWith(".apk", ignoreCase = true) && fallbackApk == null) {
                    fallbackApk = url
                    fallbackDigest = asset.optString("digest").takeIf { it.startsWith("sha256:") }?.removePrefix("sha256:")
                } else if (name.equals("$apkExpectedName.sha256", ignoreCase = true) ||
                    name.equals("Luo-Apps-$tag.apk.sha256", ignoreCase = true)) {
                    checksumUrl = url
                }
            }
            if (apkUrl == null) {
                apkUrl = fallbackApk
                digest = fallbackDigest
            }
            if (apkUrl.isNullOrBlank()) error("The latest release does not contain a Luo Apps APK")
            return ReleaseInfo(tag, release.optString("body"), apkUrl, digest, checksumUrl)
        } finally {
            connection.disconnect()
        }
    }

    fun download(context: Context, release: ReleaseInfo): File {
        // FileProvider exposes this private files/updates directory to Android's installer.
        // Backup rules exclude the transient APKs while keeping them outside reclaimable cache.
        val folder = File(context.filesDir, "updates").apply {
            if (!exists() && !mkdirs()) error("Cannot create the update download folder")
        }
        val target = File(folder, "Luo-Apps-${release.version}.apk")
        val temporary = File(folder, "Luo-Apps-${release.version}.apk.part")
        if (temporary.exists() && !temporary.delete()) {
            error("Cannot clear an incomplete previous download")
        }

        val connection = (URL(release.downloadUrl).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = CONNECT_TIMEOUT
            readTimeout = READ_TIMEOUT
            instanceFollowRedirects = true
            setRequestProperty("User-Agent", "Luo-Apps-Android")
            setRequestProperty("Accept", "application/octet-stream")
            setRequestProperty("Cache-Control", "no-cache")
        }
        try {
            val response = connection.responseCode
            if (response != HttpURLConnection.HTTP_OK) error("APK server returned HTTP $response")
            val expectedLength = connection.contentLengthLong
            if (expectedLength > 0L) {
                val availableBytes = StatFs(folder.absolutePath).availableBytes
                val requiredBytes = expectedLength + 8L * 1024L * 1024L
                if (availableBytes < requiredBytes) {
                    error("Not enough free storage to download this update. Free up space and try again.")
                }
            }
            connection.inputStream.use { input ->
                temporary.outputStream().buffered().use { output ->
                    val buffer = ByteArray(64 * 1024)
                    while (true) {
                        val count = input.read(buffer)
                        if (count < 0) break
                        output.write(buffer, 0, count)
                    }
                    output.flush()
                }
            }
            if (!temporary.isFile || temporary.length() < 100_000L) {
                error("The downloaded APK is empty or incomplete")
            }
            if (expectedLength > 0 && temporary.length() != expectedLength) {
                error("The APK download was interrupted. Please retry.")
            }

            val expectedDigest = release.expectedDigest ?: release.checksumUrl?.let(::downloadChecksum)
            if (expectedDigest.isNullOrBlank() || !expectedDigest.matches(Regex("(?i)^[a-f0-9]{64}$"))) {
                error("A valid SHA-256 checksum could not be retrieved. The update was rejected.")
            }
            val actual = sha256(temporary)
            if (!actual.equals(expectedDigest.trim(), ignoreCase = true)) {
                error("APK integrity verification failed. The incomplete download was rejected.")
            }

            verifyPackage(context, temporary, release.version)
            if (target.exists() && !target.delete()) error("Cannot replace the previous update file")
            if (!temporary.renameTo(target)) {
                temporary.copyTo(target, overwrite = true)
                temporary.delete()
            }
            if (!target.isFile || target.length() < 100_000L) error("The verified APK could not be saved")
            return target
        } catch (error: Throwable) {
            temporary.delete()
            throw error
        } finally {
            connection.disconnect()
        }
    }

    private fun downloadChecksum(url: String): String? {
        val connection = (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = CONNECT_TIMEOUT
            readTimeout = 30000
            instanceFollowRedirects = true
            setRequestProperty("User-Agent", "Luo-Apps-Android")
        }
        return try {
            if (connection.responseCode != HttpURLConnection.HTTP_OK) return null
            val text = connection.inputStream.bufferedReader().use { it.readText() }
            Regex("(?i)\\b[a-f0-9]{64}\\b").find(text)?.value
        } finally {
            connection.disconnect()
        }
    }

    private fun verifyPackage(context: Context, apk: File, expectedVersion: String) {
        val archiveFlags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) PackageManager.GET_SIGNING_CERTIFICATES else PackageManager.GET_SIGNATURES
        val info = context.packageManager.getPackageArchiveInfo(apk.absolutePath, archiveFlags)
            ?: error("The downloaded file is not a valid Android package")
        if (info.packageName != context.packageName) error("This update belongs to a different application")
        if (compareVersions(info.versionName.orEmpty(), expectedVersion) != 0) {
            error("The downloaded APK version does not match the release version")
        }
        val installed = context.packageManager.getPackageInfo(context.packageName, archiveFlags)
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
        if (installedSigners.isEmpty() || newSigners.isEmpty() || installedSigners != newSigners) {
            error("The update signing certificate does not match this installation")
        }
    }

    private fun sha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(64 * 1024)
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
