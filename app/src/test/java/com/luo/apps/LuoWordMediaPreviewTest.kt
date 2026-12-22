package com.luo.apps

import java.io.File
import java.io.FileOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LuoWordMediaPreviewTest {
    @Test
    fun videoPreviewUsesLocalMediaAndUserInitiatedControls() {
        val html = LuoWordMediaPreview.mediaHtml("mp4", "clip.mp4")
        assertTrue(html.contains("<video controls playsinline"))
        assertTrue(html.contains("../source.mp4"))
        assertTrue(html.contains("media-src 'self'"))
        assertFalse(html.contains("https://"))
    }

    @Test
    fun imagePreviewUsesAContainedLocalImage() {
        val html = LuoWordMediaPreview.mediaHtml("png", "scan.png")
        assertTrue(html.contains("<img src=\"../source.png\""))
        assertTrue(html.contains("object-fit:contain"))
    }

    @Test
    fun zipPreviewListsEntriesWithoutExtractingThem() {
        val archive = File.createTempFile("luoword-preview-", ".zip")
        try {
            ZipOutputStream(FileOutputStream(archive)).use { zip ->
                zip.putNextEntry(ZipEntry("documents/notes.txt"))
                zip.write("private note".toByteArray())
                zip.closeEntry()
                zip.putNextEntry(ZipEntry("../unsafe-path.txt"))
                zip.write("still only listed".toByteArray())
                zip.closeEntry()
            }

            val html = LuoWordMediaPreview.archiveHtml(archive, "sample.zip")
            assertTrue(html.contains("documents/notes.txt"))
            assertTrue(html.contains("../unsafe-path.txt"))
            assertTrue(html.contains("nothing has been extracted"))
        } finally {
            archive.delete()
        }
    }

    @Test
    fun unsupportedArchiveFormatsShowMetadataOnly() {
        val file = File.createTempFile("luoword-preview-", ".rar")
        try {
            val html = LuoWordMediaPreview.archiveHtml(file, "sample.rar")
            assertTrue(html.contains("not extractable"))
            assertFalse(html.contains("<ul class=\"entries\">"))
        } finally {
            file.delete()
        }
    }
}
