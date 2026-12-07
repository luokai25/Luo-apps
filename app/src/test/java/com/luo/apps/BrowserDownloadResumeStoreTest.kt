package com.luo.apps

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BrowserDownloadResumeStoreTest {
    private class MemoryStore : BrowserKeyValueStore {
        val values = mutableMapOf<String, String>()
        override fun getString(key: String) = values[key]
        override fun getLong(key: String, defaultValue: Long) = defaultValue
        override fun putString(key: String, value: String) { values[key] = value }
        override fun putLong(key: String, value: Long) = Unit
        override fun remove(key: String) { values.remove(key) }
        override fun keys(prefix: String) = values.keys.filter { it.startsWith(prefix) }.toSet()
    }

    private fun record(id: String = "download-1", updatedAt: Long = 10L) = BrowserDownloadResumeRecord(
        id, "https://example.com/archive.zip", "archive.zip", "application/zip",
        500L, 2_000L, BrowserDownloadValidator(etag = "\"v1\""), updatedAt
    )

    @Test fun persistsAndRestoresValidatedResumeMetadata() {
        val store = BrowserDownloadResumeStore(MemoryStore())
        assertTrue(store.save(record()))
        assertEquals(record(), store.get("download-1"))
    }

    @Test fun rejectsUnsafeOrUnverifiableResumeRecords() {
        val store = BrowserDownloadResumeStore(MemoryStore())
        assertFalse(store.save(record().copy(url = "http://example.com/archive.zip")))
        assertFalse(store.save(record().copy(fileName = "../archive.zip")))
        assertFalse(store.save(record().copy(validator = BrowserDownloadValidator())))
        assertFalse(store.save(record().copy(totalBytes = 100L)))
    }

    @Test fun removesMalformedPersistedMetadata() {
        val memory = MemoryStore()
        memory.putString("download.resume.bad", "not-a-valid-record")
        val store = BrowserDownloadResumeStore(memory)
        assertNull(store.get("bad"))
        assertFalse(memory.values.containsKey("download.resume.bad"))
    }

    @Test fun boundsStoredResumeRecordsAndSupportsRemoval() {
        val store = BrowserDownloadResumeStore(MemoryStore(), maxRecords = 2)
        assertTrue(store.save(record("one", 1)))
        assertTrue(store.save(record("two", 2)))
        assertTrue(store.save(record("three", 3)))
        assertEquals(listOf("three", "two"), store.all().map { it.id })
        store.remove("two")
        assertEquals(listOf("three"), store.all().map { it.id })
    }
}
