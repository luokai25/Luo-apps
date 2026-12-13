package com.luo.apps

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LuoOfficeXmlTextTest {
    @Test
    fun extractsDocxParagraphsAndDecodesEntities() {
        val xml = """<w:document xmlns:w="urn:w"><w:body><w:p><w:r><w:t>Hello &amp; welcome</w:t></w:r></w:p><w:p><w:r><w:t>مرحبا بالعالم</w:t></w:r></w:p></w:body></w:document>"""
        val text = extractLuoOfficeXmlText(xml, "docx")
        assertTrue(text.contains("Hello & welcome"))
        assertTrue(text.contains("مرحبا بالعالم"))
        assertTrue(text.contains("\n"))
    }

    @Test
    fun preservesWordTabsAndExplicitLineBreaks() {
        val xml = """<w:document xmlns:w="urn:w"><w:body><w:p><w:r><w:t>First</w:t><w:tab/><w:t>Second</w:t><w:br/><w:t>Third</w:t></w:r></w:p></w:body></w:document>"""
        assertEquals("First\tSecond\nThird", extractLuoOfficeXmlText(xml, "docx"))
    }

    @Test
    fun preservesWordTableCellAndRowBoundaries() {
        val xml = """<w:document xmlns:w="urn:w"><w:body><w:tbl><w:tr><w:tc><w:p><w:r><w:t>Name</w:t></w:r></w:p></w:tc><w:tc><w:p><w:r><w:t>Value</w:t></w:r></w:p></w:tc></w:tr><w:tr><w:tc><w:p><w:r><w:t>Item</w:t></w:r></w:p></w:tc><w:tc><w:p><w:r><w:t>42</w:t></w:r></w:p></w:tc></w:tr></w:tbl></w:body></w:document>"""
        assertEquals("Name | Value\nItem | 42", extractLuoOfficeXmlText(xml, "docx"))
    }

    @Test
    fun preservesMultipleParagraphsInsideOneTableCell() {
        val xml = """<w:document xmlns:w="urn:w"><w:body><w:tbl><w:tr><w:tc><w:p><w:r><w:t>First</w:t></w:r></w:p><w:p><w:r><w:t>Second</w:t></w:r></w:p></w:tc><w:tc><w:p><w:r><w:t>Value</w:t></w:r></w:p></w:tc></w:tr></w:tbl></w:body></w:document>"""
        assertEquals("First\nSecond | Value", extractLuoOfficeXmlText(xml, "docx"))
    }

    @Test
    fun extractsPresentationText() {
        val xml = """<p:sld xmlns:p="urn:p" xmlns:a="urn:a"><a:p><a:r><a:t>Slide title</a:t></a:r></a:p></p:sld>"""
        assertEquals("Slide title", extractLuoOfficeXmlText(xml, "pptx"))
    }

    @Test
    fun extractsSpreadsheetCellValues() {
        val xml = """<worksheet><sheetData><row><c><v>42</v></c><c><v>84</v></c></row></sheetData></worksheet>"""
        val text = extractLuoOfficeXmlText(xml, "xlsx")
        assertTrue(text.contains("42"))
        assertTrue(text.contains("84"))
        assertTrue(text.contains("|"))
    }

    @Test(expected = Exception::class)
    fun rejectsDoctypeAndExternalEntityDeclarations() {
        val xml = """<!DOCTYPE doc [<!ENTITY xxe SYSTEM "file:///etc/passwd">]><doc><t>&xxe;</t></doc>"""
        extractLuoOfficeXmlText(xml, "docx")
    }

    @Test(expected = Exception::class)
    fun rejectsMalformedXml() {
        extractLuoOfficeXmlText("<doc><t>unfinished</doc>", "docx")
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsOversizedXmlPart() {
        extractLuoOfficeXmlText(" ".repeat(2 * 1024 * 1024 + 1), "docx")
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsUnknownOfficeFormat() {
        extractLuoOfficeXmlText("<doc/>", "doc")
    }
}
