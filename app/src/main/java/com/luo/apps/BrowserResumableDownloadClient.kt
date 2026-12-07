package com.luo.apps

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.BufferedInputStream
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.UUID
import kotlin.coroutines.coroutineContext

/**
 * Resumable HTTPS downloader. Partial bytes and their validator are persisted together;
 * a partial is appended only after the server confirms the exact Range offset.
 */
internal class BrowserResumableDownloadClient(
    private val downloadsDirectory: File,
    private val store: BrowserDownloadResumeStore,
    private val connectionFactory: (URL) -> HttpURLConnection = { it.openConnection() as HttpURLConnection },
    private val maxBytes: Long = BrowserDownloadClient.DEFAULT_MAX_BYTES
) {
    suspend fun download(
        id: String,
        url: String,
        suggestedFileName: String?,
        suggestedMimeType: String?,
        resume: BrowserDownloadResumeRecord? = null,
        onProgress: (written: Long, total: Long?) -> Unit
    ): BrowserDownloadResult = withContext(Dispatchers.IO) {
        require(id.matches(Regex("[A-Za-z0-9_-]{1,80}"))) { "Invalid download identifier." }
        require(maxBytes in 1..BrowserDownloadClient.DEFAULT_MAX_BYTES)
        if (!downloadsDirectory.exists() && !downloadsDirectory.mkdirs()) {
            throw IllegalStateException("Luo Browser could not create its downloads folder.")
        }
        require(downloadsDirectory.isDirectory) { "The downloads location is not a folder." }

        val partial = File(downloadsDirectory, ".$id.part")
        if (partial.canonicalFile.parentFile != downloadsDirectory.canonicalFile) {
            throw IllegalStateException("The partial download path is invalid.")
        }
        var record = resume
        if (record != null) {
            require(record.id == id && record.url == BrowserDownloadPolicy.validateHttpsUrl(url))
            if (!partial.isFile || partial.length() < record.bytesDownloaded) {
                partial.delete()
                store.remove(id)
                record = null
            } else if (partial.length() > record.bytesDownloaded) {
                // Bytes written after the last durable checkpoint are deliberately discarded.
                java.io.RandomAccessFile(partial, "rw").use { it.setLength(record.bytesDownloaded) }
            }
        } else {
            partial.delete()
            store.remove(id)
        }

        var connection: HttpURLConnection? = null
        var keepPartial = false
        var activeValidator: BrowserDownloadValidator? = record?.validator
        var activeName = record?.fileName ?: BrowserDownloadPolicy.safeFileName(suggestedFileName)
        var activeMime = record?.mimeType ?: BrowserDownloadPolicy.safeMimeType(suggestedMimeType)
        var total: Long? = record?.totalBytes
        var written = record?.bytesDownloaded ?: 0L
        try {
            var currentUrl = BrowserDownloadPolicy.validateHttpsUrl(url)
            var redirects = 0
            var retryWithoutRange = false
            var completedResponse = false
            while (!completedResponse) {
                coroutineContext.ensureActive()
                val offset = if (record != null && !retryWithoutRange) written else 0L
                val request = connectionFactory(URL(currentUrl)).apply {
                    instanceFollowRedirects = false
                    connectTimeout = 15_000
                    readTimeout = 30_000
                    requestMethod = "GET"
                    setRequestProperty("Accept", "*/*")
                    setRequestProperty("User-Agent", "LuoBrowser/1.0 (Android)")
                    if (offset > 0L) {
                        setRequestProperty("Range", "bytes=$offset-")
                        setRequestProperty("If-Range", activeValidator?.ifRangeValue()
                            ?: throw IllegalStateException("This partial download cannot be safely resumed."))
                    }
                }
                connection = request
                val status = request.responseCode
                if (status in setOf(301, 302, 303, 307, 308)) {
                    val location = request.getHeaderField("Location")
                    request.disconnect()
                    connection = null
                    if (location.isNullOrBlank() || redirects >= 5) {
                        throw IllegalStateException("The download redirect chain is invalid or too long.")
                    }
                    currentUrl = BrowserDownloadPolicy.resolveRedirect(currentUrl, location)
                    redirects++
                    continue
                }

                if (offset > 0L && status == 416 && !retryWithoutRange) {
                    request.disconnect()
                    connection = null
                    partial.delete()
                    store.remove(id)
                    record = null
                    written = 0L
                    total = null
                    activeValidator = null
                    retryWithoutRange = true
                    continue
                }
                if (status !in 200..299) {
                    throw IllegalStateException("The server returned HTTP $status for this download.")
                }

                val responseValidator = BrowserDownloadResumePolicy.validator(
                    request.getHeaderField("ETag"), request.getHeaderField("Last-Modified")
                )
                val responseName = BrowserDownloadPolicy.fileNameFromContentDisposition(request.getHeaderField("Content-Disposition"))
                if (responseName != null) activeName = responseName
                if (record == null || offset == 0L) {
                    activeMime = BrowserDownloadPolicy.safeMimeType(request.contentType?.substringBefore(';') ?: suggestedMimeType)
                }
                val responseLength = request.contentLengthLong.takeIf { it >= 0L }
                var append = false
                var expectedResponseBytes: Long? = responseLength

                if (offset > 0L && status == 206) {
                    val decision = BrowserDownloadResumePolicy.evaluate(
                        offset, status, request.getHeaderField("Content-Range"), responseLength,
                        activeValidator ?: BrowserDownloadValidator(),
                        request.getHeaderField("ETag"), request.getHeaderField("Last-Modified")
                    )
                    if (decision is BrowserResumeDecision.Continue) {
                        total = decision.totalBytes
                        expectedResponseBytes = decision.responseBytes
                        append = true
                    } else {
                        request.disconnect()
                        connection = null
                        partial.delete()
                        store.remove(id)
                        record = null
                        written = 0L
                        total = null
                        activeValidator = null
                        retryWithoutRange = true
                        continue
                    }
                } else if (offset > 0L && status == 200) {
                    // If-Range failed or the server ignored Range: this body is a full new representation.
                    java.io.RandomAccessFile(partial, "rw").use { it.setLength(0L) }
                    written = 0L
                    total = responseLength
                    activeValidator = responseValidator
                    append = false
                } else if (status == 206) {
                    throw IllegalStateException("The server returned partial content to a fresh download.")
                } else {
                    total = responseLength
                    activeValidator = responseValidator
                }

                val targetTotal = total
                if (targetTotal != null && (targetTotal > maxBytes || targetTotal < 0L)) {
                    throw IllegalStateException("This file is larger than the configured download limit.")
                }
                if (targetTotal != null && targetTotal > downloadsDirectory.usableSpace + written) {
                    throw IllegalStateException("There is not enough free space for this download.")
                }
                if (!append) {
                    // A new full response must start from a clean file.
                    java.io.RandomAccessFile(partial, "rw").use { it.setLength(0L) }
                    written = 0L
                }
                if (activeValidator != null) {
                    store.save(BrowserDownloadResumeRecord(
                        id, BrowserDownloadPolicy.validateHttpsUrl(url), activeName, activeMime,
                        written.coerceAtLeast(1L), total, activeValidator!!, System.currentTimeMillis()
                    ).takeIf { written > 0L } ?: BrowserDownloadResumeRecord(
                        id, BrowserDownloadPolicy.validateHttpsUrl(url), activeName, activeMime,
                        1L, total?.takeIf { it >= 1L }, activeValidator!!, System.currentTimeMillis()
                    ))
                }

                var nextCheckpoint = written + CHECKPOINT_BYTES
                BufferedInputStream(request.inputStream).use { input ->
                    FileOutputStream(partial, append).use { output ->
                        val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
                        var responseWritten = 0L
                        while (true) {
                            coroutineContext.ensureActive()
                            val count = input.read(buffer)
                            if (count < 0) break
                            responseWritten += count
                            written += count
                            if (written > maxBytes || (total != null && written > total!!)) {
                                throw IllegalStateException("The file exceeded its declared or configured size.")
                            }
                            output.write(buffer, 0, count)
                            if (written >= nextCheckpoint) {
                                output.fd.sync()
                                val validator = activeValidator
                                if (validator != null && written > 0L) {
                                    store.save(BrowserDownloadResumeRecord(
                                        id, BrowserDownloadPolicy.validateHttpsUrl(url), activeName, activeMime,
                                        written, total, validator, System.currentTimeMillis()
                                    ))
                                }
                                nextCheckpoint = written + CHECKPOINT_BYTES
                            }
                            onProgress(written, total)
                        }
                        output.fd.sync()
                        if (expectedResponseBytes != null && responseWritten != expectedResponseBytes) {
                            throw IllegalStateException("The download response ended before all expected bytes arrived.")
                        }
                    }
                }
                if (total != null && written != total) {
                    throw IllegalStateException("The downloaded file is incomplete.")
                }
                if (written <= 0L) throw IllegalStateException("The server returned an empty file.")
                val destination = uniqueDestination(activeName)
                if (!partial.renameTo(destination)) {
                    throw IllegalStateException("Luo Browser could not save the downloaded file.")
                }
                store.remove(id)
                keepPartial = false
                completedResponse = true
                return@withContext BrowserDownloadResult(destination, destination.name, activeMime, written, total)
            }
            throw IllegalStateException("The download could not be completed.")
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            keepPartial = BrowserDownloadResumePolicy.canKeepPartial(partial.length(), activeValidator)
            if (keepPartial) {
                val size = partial.length().coerceAtMost(maxBytes)
                store.save(BrowserDownloadResumeRecord(
                    id, BrowserDownloadPolicy.validateHttpsUrl(url), activeName, activeMime,
                    size, total?.takeIf { it >= size }, activeValidator!!, System.currentTimeMillis()
                ))
            }
            throw cancelled
        } catch (error: Exception) {
            // Keep a validator-backed partial after transient network failures; discard unsafe bytes.
            keepPartial = BrowserDownloadResumePolicy.canKeepPartial(partial.length(), activeValidator)
            if (keepPartial) {
                val size = partial.length().coerceAtMost(maxBytes)
                store.save(BrowserDownloadResumeRecord(
                    id, BrowserDownloadPolicy.validateHttpsUrl(url), activeName, activeMime,
                    size, total?.takeIf { it >= size }, activeValidator!!, System.currentTimeMillis()
                ))
            }
            throw error
        } finally {
            connection?.disconnect()
            if (!keepPartial) {
                partial.delete()
                if (partial.exists()) store.remove(id)
            }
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

    private companion object {
        const val CHECKPOINT_BYTES = 1024L * 1024L
    }
}
