package com.luo.apps

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class ZipSafetyTest {
    @Test fun normalizesWindowsSeparatorsAndDotSegments() {
        assertEquals(listOf("docs", "notes.txt"), normalizeZipEntryPath("docs\\.\\notes.txt"))
    }

    @Test fun allowsEmptyDirectoryRootEntry() {
        assertEquals(listOf("folder"), normalizeZipEntryPath("folder/"))
    }

    @Test fun rejectsAbsolutePaths() {
        assertThrows(IllegalArgumentException::class.java) { normalizeZipEntryPath("/private/file.txt") }
    }

    @Test fun rejectsParentTraversal() {
        assertThrows(IllegalArgumentException::class.java) { normalizeZipEntryPath("images/../../secret.txt") }
    }

    @Test fun rejectsDrivePaths() {
        assertThrows(IllegalArgumentException::class.java) { normalizeZipEntryPath("C:\\Users\\file.txt") }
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

    @Test fun previewStopsOnOversizedExpandedEntry() {
        val bytes = java.io.ByteArrayOutputStream()
        java.util.zip.ZipOutputStream(bytes).use { zip ->
            zip.putNextEntry(java.util.zip.ZipEntry("large.txt"))
            zip.write(ByteArray(1024 * 1024 + 1) { 65 })
            zip.closeEntry()
            zip.putNextEntry(java.util.zip.ZipEntry("must-not-be-read.txt"))
            zip.write("later".toByteArray())
            zip.closeEntry()
        }
        val preview = readZipEntryPreview(java.io.ByteArrayInputStream(bytes.toByteArray()))
        org.junit.Assert.assertTrue(preview.contains("large.txt"))
        org.junit.Assert.assertTrue(preview.contains("Preview stopped"))
        org.junit.Assert.assertFalse(preview.contains("must-not-be-read.txt"))
    }

    @Test fun previewLabelsUnsafeEntryNamesWithoutDisplayingThem() {
        val bytes = java.io.ByteArrayOutputStream()
        java.util.zip.ZipOutputStream(bytes).use { zip ->
            zip.putNextEntry(java.util.zip.ZipEntry("../private.txt"))
            zip.write("x".toByteArray())
            zip.closeEntry()
        }
        val preview = readZipEntryPreview(java.io.ByteArrayInputStream(bytes.toByteArray()))
        org.junit.Assert.assertTrue(preview.contains("[Unsafe path]"))
        org.junit.Assert.assertFalse(preview.contains("../private.txt"))
    }

    @Test fun rejectsDirectoryEntriesThatContainPayload() {
        val bytes = java.io.ByteArrayOutputStream()
        java.util.zip.ZipOutputStream(bytes).use { zip ->
            zip.putNextEntry(java.util.zip.ZipEntry("folder/"))
            zip.write("unexpected".toByteArray())
            zip.closeEntry()
        }
        java.util.zip.ZipInputStream(java.io.ByteArrayInputStream(bytes.toByteArray())).use { zip ->
            zip.nextEntry
            assertThrows(IllegalArgumentException::class.java) { requireZipDirectoryEntryEmpty(zip) }
        }
    }

    @Test fun boundedZipEntryReaderStopsAtExpandedByteLimit() {
        val bytes = java.io.ByteArrayOutputStream()
        java.util.zip.ZipOutputStream(bytes).use { zip ->
            zip.putNextEntry(java.util.zip.ZipEntry("large.xml"))
            zip.write(ByteArray(4096) { 65 })
            zip.closeEntry()
        }
        java.util.zip.ZipInputStream(java.io.ByteArrayInputStream(bytes.toByteArray())).use { zip ->
            zip.nextEntry
            assertThrows(IllegalArgumentException::class.java) { readZipEntryLimited(zip, 32) }
        }
    }

    @Test fun uniqueZipNamesResolveDuplicatesWithoutLosingExtensions() {
        val used = mutableSetOf<String>()
        assertEquals("photo.jpg", uniqueZipEntryName("photo.jpg", used))
        assertEquals("photo (2).jpg", uniqueZipEntryName("photo.jpg", used))
        assertEquals("PHOTO (3).JPG", uniqueZipEntryName("PHOTO.JPG", used))
        assertEquals("README (2)", uniqueZipEntryName("README", used))
    }

    @Test fun uniqueZipNamesRejectTraversalAndNestedPaths() {
        val used = mutableSetOf<String>()
        assertThrows(IllegalArgumentException::class.java) {
            uniqueZipEntryName("../secret.txt", used)
        }
        assertThrows(IllegalArgumentException::class.java) {
            uniqueZipEntryName("folder/file.txt", used)
        }
        assertThrows(IllegalArgumentException::class.java) {
            uniqueZipEntryName("C:\\private.txt", used)
        }
    }

}
