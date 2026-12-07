package com.luo.apps

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BrowserLibraryStoreTest {
    private class MemoryStore : BrowserKeyValueStore {
        private val values = linkedMapOf<String, Any>()
        override fun getString(key: String): String? = values[key] as? String
        override fun getLong(key: String, defaultValue: Long): Long = values[key] as? Long ?: defaultValue
        override fun putString(key: String, value: String) { values[key] = value }
        override fun putLong(key: String, value: Long) { values[key] = value }
        override fun remove(key: String) { values.remove(key) }
        override fun keys(prefix: String): Set<String> = values.keys.filter { it.startsWith(prefix) }.toSet()
    }

    @Test fun recordsOnlyCanonicalHttpsVisits() {
        val library = BrowserLibraryStore(MemoryStore())
        assertNull(library.recordVisit("Unsafe", "http://example.com", 1))
        assertNull(library.recordVisit("Forged", "https://example.com ", 2))
        assertEquals(0, library.history().size)
        assertEquals("Example", library.recordVisit("Example", "https://example.com", 3)?.title)
    }

    @Test fun historyIsNewestFirstAndCanBeCleared() {
        val library = BrowserLibraryStore(MemoryStore())
        library.recordVisit("First", "https://one.example", 10)
        library.recordVisit("Second", "https://two.example", 20)
        assertEquals(listOf("Second", "First"), library.history().map { it.title })
        library.clearHistory()
        assertTrue(library.history().isEmpty())
    }

    @Test fun historyIsBounded() {
        val library = BrowserLibraryStore(MemoryStore(), maxHistoryEntries = 2)
        library.recordVisit("One", "https://one.example", 1)
        library.recordVisit("Two", "https://two.example", 2)
        library.recordVisit("Three", "https://three.example", 3)
        assertEquals(listOf("Three", "Two"), library.history().map { it.title })
    }

    @Test fun bookmarksAreDeduplicatedByCanonicalUrlAndRemovable() {
        val library = BrowserLibraryStore(MemoryStore())
        assertTrue(library.addBookmark("First", "https://example.com", 1))
        assertTrue(library.addBookmark("Renamed", "https://example.com", 2))
        assertTrue(library.isBookmarked("https://example.com"))
        assertEquals(1, library.bookmarks().size)
        assertEquals("Renamed", library.bookmarks().single().title)
        assertTrue(library.removeBookmark("https://example.com"))
        assertFalse(library.isBookmarked("https://example.com"))
    }

    @Test fun bookmarksRejectNonHttpsAndEnforceLimit() {
        val library = BrowserLibraryStore(MemoryStore(), maxBookmarks = 1)
        assertFalse(library.addBookmark("HTTP", "http://example.com", 1))
        assertTrue(library.addBookmark("One", "https://one.example", 2))
        assertFalse(library.addBookmark("Two", "https://two.example", 3))
    }

    @Test fun corruptRecordsAreIgnoredRatherThanCrashing() {
        val memory = MemoryStore()
        memory.putString("history.entry.00000000000000000001", "not-a-valid-record")
        val library = BrowserLibraryStore(memory)
        assertTrue(library.history().isEmpty())
    }
}
