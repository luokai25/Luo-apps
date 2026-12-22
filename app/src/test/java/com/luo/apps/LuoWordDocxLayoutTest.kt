package com.luo.apps

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream
import javax.xml.parsers.DocumentBuilderFactory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LuoWordDocxLayoutTest {
    private val wordNs = "http://schemas.openxmlformats.org/wordprocessingml/2006/main"

    @Test
    fun appliesMarginsSpacingHeaderFooterAndPageNumbers() {
        val settings = LuoWordLayoutSettings(
            marginTopMm = 25.4,
            marginRightMm = 20.0,
            marginBottomMm = 18.0,
            marginLeftMm = 22.0,
            paragraphBeforePt = 6.0,
            paragraphAfterPt = 8.0,
            lineSpacing = 1.5,
            headerText = "Quarterly Report",
            footerText = "Internal",
            pageNumbers = true
        )
        val result = LuoWordDocxLayoutEditor.apply(minimalDocx(), settings)
        val entries = unzip(result)
        val document = parse(entries.getValue("word/document.xml"))
        val paragraph = document.getElementsByTagNameNS(wordNs, "p").item(0) as org.w3c.dom.Element
        val spacing = paragraph.getElementsByTagNameNS(wordNs, "spacing").item(0) as org.w3c.dom.Element
        assertEquals("120", spacing.getAttributeNS(wordNs, "before"))
        assertEquals("160", spacing.getAttributeNS(wordNs, "after"))
        assertEquals("360", spacing.getAttributeNS(wordNs, "line"))
        assertEquals("auto", spacing.getAttributeNS(wordNs, "lineRule"))

        val margins = document.getElementsByTagNameNS(wordNs, "pgMar").item(0) as org.w3c.dom.Element
        assertEquals("1440", margins.getAttributeNS(wordNs, "top"))
        assertEquals("1247", margins.getAttributeNS(wordNs, "left"))
        assertEquals("1020", margins.getAttributeNS(wordNs, "bottom"))
        assertTrue(document.getElementsByTagNameNS(wordNs, "headerReference").length > 0)
        assertTrue(document.getElementsByTagNameNS(wordNs, "footerReference").length > 0)

        val header = parse(entries.getValue("word/header1.xml"))
        val footer = parse(entries.getValue("word/footer1.xml"))
        assertTrue(header.documentElement.textContent.contains("Quarterly Report"))
        assertTrue(footer.documentElement.textContent.contains("Internal"))
        assertTrue(footer.getElementsByTagNameNS(wordNs, "instrText").item(0).textContent.contains("PAGE"))
        assertNotNull(entries["[Content_Types].xml"])
    }

    @Test
    fun applyingSameLayoutTwiceDoesNotDuplicateManagedHeaderOrFooter() {
        val settings = LuoWordLayoutSettings(
            headerText = "Luo Word",
            footerText = "Confidential",
            pageNumbers = true
        )
        val once = LuoWordDocxLayoutEditor.apply(minimalDocx(), settings)
        val twice = LuoWordDocxLayoutEditor.apply(once, settings)
        val entries = unzip(twice)
        val header = parse(entries.getValue("word/header1.xml"))
        val footer = parse(entries.getValue("word/footer1.xml"))
        assertEquals(1, header.getElementsByTagNameNS(wordNs, "bookmarkStart").length)
        assertEquals(1, footer.getElementsByTagNameNS(wordNs, "bookmarkStart").length)
        assertEquals(1, footer.getElementsByTagNameNS(wordNs, "instrText").length)
    }

    @Test
    fun preservesManagedHeaderAndFooterWhenOtherLayoutFieldsAreEdited() {
        val withHeader = LuoWordDocxLayoutEditor.apply(
            minimalDocx(),
            LuoWordLayoutSettings(headerText = "Quarterly", footerText = "Internal", pageNumbers = true)
        )
        val spacingOnly = LuoWordDocxLayoutEditor.apply(
            withHeader,
            LuoWordLayoutSettings(paragraphAfterPt = 8.0)
        )
        val preserved = unzip(spacingOnly)
        assertTrue(preserved.keys.any { it.startsWith("word/header") && it.endsWith(".xml") })
        assertTrue(preserved.keys.any { it.startsWith("word/footer") && it.endsWith(".xml") })
        val cleared = LuoWordDocxLayoutEditor.apply(
            spacingOnly,
            LuoWordLayoutSettings(clearHeader = true, clearFooter = true)
        )
        val clearedParts = unzip(cleared)
        val document = parse(clearedParts.getValue("word/document.xml"))
        val sectionCount = document.getElementsByTagNameNS(wordNs, "sectPr").length
        assertEquals(sectionCount, document.getElementsByTagNameNS(wordNs, "headerReference").length)
        assertEquals(sectionCount, document.getElementsByTagNameNS(wordNs, "footerReference").length)
        val headerPath = clearedParts.keys.first { it.startsWith("word/header") && it.endsWith(".xml") }
        val footerPath = clearedParts.keys.first { it.startsWith("word/footer") && it.endsWith(".xml") }
        val header = parse(clearedParts.getValue(headerPath))
        val footer = parse(clearedParts.getValue(footerPath))
        assertEquals(0, header.getElementsByTagNameNS(wordNs, "bookmarkStart").length)
        assertEquals(0, footer.getElementsByTagNameNS(wordNs, "bookmarkStart").length)
    }

    @Test
    fun appliesIndependentSectionAndParagraphLayoutControls() {
        val result = LuoWordDocxLayoutEditor.apply(
            minimalDocx(),
            LuoWordLayoutSettings(
                sectionIndex = 2,
                paragraphIndex = 2,
                marginTopMm = 25.4,
                pageWidthMm = 210.0,
                pageHeightMm = 297.0,
                pageOrientation = "portrait",
                paragraphAlignment = "center",
                indentLeftPt = 18.0,
                firstLineIndentPt = 12.0,
                keepWithNext = true,
                pageBreakBefore = true,
                widowControl = false
            )
        )
        val document = parse(unzip(result).getValue("word/document.xml"))
        val sections = document.getElementsByTagNameNS(wordNs, "sectPr")
        assertEquals(2, sections.length)
        val firstSection = sections.item(0) as org.w3c.dom.Element
        val secondSection = sections.item(1) as org.w3c.dom.Element
        assertEquals(0, firstSection.getElementsByTagNameNS(wordNs, "pgMar").length)
        assertEquals("1440", (secondSection.getElementsByTagNameNS(wordNs, "pgMar").item(0) as org.w3c.dom.Element)
            .getAttributeNS(wordNs, "top"))
        val pageSize = secondSection.getElementsByTagNameNS(wordNs, "pgSz").item(0) as org.w3c.dom.Element
        assertEquals("portrait", pageSize.getAttributeNS(wordNs, "orient"))
        assertEquals("11906", pageSize.getAttributeNS(wordNs, "w"))
        val paragraphs = document.getElementsByTagNameNS(wordNs, "p")
        val first = paragraphs.item(0) as org.w3c.dom.Element
        val second = paragraphs.item(1) as org.w3c.dom.Element
        assertEquals(0, first.getElementsByTagNameNS(wordNs, "jc").length)
        val pPr = second.getElementsByTagNameNS(wordNs, "pPr").item(0) as org.w3c.dom.Element
        assertEquals("center", (pPr.getElementsByTagNameNS(wordNs, "jc").item(0) as org.w3c.dom.Element)
            .getAttributeNS(wordNs, "val"))
        val indent = pPr.getElementsByTagNameNS(wordNs, "ind").item(0) as org.w3c.dom.Element
        assertEquals("360", indent.getAttributeNS(wordNs, "left"))
        assertEquals("240", indent.getAttributeNS(wordNs, "firstLine"))
        assertEquals(1, pPr.getElementsByTagNameNS(wordNs, "keepNext").length)
        assertEquals(1, pPr.getElementsByTagNameNS(wordNs, "pageBreakBefore").length)
        assertEquals("false", (pPr.getElementsByTagNameNS(wordNs, "widowControl").item(0) as org.w3c.dom.Element)
            .getAttributeNS(wordNs, "val"))
    }

    @Test
    fun landscapeOrientationNormalizesExplicitPortraitDimensions() {
        val result = LuoWordDocxLayoutEditor.apply(
            minimalDocx(),
            LuoWordLayoutSettings(pageWidthMm = 210.0, pageHeightMm = 297.0, pageOrientation = "landscape")
        )
        val document = parse(unzip(result).getValue("word/document.xml"))
        val pageSize = document.getElementsByTagNameNS(wordNs, "pgSz").item(0) as org.w3c.dom.Element
        assertEquals("16838", pageSize.getAttributeNS(wordNs, "w"))
        assertEquals("11906", pageSize.getAttributeNS(wordNs, "h"))
        assertEquals("landscape", pageSize.getAttributeNS(wordNs, "orient"))
    }

    @Test
    fun preservesArabicRightToLeftParagraphContentAndProperties() {
        val source = minimalDocx()
        val entries = unzip(source).toMutableMap()
        val xml = entries.getValue("word/document.xml").toString(Charsets.UTF_8)
            .replaceFirst("<w:sectPr>", "<w:bidi/><w:sectPr>")
            .replace("<w:r><w:t>Original paragraph</w:t></w:r>",
                "<w:r><w:rPr><w:rFonts w:ascii=\"Arial\" w:cs=\"Traditional Arabic\"/><w:bCs/><w:iCs/><w:szCs w:val=\"28\"/><w:rtl/></w:rPr><w:t>مرحبا بالعالم</w:t></w:r>")
        entries["word/document.xml"] = xml.toByteArray(Charsets.UTF_8)
        val result = LuoWordDocxLayoutEditor.apply(zip(entries), LuoWordLayoutSettings(paragraphAfterPt = 9.0))
        val document = parse(unzip(result).getValue("word/document.xml"))
        assertTrue(document.documentElement.textContent.contains("مرحبا بالعالم"))
        assertEquals(1, document.getElementsByTagNameNS(wordNs, "bidi").length)
        assertEquals(1, document.getElementsByTagNameNS(wordNs, "rtl").length)
        val runFonts = document.getElementsByTagNameNS(wordNs, "rFonts").item(0) as org.w3c.dom.Element
        assertEquals("Traditional Arabic", runFonts.getAttributeNS(wordNs, "cs"))
        assertEquals("28", (document.getElementsByTagNameNS(wordNs, "szCs").item(0) as org.w3c.dom.Element)
            .getAttributeNS(wordNs, "val"))
        assertEquals(1, document.getElementsByTagNameNS(wordNs, "bCs").length)
        assertEquals(1, document.getElementsByTagNameNS(wordNs, "iCs").length)
    }

    @Test
    fun rejectsUnsafeOrOutOfRangeLayoutValues() {
        val invalid = LuoWordLayoutSettings(marginLeftMm = 2.0)
        try {
            invalid.validate()
            throw AssertionError("Expected invalid margin to be rejected.")
        } catch (expected: IllegalArgumentException) {
            assertTrue(expected.message.orEmpty().contains("margins"))
        }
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

    private fun minimalDocx(): ByteArray {
        val document = """<?xml version="1.0" encoding="UTF-8"?>
            <w:document xmlns:w="$wordNs" xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships">
              <w:body>
                <w:p><w:pPr><w:sectPr><w:pgSz w:w="12240" w:h="15840"/></w:sectPr></w:pPr><w:r><w:t>Original paragraph</w:t></w:r></w:p>
                <w:p><w:r><w:t>Second paragraph</w:t></w:r></w:p>
                <w:sectPr><w:pgSz w:w="12240" w:h="15840"/></w:sectPr>
              </w:body>
            </w:document>""".trimIndent()
        val rels = """<?xml version="1.0" encoding="UTF-8"?>
            <Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships"/>""".trimIndent()
        val types = """<?xml version="1.0" encoding="UTF-8"?>
            <Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types">
              <Default Extension="rels" ContentType="application/vnd.openxmlformats-package.relationships+xml"/>
              <Default Extension="xml" ContentType="application/xml"/>
              <Override PartName="/word/document.xml" ContentType="application/vnd.openxmlformats-officedocument.wordprocessingml.document.main+xml"/>
            </Types>""".trimIndent()
        val settings = """<?xml version="1.0" encoding="UTF-8"?>
            <w:settings xmlns:w="$wordNs"/>""".trimIndent()
        return ByteArrayOutputStream().use { output ->
            ZipOutputStream(output).use { zip ->
                mapOf(
                    "word/document.xml" to document,
                    "word/_rels/document.xml.rels" to rels,
                    "[Content_Types].xml" to types,
                    "word/settings.xml" to settings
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
