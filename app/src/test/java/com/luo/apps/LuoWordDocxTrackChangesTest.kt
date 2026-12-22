package com.luo.apps

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream
import javax.xml.parsers.DocumentBuilderFactory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LuoWordDocxTrackChangesTest {
    private val wordNs = "http://schemas.openxmlformats.org/wordprocessingml/2006/main"

    @Test
    fun writesNativeInsertionAndDeletionMarkupForEditedParagraphs() {
        val original = docx(listOf("Alpha", "Old paragraph", "Keep this", "Removed paragraph"))
        val edited = docx(listOf("Alpha", "New paragraph", "Keep this", "Added paragraph"))
        val result = unzip(LuoWordDocxTrackChanges.apply(original, edited, "Kai"))
        val document = parse(result.getValue("word/document.xml"))
        val insertions = document.getElementsByTagNameNS(wordNs, "ins")
        val deletions = document.getElementsByTagNameNS(wordNs, "del")
        assertEquals(2, insertions.length)
        assertEquals(2, deletions.length)
        assertTrue(document.getElementsByTagNameNS(wordNs, "t").item(0).textContent == "Alpha")
        val deletedText = document.getElementsByTagNameNS(wordNs, "delText")
        assertEquals("Old paragraph", deletedText.item(0).textContent)
        assertEquals("Removed paragraph", deletedText.item(1).textContent)
        assertTrue(document.documentElement.textContent.contains("New paragraph"))
        assertTrue(document.documentElement.textContent.contains("Added paragraph"))
        assertEquals("Kai", (insertions.item(0) as org.w3c.dom.Element).getAttributeNS(wordNs, "author"))
        val settings = parse(result.getValue("word/settings.xml"))
        assertEquals(1, settings.getElementsByTagNameNS(wordNs, "trackRevisions").length)
    }

    @Test
    fun preservesArabicRtlMarkupInNativeTrackChanges() {
        fun rtlSource(text: String): ByteArray {
            val parts = unzip(docx(listOf(text))).toMutableMap()
            val xml = parts.getValue("word/document.xml").toString(Charsets.UTF_8)
                .replace("<w:pPr><w:jc", "<w:pPr><w:bidi/><w:jc")
                .replace("<w:rPr><w:b/></w:rPr>", "<w:rPr><w:rFonts w:cs=\"Traditional Arabic\"/><w:b/><w:bCs/><w:i/><w:iCs/><w:szCs w:val=\"28\"/><w:rtl/></w:rPr>")
            parts["word/document.xml"] = xml.toByteArray(Charsets.UTF_8)
            return zip(parts)
        }
        val original = rtlSource("النص القديم")
        val edited = rtlSource("النص الجديد")
        val result = unzip(LuoWordDocxTrackChanges.apply(original, edited, "Luo Word"))
        val document = parse(result.getValue("word/document.xml"))
        assertEquals(1, document.getElementsByTagNameNS(wordNs, "ins").length)
        assertEquals(1, document.getElementsByTagNameNS(wordNs, "del").length)
        assertEquals(2, document.getElementsByTagNameNS(wordNs, "bidi").length)
        assertEquals(2, document.getElementsByTagNameNS(wordNs, "rtl").length)
        assertEquals(2, document.getElementsByTagNameNS(wordNs, "szCs").length)
        assertEquals(2, document.getElementsByTagNameNS(wordNs, "bCs").length)
        assertEquals(2, document.getElementsByTagNameNS(wordNs, "iCs").length)
        assertTrue(document.documentElement.textContent.contains("النص الجديد"))
        assertTrue(document.documentElement.textContent.contains("النص القديم"))
    }

    @Test
    fun leavesUnchangedDocumentWithoutSpuriousRevisions() {
        val source = docx(listOf("Same paragraph", "Second paragraph"))
        val result = unzip(LuoWordDocxTrackChanges.apply(source, source))
        val document = parse(result.getValue("word/document.xml"))
        assertEquals(0, document.getElementsByTagNameNS(wordNs, "ins").length)
        assertEquals(0, document.getElementsByTagNameNS(wordNs, "del").length)
        assertEquals(1, parse(result.getValue("word/settings.xml"))
            .getElementsByTagNameNS(wordNs, "trackRevisions").length)
    }

    @Test
    fun recordsDeletionWhenTheLastParagraphIsRemoved() {
        val original = docx(listOf("Only paragraph"))
        val edited = docx(emptyList())
        val result = unzip(LuoWordDocxTrackChanges.apply(original, edited))
        val document = parse(result.getValue("word/document.xml"))
        assertEquals(1, document.getElementsByTagNameNS(wordNs, "del").length)
        assertEquals("Only paragraph", document.getElementsByTagNameNS(wordNs, "delText").item(0).textContent)
        val body = document.getElementsByTagNameNS(wordNs, "body").item(0) as org.w3c.dom.Element
        val children = (0 until body.childNodes.length).map { body.childNodes.item(it) }
            .filterIsInstance<org.w3c.dom.Element>()
        assertTrue(children.indexOfFirst { it.localName == "p" } < children.indexOfFirst { it.localName == "sectPr" })
    }

    @Test
    fun recordsInsertionIntoPreviouslyEmptyDocumentBody() {
        val original = docx(emptyList())
        val edited = docx(listOf("First paragraph"))
        val result = unzip(LuoWordDocxTrackChanges.apply(original, edited))
        val document = parse(result.getValue("word/document.xml"))
        assertEquals(1, document.getElementsByTagNameNS(wordNs, "ins").length)
        assertTrue(document.getElementsByTagNameNS(wordNs, "t").item(0).textContent == "First paragraph")
    }

    @Test
    fun preservesParagraphAndRunFormattingInsideRevisionWrappers() {
        val source = docx(listOf("Old"))
        val edited = docx(listOf("New"))
        val result = unzip(LuoWordDocxTrackChanges.apply(source, edited))
        val document = parse(result.getValue("word/document.xml"))
        assertEquals(2, document.getElementsByTagNameNS(wordNs, "rPr").length)
        assertEquals(2, document.getElementsByTagNameNS(wordNs, "pPr").length)
        assertEquals(1, document.getElementsByTagNameNS(wordNs, "delText").length)
    }

    private fun zip(entries: Map<String, ByteArray>): ByteArray = ByteArrayOutputStream().use { output ->
        ZipOutputStream(output).use { archive ->
            entries.forEach { (name, bytes) ->
                archive.putNextEntry(ZipEntry(name))
                archive.write(bytes)
                archive.closeEntry()
            }
        }
        output.toByteArray()
    }

    private fun docx(paragraphs: List<String>): ByteArray {
        val body = paragraphs.joinToString("") { text ->
            """<w:p><w:pPr><w:jc w:val="left"/></w:pPr><w:r><w:rPr><w:b/></w:rPr><w:t>$text</w:t></w:r></w:p>"""
        }
        val document = """<?xml version="1.0" encoding="UTF-8"?>
            <w:document xmlns:w="$wordNs"><w:body>$body<w:sectPr/></w:body></w:document>""".trimIndent()
        val settings = """<?xml version="1.0" encoding="UTF-8"?><w:settings xmlns:w="$wordNs"/>"""
        val types = """<?xml version="1.0" encoding="UTF-8"?>
            <Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types">
              <Default Extension="xml" ContentType="application/xml"/>
              <Default Extension="rels" ContentType="application/vnd.openxmlformats-package.relationships+xml"/>
              <Override PartName="/word/document.xml" ContentType="application/vnd.openxmlformats-officedocument.wordprocessingml.document.main+xml"/>
              <Override PartName="/word/settings.xml" ContentType="application/vnd.openxmlformats-officedocument.wordprocessingml.settings+xml"/>
            </Types>""".trimIndent()
        return ByteArrayOutputStream().use { output ->
            ZipOutputStream(output).use { zip ->
                mapOf(
                    "word/document.xml" to document,
                    "word/settings.xml" to settings,
                    "[Content_Types].xml" to types
                ).forEach { (name, xml) ->
                    zip.putNextEntry(ZipEntry(name))
                    zip.write(xml.toByteArray(Charsets.UTF_8))
                    zip.closeEntry()
                }
            }
            output.toByteArray()
        }
    }

    private fun unzip(bytes: ByteArray): Map<String, ByteArray> {
        val result = linkedMapOf<String, ByteArray>()
        ZipInputStream(ByteArrayInputStream(bytes)).use { zip ->
            while (true) {
                val entry = zip.nextEntry ?: break
                if (!entry.isDirectory) result[entry.name] = zip.readBytes()
                zip.closeEntry()
            }
        }
        return result
    }

    private fun parse(bytes: ByteArray) = DocumentBuilderFactory.newInstance().apply {
        isNamespaceAware = true
    }.newDocumentBuilder().parse(ByteArrayInputStream(bytes))
}
