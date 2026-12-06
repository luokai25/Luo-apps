package com.luo.apps

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class ZipSafetyTest {
    @Test fun normalizesWindowsSeparatorsAndDotSegments() {
        assertEquals(listOf("docs", "notes.txt"), normalizeZipEntryPath("docs\\\\.\\\\notes.txt"))
    }

    @Test fun allowsEmptyDirectoryRootEntry() {
        assertEquals(emptyList<String>(), normalizeZipEntryPath("folder/"))
    }

    @Test fun rejectsAbsolutePaths() {
        assertThrows(IllegalArgumentException::class.java) { normalizeZipEntryPath("/private/file.txt") }
    }

    @Test fun rejectsParentTraversal() {
        assertThrows(IllegalArgumentException::class.java) { normalizeZipEntryPath("images/../../secret.txt") }
    }

    @Test fun rejectsDrivePaths() {
        assertThrows(IllegalArgumentException::class.java) { normalizeZipEntryPath("C:\\\\Users\\\\file.txt") }
    }

    @Test fun rejectsControlCharacters() {
        assertThrows(IllegalArgumentException::class.java) { normalizeZipEntryPath("docs/bad\u0001name.txt") }
    }

    @Test fun rejectsExcessiveDepth() {
        val path = (1..65).joinToString("/") { "d$it" }
        assertThrows(IllegalArgumentException::class.java) { normalizeZipEntryPath(path) }
    }

    @Test fun rejectsOversizedSegment() {
        assertThrows(IllegalArgumentException::class.java) { normalizeZipEntryPath("a".repeat(256) + ".txt") }
    }
}
