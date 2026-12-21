package com.luo.apps

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.BufferedInputStream
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL
import java.util.UUID
import kotlin.coroutines.coroutineContext

internal data class BrowserDownloadResult(
    val file: File,
    val fileName: String,
    val mimeType: String,
    val bytesWritten: Long,
    val totalBytes: Long?
)

/** HTTPS-only downloader that validates every redirect and never forwards browser credentials. */
internal class BrowserDownloadClient(
    private val downloadsDirectory: File,
    private val connectionFactory: (URL) -> HttpURLConnection = { it.openConnection() as HttpURLConnection },
    private val maxBytes: Long = DEFAULT_MAX_BYTES,
    private val maxRedirects: Int = MAX_REDIRECTS
) {
    suspend fun download(
        initialUrl: String,
        suggestedFileName: String?,
        suggestedMimeType: String?,
        onProgress: (written: Long, total: Long?) -> Unit
    ): BrowserDownloadResult = withContext(Dispatchers.IO) {
        require(maxBytes > 0L)
        require(maxRedirects in 0..10)
        if (!downloadsDirectory.exists() && !downloadsDirectory.mkdirs()) {
            throw IllegalStateException("Luo Browser could not create its downloads folder.")
        }
        if (!downloadsDirectory.isDirectory) throw IllegalStateException("The downloads location is not a folder.")

        var currentUrl = BrowserDownloadPolicy.validateHttpsUrl(initialUrl)
        var response: HttpURLConnection? = null
        var partial: File? = null
        try {
            var redirectCount = 0
            while (true) {
                coroutineContext.ensureActive()
                val connection = connectionFactory(URL(currentUrl)).apply {
                    instanceFollowRedirects = false
                    connectTimeout = CONNECT_TIMEOUT_MS
                    readTimeout = READ_TIMEOUT_MS
                    requestMethod = "GET"
                    setRequestProperty("Accept", "*/*")
                    setRequestProperty("User-Agent", USER_AGENT)
                }
                response = connection
                val status = connection.responseCode
                if (status in REDIRECT_CODES) {
                    val location = connection.getHeaderField("Location")
                    connection.disconnect()
                    response = null
                    if (location.isNullOrBlank() || redirectCount >= maxRedirects) {
                        throw IllegalStateException("The download redirect chain is invalid or too long.")
                    }
                    currentUrl = BrowserDownloadPolicy.resolveRedirect(currentUrl, location)
                    redirectCount++
                    continue
                }
                if (status !in 200..299) throw IllegalStateException("The server returned HTTP $status for this download.")

                val declaredLength = connection.contentLengthLong.takeIf { it >= 0L }
                if (declaredLength != null && declaredLength > downloadsDirectory.usableSpace) {
                    throw IllegalStateException("There is not enough free space for this download.")
                }
                if (declaredLength != null && declaredLength > maxBytes) {
                    throw IllegalStateException("This file is larger than the configured download limit.")
                }
                val responseName = BrowserDownloadPolicy.fileNameFromContentDisposition(connection.getHeaderField("Content-Disposition"))
                val fileName = BrowserDownloadPolicy.safeFileName(
                    responseName ?: suggestedFileName ?: currentUrl.substringAfterLast('/').substringBefore('?')
                )
                val mimeType = BrowserDownloadPolicy.safeMimeType(connection.contentType?.substringBefore(';') ?: suggestedMimeType)
                val destination = uniqueDestination(fileName)
                partial = File(downloadsDirectory, ".${destination.name}.${UUID.randomUUID()}.part")

                var written = 0L
                BufferedInputStream(connection.inputStream).use { input ->
                    FileOutputStream(partial).use { output ->
                        val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
                        while (true) {
                            coroutineContext.ensureActive()
                            val count = readStreamChunkSafely(input, buffer)
                            if (count < 0) break
                            written += count
                            if (written > maxBytes) throw IllegalStateException("The file exceeded the configured download limit.")
                            output.write(buffer, 0, count)
                            onProgress(written, declaredLength)
                        }
                        output.fd.sync()
                    }
                }
                if (declaredLength != null && written != declaredLength) {
                    throw IllegalStateException("The download ended before the complete file arrived.")
                }
                if (written == 0L) throw IllegalStateException("The server returned an empty file.")
                if (!partial.renameTo(destination)) throw IllegalStateException("Luo Browser could not save the downloaded file.")
                partial = null
                return@withContext BrowserDownloadResult(destination, destination.name, mimeType, written, declaredLength)
            }
            throw IllegalStateException("The download could not be completed.")
        } finally {
            response?.disconnect()
            partial?.delete()
        }
    }

    private fun uniqueDestination(fileName: String): File {
        val dot = fileName.lastIndexOf('.')
        val stem = if (dot > 0) fileName.substring(0, dot) else fileName
        val extension = if (dot > 0) fileName.substring(dot) else ""
        var candidate = File(downloadsDirectory, fileName)
        var suffix = 1
        while (candidate.exists()) {
            candidate = File(downloadsDirectory, "${stem.take(90)} ($suffix)$extension")
            suffix++
        }
        return candidate
    }

    companion object {
        private const val CONNECT_TIMEOUT_MS = 15_000
        private const val READ_TIMEOUT_MS = 30_000
        private const val USER_AGENT = "LuoBrowser/1.0 (Android)"
        private const val MAX_REDIRECTS = 5
        private val REDIRECT_CODES = setOf(301, 302, 303, 307, 308)
        const val DEFAULT_MAX_BYTES = 512L * 1024L * 1024L
    }
}

internal object BrowserDownloadPolicy {
    fun validateHttpsUrl(raw: String): String {
        val uri = try { URI(raw) } catch (_: Exception) { throw IllegalArgumentException("The download address is invalid.") }
        if (!uri.scheme.equals("https", true) || uri.host.isNullOrBlank() || uri.rawUserInfo != null ||
            uri.port == 0 || uri.port > 65535 || raw.any { it.isISOControl() } || raw.contains('\\')
        ) throw IllegalArgumentException("Only valid HTTPS download addresses are allowed.")
        return uri.toASCIIString()
    }

    fun resolveRedirect(currentUrl: String, location: String): String {
        val resolved = try { URI(currentUrl).resolve(location).toASCIIString() } catch (_: Exception) {
            throw IllegalStateException("The server returned an invalid download redirect.")
        }
        return try { validateHttpsUrl(resolved) } catch (_: IllegalArgumentException) {
            throw IllegalStateException("An insecure or invalid download redirect was blocked.")
        }
    }

    fun fileNameFromContentDisposition(header: String?): String? {
        if (header.isNullOrBlank() || header.length > 4096) return null
        val extended = Regex("(?i)(?:^|;)\\s*filename\\*\\s*=\\s*UTF-8''([^;]+)").find(header)?.groupValues?.get(1)
        if (!extended.isNullOrBlank()) {
            val decoded = runCatching {
                java.net.URLDecoder.decode(extended.replace("+", "%2B"), Charsets.UTF_8.name())
            }.getOrNull()
            if (!decoded.isNullOrBlank()) return safeFileName(decoded)
        }
        val match = Regex("(?i)(?:^|;)\\s*filename\\s*=\\s*(?:\"([^\"]*)\"|([^;]*))").find(header) ?: return null
        return safeFileName(match.groupValues[1].ifBlank { match.groupValues[2].trim() })
    }

    fun safeFileName(raw: String?): String {
        val cleaned = (raw ?: "download")
            .substringAfterLast('/')
            .substringAfterLast('\\')
            .map {
                if (it.isISOControl() || Character.getType(it) == Character.FORMAT.toInt() || it in "<>:\"|?*") '_' else it
            }
            .joinToString("")
            .trim().trim('.').take(120)
        return cleaned.ifBlank { "download" }
    }

    fun safeMimeType(raw: String?): String {
        val value = raw?.trim()?.substringBefore(';')?.lowercase()
        return if (value != null && value.length <= 127 &&
            Regex("^[a-z0-9][a-z0-9!#$&^_.+-]{0,62}/[a-z0-9][a-z0-9!#$&^_.+-]{0,62}$").matches(value)
        ) value else "application/octet-stream"
    }
}
