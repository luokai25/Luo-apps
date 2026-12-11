package com.luo.apps

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import kotlin.io.path.createTempDirectory

class BrowserResumableDownloadClientTest {
    private class MemoryStore : BrowserKeyValueStore {
        private val values = mutableMapOf<String, String>()
        override fun getString(key: String) = values[key]
        override fun getLong(key: String, defaultValue: Long) = defaultValue
        override fun putString(key: String, value: String) { values[key] = value }
        override fun putLong(key: String, value: Long) = Unit
        override fun remove(key: String) { values.remove(key) }
        override fun keys(prefix: String) = values.keys.filter { it.startsWith(prefix) }.toSet()
    }

    private class FakeConnection(url: URL, private val status: Int, private val body: InputStream,
        private val headers: Map<String, String>) : HttpURLConnection(url) {
        val requestHeaders = mutableMapOf<String, String>()
        override fun connect() = Unit
        override fun disconnect() = Unit
        override fun usingProxy() = false
        override fun getResponseCode() = status
        override fun getInputStream() = body
        override fun getHeaderField(name: String): String? =
            headers.entries.firstOrNull { it.key.equals(name, true) }?.value
        override fun getContentType(): String? = getHeaderField("Content-Type")
        override fun setRequestProperty(key: String, value: String) { requestHeaders[key] = value }
        override fun getRequestProperty(key: String): String? = requestHeaders[key]
    }

    @Test fun interruptedTransferCanResumeOnlyAtValidatedByteOffset() = runBlocking {
        val directory = createTempDirectory(prefix = "luo-resume-test").toFile()
        try {
            val storage = MemoryStore()
            val store = BrowserDownloadResumeStore(storage)
            val first = FakeConnection(URL("https://example.com/file.bin"), 200,
                object : InputStream() {
                    private var sent = false
                    override fun read(): Int {
                        if (!sent) { sent = true; return 'a'.code }
                        throw IOException("simulated network interruption")
                    }
                    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
                        if (!sent) {
                            sent = true
                            buffer[offset] = 'a'.code.toByte()
                            buffer[offset + 1] = 'b'.code.toByte()
                            buffer[offset + 2] = 'c'.code.toByte()
                            return 3
                        }
                        throw IOException("simulated network interruption")
                    }
                },
                mapOf("Content-Length" to "6", "ETag" to "\"version-1\"", "Content-Type" to "application/octet-stream"))
            val firstClient = BrowserResumableDownloadClient(directory, store, { first })
            try {
                firstClient.download("resume-1", "https://example.com/file.bin", "file.bin", "application/octet-stream") { _, _ -> }
                throw AssertionError("The simulated interruption should fail the first transfer.")
            } catch (expected: IOException) {
                // The verified partial and its ETag should remain available.
            }
            val saved = store.get("resume-1")
            assertNotNull(saved)
            assertEquals(3L, saved!!.bytesDownloaded)

            val second = FakeConnection(URL("https://example.com/file.bin"), 206,
                ByteArrayInputStream("def".toByteArray()),
                mapOf("Content-Length" to "3", "Content-Range" to "bytes 3-5/6",
                    "ETag" to "\"version-1\"", "Content-Type" to "application/octet-stream"))
            val secondClient = BrowserResumableDownloadClient(directory, store, { second })
            val result = secondClient.download("resume-1", saved.url, saved.fileName, saved.mimeType, saved) { _, _ -> }
            assertEquals("bytes=3-", second.requestHeaders["Range"])
            assertEquals("\"version-1\"", second.requestHeaders["If-Range"])
            assertEquals("abcdef", result.file.readText())
            assertTrue(store.get("resume-1") == null)
        } finally {
            directory.deleteRecursively()
        }
    }

    @Test fun serverReturning200DuringResumeReplacesOldPartial() = runBlocking {
        val directory = createTempDirectory(prefix = "luo-resume-200").toFile()
        try {
            val storage = MemoryStore()
            val store = BrowserDownloadResumeStore(storage)
            val id = "resume-200"
            File(directory, ".$id.part").writeText("old")
            val saved = BrowserDownloadResumeRecord(id, "https://example.com/file.bin", "file.bin",
                "application/octet-stream", 3L, 6L, BrowserDownloadValidator(etag = "\"old\""), 1L)
            assertTrue(store.save(saved))
            val response = FakeConnection(URL(saved.url), 200, ByteArrayInputStream("fresh".toByteArray()),
                mapOf("Content-Length" to "5", "ETag" to "\"new\"", "Content-Type" to "application/octet-stream"))
            val result = BrowserResumableDownloadClient(directory, store, { response })
                .download(id, saved.url, saved.fileName, saved.mimeType, saved) { _, _ -> }
            assertEquals("bytes=3-", response.requestHeaders["Range"])
            assertEquals("fresh", result.file.readText())
            assertTrue(store.get(id) == null)
        } finally {
            directory.deleteRecursively()
        }
    }

    @Test fun rangeNotSatisfiableRestartsWithFreshRequest() = runBlocking {
        val directory = createTempDirectory(prefix = "luo-resume-416").toFile()
        try {
            val storage = MemoryStore()
            val store = BrowserDownloadResumeStore(storage)
            val id = "resume-416"
            File(directory, ".$id.part").writeText("old")
            val saved = BrowserDownloadResumeRecord(id, "https://example.com/file.bin", "file.bin",
                "application/octet-stream", 3L, 6L, BrowserDownloadValidator(etag = "\"old\""), 1L)
            assertTrue(store.save(saved))
            val rangeResponse = FakeConnection(URL(saved.url), 416, ByteArrayInputStream(ByteArray(0)),
                mapOf("Content-Range" to "bytes */2"))
            val freshResponse = FakeConnection(URL(saved.url), 200, ByteArrayInputStream("new".toByteArray()),
                mapOf("Content-Length" to "3", "ETag" to "\"new\"", "Content-Type" to "application/octet-stream"))
            val responses = mutableListOf(rangeResponse, freshResponse)
            val result = BrowserResumableDownloadClient(directory, store, { responses.removeAt(0) })
                .download(id, saved.url, saved.fileName, saved.mimeType, saved) { _, _ -> }
            assertEquals("bytes=3-", rangeResponse.requestHeaders["Range"])
            assertTrue(freshResponse.requestHeaders["Range"] == null)
            assertEquals("new", result.file.readText())
            assertTrue(store.get(id) == null)
        } finally {
            directory.deleteRecursively()
        }
    }

}
