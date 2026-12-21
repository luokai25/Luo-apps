package com.luo.apps

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.util.zip.ZipInputStream

class LuoScannerExportTest {
    private val markdown = """# Invoice
Date: 2026-12-22
Customer: Kai Example
Total: 125.50

| Item | Quantity |
| --- | --- |
| Paper | 2 |
| Ink | 1 |
"""

    @Test fun markdownExportPreservesSourceExactly() {
        assertEquals(markdown, String(LuoScannerExporter.export("md", "Invoice", markdown, 2), Charsets.UTF_8))
    }

    @Test fun textExportRemovesMarkdownHeadingAndFormatting() {
        val result = String(LuoScannerExporter.export("txt", "Invoice", markdown, 2), Charsets.UTF_8)
        assertTrue(result.startsWith("Invoice"))
        assertFalse(result.contains("# Invoice"))
    }

    @Test fun htmlExportEscapesMarkupAndIncludesDocumentTitle() {
        val source = "# Report\n\n<script>alert(1)</script>"
        val result = String(LuoScannerExporter.export("html", "Safe <title>", source, 1), Charsets.UTF_8)
        assertTrue(result.contains("Safe &lt;title&gt;"))
        assertTrue(result.contains("&lt;script&gt;"))
        assertFalse(result.contains("<script>"))
    }

    @Test fun jsonExportContainsDocumentAndStructuredTables() {
        val result = JSONObject(String(LuoScannerExporter.export("json", "Invoice", markdown, 2), Charsets.UTF_8))
        assertEquals("Invoice", result.getString("title"))
        assertEquals(2, result.getInt("pageCount"))
        assertEquals(1, result.getJSONArray("tables").length())
        assertEquals("Item", result.getJSONArray("tables").getJSONObject(0).getJSONArray("headers").getString(0))
    }

    @Test fun csvAppearsOnlyForStructuredMarkdownTables() {
        assertTrue(LuoScannerExporter.hasTables(markdown))
        assertFalse(LuoScannerExporter.hasTables("# Just text"))
        val result = String(LuoScannerExporter.export("csv", "Invoice", markdown, 2), Charsets.UTF_8)
        assertTrue(result.contains("\"Item\",\"Quantity\""))
        assertTrue(result.contains("\"Paper\",\"2\""))
    }

    @Test fun docxIsAValidOpenXmlZipWithDocumentBody() {
        val bytes = LuoScannerExporter.export("docx", "Invoice", markdown, 2)
        var documentXml = ""
        ZipInputStream(ByteArrayInputStream(bytes)).use { zip ->
            while (true) {
                val entry = zip.nextEntry ?: break
                if (entry.name == "word/document.xml") documentXml = zip.readBytes().toString(Charsets.UTF_8)
                zip.closeEntry()
            }
        }
        assertTrue(documentXml.contains("<w:document"))
        assertTrue(documentXml.contains("Invoice"))
    }

    @Test fun insightsDetectDatesNumbersNamesAndFrequentTerms() {
        val insights = LuoScannerInsights.analyze("Invoice for Alice Smith on 22/12/2026. Total 1250.00. Invoice invoice account.")
        assertTrue(insights.dates.contains("22/12/2026"))
        assertTrue(insights.names.contains("Alice Smith"))
        assertTrue(insights.numbers.contains("1250.00"))
        assertTrue(insights.keyTerms.contains("invoice"))
    }
}
