package com.luo.apps

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream
import javax.xml.parsers.DocumentBuilderFactory
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LuoSpreadsheetPackageEditorTest {
    private val ns = "http://schemas.openxmlformats.org/spreadsheetml/2006/main"
    private val tableNs = "urn:oasis:names:tc:opendocument:xmlns:table:1.0"
    private val officeNs = "urn:oasis:names:tc:opendocument:xmlns:office:1.0"
    private val textNs = "urn:oasis:names:tc:opendocument:xmlns:text:1.0"

    @Test fun sortsCompleteXlsxRowsAndPersistsAutoFilter() {
        val ops = JSONObject().put("ops", JSONArray()
            .put(JSONObject().put("type","sort").put("range","A1:B3").put("column","B"))
            .put(JSONObject().put("type","filter").put("range","A1:B3").put("column","B").put("value","Open")))
        val result = LuoSpreadsheetPackageEditor.apply(xlsx(), "xlsx", ops.toString())
        val sheet = parse(unzip(result).getValue("xl/worksheets/sheet1.xml"))
        val rows = sheet.getElementsByTagNameNS(ns, "row")
        assertEquals("Beta", cellText(rows.item(1) as org.w3c.dom.Element, "A"))
        assertEquals("Alpha", cellText(rows.item(2) as org.w3c.dom.Element, "A"))
        assertEquals("A1:B3", (sheet.getElementsByTagNameNS(ns,"autoFilter").item(0) as org.w3c.dom.Element).getAttribute("ref"))
        assertEquals("Open", (sheet.getElementsByTagNameNS(ns,"filter").item(0) as org.w3c.dom.Element).getAttribute("val"))
    }

    @Test fun clearingOneXlsxFilterPreservesOtherColumnCriteria() {
        val operations = JSONObject().put("ops", JSONArray()
            .put(JSONObject().put("type","filter").put("range","A1:B3").put("column","B").put("value","Open"))
            .put(JSONObject().put("type","filter").put("range","A1:B3").put("column","A").put("value","Alpha"))
            .put(JSONObject().put("type","clearFilter").put("range","A1:B3").put("column","B")))
        val result = LuoSpreadsheetPackageEditor.apply(xlsx(), "xlsx", operations.toString())
        val sheet = parse(unzip(result).getValue("xl/worksheets/sheet1.xml"))
        val columns = sheet.getElementsByTagNameNS(ns,"filterColumn")
        assertEquals(1, columns.length)
        assertEquals("0", (columns.item(0) as org.w3c.dom.Element).getAttribute("colId"))
        assertEquals("Alpha", (sheet.getElementsByTagNameNS(ns,"filter").item(0) as org.w3c.dom.Element).getAttribute("val"))
    }

    @Test fun clearFilterRemovesPersistentFilterMetadata() {
        val filtered = LuoSpreadsheetPackageEditor.apply(xlsx(), "xlsx",
            JSONObject().put("ops", JSONArray().put(JSONObject().put("type","filter").put("range","A1:B3").put("column","B").put("value","Open"))).toString())
        val cleared = LuoSpreadsheetPackageEditor.apply(filtered, "xlsx",
            JSONObject().put("ops", JSONArray().put(JSONObject().put("type","clearFilter").put("range","A1:B3"))).toString())
        assertEquals(0, parse(unzip(cleared).getValue("xl/worksheets/sheet1.xml")).getElementsByTagNameNS(ns,"autoFilter").length)
    }

    @Test fun clearingOneXlsxColumnFilterPreservesOtherColumnFilters() {
        val filtered = LuoSpreadsheetPackageEditor.apply(xlsx(), "xlsx",
            JSONObject().put("ops", JSONArray()
                .put(JSONObject().put("type","filter").put("range","A1:B3").put("column","B").put("value","Open"))
                .put(JSONObject().put("type","filter").put("range","A1:B3").put("column","A").put("value","Alpha"))).toString())
        val cleared = LuoSpreadsheetPackageEditor.apply(filtered, "xlsx",
            JSONObject().put("ops", JSONArray().put(JSONObject().put("type","clearFilter")
                .put("range","A1:B3").put("column","B"))).toString())
        val sheet = parse(unzip(cleared).getValue("xl/worksheets/sheet1.xml"))
        val columns = sheet.getElementsByTagNameNS(ns, "filterColumn")
        assertEquals(1, columns.length)
        assertEquals("0", (columns.item(0) as org.w3c.dom.Element).getAttribute("colId"))
        assertEquals("Alpha", sheet.getElementsByTagNameNS(ns, "filter").item(0).attributes
            .getNamedItem("val").nodeValue)
    }

    @Test fun sortsAndPreservesArabicUnicodeCellsInOds() {
        val entries = unzip(ods()).toMutableMap()
        val xml = entries.getValue("content.xml").toString(Charsets.UTF_8)
            .replace("Beta", "زيد")
            .replace("Alpha", "أحمد")
        entries["content.xml"] = xml.toByteArray(Charsets.UTF_8)
        val result = LuoSpreadsheetPackageEditor.apply(zip(entries.mapValues { it.value.toString(Charsets.UTF_8) }), "ods",
            JSONObject().put("ops", JSONArray().put(JSONObject().put("type","sort").put("range","A1:B3").put("column","A"))).toString())
        val sorted = parse(unzip(result).getValue("content.xml"))
        val rows = sorted.getElementsByTagNameNS(tableNs, "table-row")
        assertTrue(rows.item(1).textContent.contains("أحمد"))
        assertTrue(rows.item(2).textContent.contains("زيد"))
    }

    @Test fun sortsOdsRowsAndWritesDatabaseFilter() {
        val ops = JSONObject().put("ops", JSONArray()
            .put(JSONObject().put("type","sort").put("range","A1:B3").put("column","B"))
            .put(JSONObject().put("type","filter").put("range","A1:B3").put("column","B").put("value","Open"))
            .put(JSONObject().put("type","filter").put("range","A1:B3").put("column","A").put("value","Alpha")))
        val result = LuoSpreadsheetPackageEditor.apply(ods(), "ods", ops.toString())
        val content = parse(unzip(result).getValue("content.xml"))
        val rows = content.getElementsByTagNameNS(tableNs,"table-row")
        assertTrue(rows.item(1).textContent.contains("Beta"))
        assertEquals(1, content.getElementsByTagNameNS(tableNs,"database-range").length)
        assertEquals(2, content.getElementsByTagNameNS(tableNs,"filter-condition").length)
        val cleared = LuoSpreadsheetPackageEditor.apply(result, "ods",
            JSONObject().put("ops", JSONArray().put(JSONObject().put("type","clearFilter")
                .put("range","A1:B3").put("column","B"))).toString())
        val remaining = parse(unzip(cleared).getValue("content.xml"))
        assertEquals(1, remaining.getElementsByTagNameNS(tableNs,"filter-condition").length)
        assertEquals("0", (remaining.getElementsByTagNameNS(tableNs,"filter-condition").item(0) as org.w3c.dom.Element)
            .getAttributeNS(tableNs, "field-number"))
    }

    @Test fun persistsMultipleOdsFilterValuesAsOneValueSet() {
        val operations = JSONObject().put("ops", JSONArray().put(JSONObject()
            .put("type","filter").put("range","A1:B3").put("column","B")
            .put("values", JSONArray().put("Open").put("Pending"))))
        val result = LuoSpreadsheetPackageEditor.apply(ods(), "ods", operations.toString())
        val content = parse(unzip(result).getValue("content.xml"))
        val condition = content.getElementsByTagNameNS(tableNs, "filter-condition").item(0) as org.w3c.dom.Element
        assertEquals("Open", condition.getAttributeNS(tableNs, "value"))
        assertEquals("text", condition.getAttributeNS(tableNs, "data-type"))
        val values = condition.getElementsByTagNameNS(tableNs, "filter-set-item")
        assertEquals(2, values.length)
        assertEquals("Open", (values.item(0) as org.w3c.dom.Element).getAttributeNS(tableNs, "value"))
        assertEquals("Pending", (values.item(1) as org.w3c.dom.Element).getAttributeNS(tableNs, "value"))
    }

    @Test fun sortsOdsRangeAfterAnEmptyLeadingColumn() {
        val content = """<office:document-content xmlns:office="$officeNs" xmlns:table="$tableNs" xmlns:text="$textNs">
          <office:body><office:spreadsheet><table:table table:name="Sheet1">
          <table:table-row><table:table-cell><text:p></text:p></table:table-cell><table:table-cell><text:p>Name</text:p></table:table-cell><table:table-cell><text:p>Status</text:p></table:table-cell></table:table-row>
          <table:table-row><table:table-cell><text:p></text:p></table:table-cell><table:table-cell><text:p>Beta</text:p></table:table-cell><table:table-cell><text:p>Closed</text:p></table:table-cell></table:table-row>
          <table:table-row><table:table-cell><text:p></text:p></table:table-cell><table:table-cell><text:p>Alpha</text:p></table:table-cell><table:table-cell><text:p>Open</text:p></table:table-cell></table:table-row>
          </table:table></office:spreadsheet></office:body></office:document-content>"""
        val result = LuoSpreadsheetPackageEditor.apply(zip(mapOf("content.xml" to content)), "ods",
            JSONObject().put("ops", JSONArray().put(JSONObject().put("type","sort")
                .put("range","B1:C3").put("column","B"))).toString())
        val rows = parse(unzip(result).getValue("content.xml")).getElementsByTagNameNS(tableNs, "table-row")
        fun value(row: org.w3c.dom.Element, index: Int): String =
            row.getElementsByTagNameNS(textNs, "p").item(index).textContent
        assertEquals("Alpha", value(rows.item(1) as org.w3c.dom.Element, 1))
        assertEquals("Open", value(rows.item(1) as org.w3c.dom.Element, 2))
        assertEquals("Beta", value(rows.item(2) as org.w3c.dom.Element, 1))
        assertEquals("Closed", value(rows.item(2) as org.w3c.dom.Element, 2))
    }

    @Test fun refusesOdsPartialRowSortWhenOutsideColumnsContainData() {
        val content = """<office:document-content xmlns:office="$officeNs" xmlns:table="$tableNs" xmlns:text="$textNs">
          <office:body><office:spreadsheet><table:table table:name="Sheet1">
          <table:table-row><table:table-cell><text:p>Keep</text:p></table:table-cell><table:table-cell><text:p>Name</text:p></table:table-cell></table:table-row>
          <table:table-row><table:table-cell><text:p>Left</text:p></table:table-cell><table:table-cell><text:p>Beta</text:p></table:table-cell></table:table-row>
          <table:table-row><table:table-cell><text:p>Right</text:p></table:table-cell><table:table-cell><text:p>Alpha</text:p></table:table-cell></table:table-row>
          </table:table></office:spreadsheet></office:body></office:document-content>"""
        try {
            LuoSpreadsheetPackageEditor.apply(zip(mapOf("content.xml" to content)), "ods",
                JSONObject().put("ops", JSONArray().put(JSONObject().put("type","sort")
                    .put("range","B1:B3").put("column","B"))).toString())
            throw AssertionError("Populated cells outside the selected range must not be moved.")
        } catch (expected: IllegalArgumentException) {
            assertTrue(expected.message.orEmpty().contains("outside the selected"))
        }
    }

    @Test fun persistsNumericOdsFilterWithNumberDataType() {
        val content = """<office:document-content xmlns:office="$officeNs" xmlns:table="$tableNs" xmlns:text="$textNs">
          <office:body><office:spreadsheet><table:table table:name="Sheet1">
          <table:table-row><table:table-cell office:value-type="string"><text:p>Amount</text:p></table:table-cell></table:table-row>
          <table:table-row><table:table-cell office:value-type="float" office:value="2"/></table:table-row>
          <table:table-row><table:table-cell office:value-type="float" office:value="10"/></table:table-row>
          </table:table></office:spreadsheet></office:body></office:document-content>"""
        val result = LuoSpreadsheetPackageEditor.apply(zip(mapOf("content.xml" to content)), "ods",
            JSONObject().put("ops", JSONArray().put(JSONObject().put("type","filter")
                .put("range","A1:A3").put("column","A").put("value","2"))).toString())
        val condition = parse(unzip(result).getValue("content.xml"))
            .getElementsByTagNameNS(tableNs, "filter-condition").item(0) as org.w3c.dom.Element
        assertEquals("number", condition.getAttributeNS(tableNs, "data-type"))
    }

    @Test fun persistsDateOdsFilterWithDateDataType() {
        val content = """<office:document-content xmlns:office="$officeNs" xmlns:table="$tableNs" xmlns:text="$textNs">
          <office:body><office:spreadsheet><table:table table:name="Sheet1">
          <table:table-row><table:table-cell><text:p>Date</text:p></table:table-cell></table:table-row>
          <table:table-row><table:table-cell office:value-type="date" office:date-value="2026-12-22"/></table:table-row>
          </table:table></office:spreadsheet></office:body></office:document-content>"""
        val result = LuoSpreadsheetPackageEditor.apply(zip(mapOf("content.xml" to content)), "ods",
            JSONObject().put("ops", JSONArray().put(JSONObject().put("type","filter")
                .put("range","A1:A2").put("column","A").put("value","2026-12-22"))).toString())
        val condition = parse(unzip(result).getValue("content.xml"))
            .getElementsByTagNameNS(tableNs, "filter-condition").item(0) as org.w3c.dom.Element
        assertEquals("date", condition.getAttributeNS(tableNs, "data-type"))
    }

    @Test fun sortsOdsFormulaRowsAndRelocatesSameSheetSingleCellReferences() {
        val content = """<office:document-content xmlns:office="$officeNs" xmlns:table="$tableNs" xmlns:text="$textNs">
          <office:body><office:spreadsheet><table:table table:name="Sheet1">
          <table:table-row><table:table-cell><text:p>Name</text:p></table:table-cell><table:table-cell><text:p>Amount</text:p></table:table-cell><table:table-cell><text:p>Formula</text:p></table:table-cell></table:table-row>
          <table:table-row><table:table-cell><text:p>Beta</text:p></table:table-cell><table:table-cell office:value-type="float" office:value="2"/><table:table-cell table:formula="of:=SUM([.B2])" office:value-type="float" office:value="2"><text:p>2</text:p></table:table-cell></table:table-row>
          <table:table-row><table:table-cell><text:p>Alpha</text:p></table:table-cell><table:table-cell office:value-type="float" office:value="5"/><table:table-cell table:formula="of:=SUM([.B3])" office:value-type="float" office:value="5"><text:p>5</text:p></table:table-cell></table:table-row>
          </table:table></office:spreadsheet></office:body></office:document-content>"""
        val result = LuoSpreadsheetPackageEditor.apply(zip(mapOf("content.xml" to content)), "ods",
            JSONObject().put("ops", JSONArray().put(JSONObject().put("type","sort")
                .put("range","A1:C3").put("column","A"))).toString())
        val rows = parse(unzip(result).getValue("content.xml")).getElementsByTagNameNS(tableNs, "table-row")
        fun formulaCell(rowIndex: Int): org.w3c.dom.Element =
            ((rows.item(rowIndex) as org.w3c.dom.Element)
                .getElementsByTagNameNS(tableNs, "table-cell").item(2) as org.w3c.dom.Element)
        assertEquals("of:=SUM([.B2])", formulaCell(1).getAttributeNS(tableNs, "formula"))
        assertEquals("of:=SUM([.B3])", formulaCell(2).getAttributeNS(tableNs, "formula"))
        listOf(formulaCell(1), formulaCell(2)).forEach { cell ->
            assertFalse(cell.hasAttributeNS(officeNs, "value"))
            assertFalse(cell.hasAttributeNS(officeNs, "value-type"))
            assertEquals("", cell.getElementsByTagNameNS(textNs, "p").item(0).textContent)
        }
    }

    @Test fun updatesOdsFormulaReferencesOutsideTheSortedRows() {
        val content = """<office:document-content xmlns:office="$officeNs" xmlns:table="$tableNs" xmlns:text="$textNs">
          <office:body><office:spreadsheet><table:table table:name="Sheet1">
          <table:table-row><table:table-cell><text:p>Name</text:p></table:table-cell><table:table-cell><text:p>Amount</text:p></table:table-cell></table:table-row>
          <table:table-row><table:table-cell><text:p>Beta</text:p></table:table-cell><table:table-cell office:value-type="float" office:value="2"/></table:table-row>
          <table:table-row><table:table-cell><text:p>Alpha</text:p></table:table-cell><table:table-cell office:value-type="float" office:value="5"/></table:table-row>
          <table:table-row><table:table-cell><text:p>Total</text:p></table:table-cell><table:table-cell table:formula="of:=SUM([.B2])" office:value-type="float" office:value="2"><text:p>2</text:p></table:table-cell></table:table-row>
          <table:table-row><table:table-cell><text:p>Stable</text:p></table:table-cell><table:table-cell table:formula="of:=SUM([.B4])" office:value-type="float" office:value="0"><text:p>0</text:p></table:table-cell></table:table-row>
          </table:table></office:spreadsheet></office:body></office:document-content>"""
        val result = LuoSpreadsheetPackageEditor.apply(zip(mapOf("content.xml" to content)), "ods",
            JSONObject().put("ops", JSONArray().put(JSONObject().put("type","sort")
                .put("range","A1:B3").put("column","A"))).toString())
        val rows = parse(unzip(result).getValue("content.xml")).getElementsByTagNameNS(tableNs, "table-row")
        val total = rows.item(3) as org.w3c.dom.Element
        val totalCell = total.getElementsByTagNameNS(tableNs, "table-cell").item(1) as org.w3c.dom.Element
        assertEquals("of:=SUM([.B3])", totalCell.getAttributeNS(tableNs, "formula"))
        assertFalse(totalCell.hasAttributeNS(officeNs, "value"))
        assertFalse(totalCell.hasAttributeNS(officeNs, "value-type"))
        assertEquals("", totalCell.getElementsByTagNameNS(textNs, "p").item(0).textContent)

        val stable = rows.item(4) as org.w3c.dom.Element
        val stableCell = stable.getElementsByTagNameNS(tableNs, "table-cell").item(1) as org.w3c.dom.Element
        assertEquals("of:=SUM([.B4])", stableCell.getAttributeNS(tableNs, "formula"))
        assertEquals("0", stableCell.getAttributeNS(officeNs, "value"))
        assertEquals("0", stableCell.getElementsByTagNameNS(textNs, "p").item(0).textContent)
    }

    @Test fun refusesOdsFormulaRangesUntilRangeRelocationIsProvenSafe() {
        val content = """<office:document-content xmlns:office="$officeNs" xmlns:table="$tableNs" xmlns:text="$textNs">
          <office:body><office:spreadsheet><table:table table:name="Sheet1">
          <table:table-row><table:table-cell><text:p>Name</text:p></table:table-cell><table:table-cell><text:p>Amount</text:p></table:table-cell></table:table-row>
          <table:table-row><table:table-cell><text:p>Beta</text:p></table:table-cell><table:table-cell office:value-type="float" office:value="2"/><table:table-cell table:formula="of:=SUM([.B2:.B3])" office:value-type="float" office:value="7"/></table:table-row>
          <table:table-row><table:table-cell><text:p>Alpha</text:p></table:table-cell><table:table-cell office:value-type="float" office:value="5"/></table:table-row>
          </table:table></office:spreadsheet></office:body></office:document-content>"""
        try {
            LuoSpreadsheetPackageEditor.apply(zip(mapOf("content.xml" to content)), "ods",
                JSONObject().put("ops", JSONArray().put(JSONObject().put("type","sort")
                    .put("range","A1:C3").put("column","A"))).toString())
            throw AssertionError("ODS formula ranges must remain blocked until range relocation is implemented.")
        } catch (expected: IllegalArgumentException) {
            assertTrue(expected.message.orEmpty().contains("single-cell references"))
        }
    }

    @Test fun refusesOdsSortWhenAnotherSheetContainsFormulas() {
        val content = """<office:document-content xmlns:office="$officeNs" xmlns:table="$tableNs" xmlns:text="$textNs">
          <office:body><office:spreadsheet>
          <table:table table:name="Sheet1">
          <table:table-row><table:table-cell><text:p>Name</text:p></table:table-cell></table:table-row>
          <table:table-row><table:table-cell><text:p>Beta</text:p></table:table-cell></table:table-row>
          <table:table-row><table:table-cell><text:p>Alpha</text:p></table:table-cell></table:table-row>
          </table:table>
          <table:table table:name="Sheet2">
          <table:table-row><table:table-cell table:formula="of:=SUM([.A1])" office:value-type="float" office:value="0"/></table:table-row>
          </table:table>
          </office:spreadsheet></office:body></office:document-content>"""
        try {
            LuoSpreadsheetPackageEditor.apply(zip(mapOf("content.xml" to content)), "ods",
                JSONObject().put("ops", JSONArray().put(JSONObject().put("type","sort")
                    .put("range","A1:A3").put("column","A"))).toString())
            throw AssertionError("Cross-sheet formula workbooks must remain blocked.")
        } catch (expected: IllegalArgumentException) {
            assertTrue(expected.message.orEmpty().contains("another OpenDocument sheet"))
        }
    }

    @Test fun sortsOdsRowsAfterExpandingRepeatedRowsAndCells() {
        val content = """<office:document-content xmlns:office="$officeNs" xmlns:table="$tableNs" xmlns:text="$textNs">
          <office:body><office:spreadsheet><table:table table:name="Sheet1">
          <table:table-row><table:table-cell><text:p>Name</text:p></table:table-cell><table:table-cell><text:p>Status</text:p></table:table-cell></table:table-row>
          <table:table-row table:number-rows-repeated="2"><table:table-cell><text:p>Beta</text:p></table:table-cell><table:table-cell table:number-columns-repeated="2"><text:p>Closed</text:p></table:table-cell></table:table-row>
          <table:table-row><table:table-cell><text:p>Alpha</text:p></table:table-cell><table:table-cell><text:p>Open</text:p></table:table-cell></table:table-row>
          </table:table></office:spreadsheet></office:body></office:document-content>"""
        val result = LuoSpreadsheetPackageEditor.apply(zip(mapOf("content.xml" to content)), "ods",
            JSONObject().put("ops", JSONArray().put(JSONObject().put("type","sort").put("range","A1:C4").put("column","A"))).toString())
        val sorted = parse(unzip(result).getValue("content.xml"))
        val rows = sorted.getElementsByTagNameNS(tableNs, "table-row")
        assertEquals(4, rows.length)
        assertTrue(rows.item(1).textContent.contains("Alpha"))
        assertTrue(rows.item(2).textContent.contains("Beta"))
        assertTrue(rows.item(3).textContent.contains("Beta"))
        assertEquals(0, sorted.getElementsByTagNameNS(tableNs, "covered-table-cell").length)
    }

    @Test fun clearingOneOdsFilterPreservesOtherColumnCriteria() {
        val operations = JSONObject().put("ops", JSONArray()
            .put(JSONObject().put("type","filter").put("range","A1:B3").put("column","B").put("value","Open"))
            .put(JSONObject().put("type","filter").put("range","A1:B3").put("column","A").put("value","Alpha"))
            .put(JSONObject().put("type","clearFilter").put("range","A1:B3").put("column","B")))
        val result = LuoSpreadsheetPackageEditor.apply(ods(), "ods", operations.toString())
        val content = parse(unzip(result).getValue("content.xml"))
        val conditions = content.getElementsByTagNameNS(tableNs,"filter-condition")
        assertEquals(1, conditions.length)
        assertEquals("0", (conditions.item(0) as org.w3c.dom.Element).getAttributeNS(tableNs,"field-number"))
        assertEquals("Alpha", (conditions.item(0) as org.w3c.dom.Element).getAttributeNS(tableNs,"value"))
    }

    @Test fun sortsAndPreservesArabicUnicodeCellsInXlsx() {
        val entries = unzip(xlsx()).toMutableMap()
        val xml = entries.getValue("xl/worksheets/sheet1.xml").toString(Charsets.UTF_8)
            .replace("Beta", "زيد")
            .replace("Alpha", "أحمد")
        entries["xl/worksheets/sheet1.xml"] = xml.toByteArray(Charsets.UTF_8)
        val result = LuoSpreadsheetPackageEditor.apply(zip(entries.mapValues { it.value.toString(Charsets.UTF_8) }), "xlsx",
            JSONObject().put("ops", JSONArray().put(JSONObject().put("type","sort").put("range","A1:B3").put("column","A"))).toString())
        val sorted = parse(unzip(result).getValue("xl/worksheets/sheet1.xml"))
        val rows = sorted.getElementsByTagNameNS(ns, "row")
        assertTrue(cellText(rows.item(1) as org.w3c.dom.Element, "A").contains("أحمد"))
        assertTrue(cellText(rows.item(2) as org.w3c.dom.Element, "A").contains("زيد"))
    }

    @Test fun sortsFormulaRowsAndRelocatesRelativeAndAbsoluteReferences() {
        val result = LuoSpreadsheetPackageEditor.apply(xlsx(true), "xlsx",
            JSONObject().put("ops", JSONArray().put(JSONObject().put("type","sort").put("range","A1:C3").put("column","A"))).toString())
        val sheet = parse(unzip(result).getValue("xl/worksheets/sheet1.xml"))
        val formulaCell = sheet.getElementsByTagNameNS(ns, "c").let { cells ->
            (0 until cells.length).map { cells.item(it) as org.w3c.dom.Element }
                .first { it.getAttribute("r") == "C2" }
        }
        assertEquals("IF(A2=\"A3\",\$A\$2,0)", formulaCell.getElementsByTagNameNS(ns, "f").item(0).textContent)
        val workbook = parse(unzip(result).getValue("xl/workbook.xml"))
        val calculation = workbook.getElementsByTagNameNS(ns, "calcPr").item(0) as org.w3c.dom.Element
        assertEquals("1", calculation.getAttribute("fullCalcOnLoad"))
        assertEquals("1", calculation.getAttribute("forceFullCalc"))
        assertEquals("auto", calculation.getAttribute("calcMode"))
    }

    @Test fun refusesCrossSheetFormulaSortInsteadOfGuessingReferences() {
        val withCrossSheetReference = xlsx(true).let { bytes ->
            val entries = unzip(bytes).toMutableMap()
            val xml = entries.getValue("xl/worksheets/sheet1.xml").toString(Charsets.UTF_8)
                .replace("<f>IF(A3=&quot;A3&quot;,\$A\$3,0)</f>", "<f>Other!A3</f>")
            entries["xl/worksheets/sheet1.xml"] = xml.toByteArray()
            zip(entries.mapValues { it.value.toString(Charsets.UTF_8) })
        }
        try {
            LuoSpreadsheetPackageEditor.apply(withCrossSheetReference, "xlsx",
                JSONObject().put("ops", JSONArray().put(JSONObject().put("type","sort").put("range","A1:C3").put("column","A"))).toString())
            throw AssertionError("Cross-sheet formulas must be rejected.")
        } catch (expected: IllegalArgumentException) {
            assertTrue(expected.message.orEmpty().contains("cross-sheet"))
        }
    }

    private fun cellText(row: org.w3c.dom.Element, col: String): String {
        val cells = row.getElementsByTagNameNS(ns,"c")
        for (i in 0 until cells.length) {
            val cell = cells.item(i) as org.w3c.dom.Element
            if (cell.getAttribute("r").startsWith(col)) return cell.getElementsByTagNameNS(ns,"t").item(0)?.textContent.orEmpty()
        }
        return ""
    }

    private fun xlsx(formula: Boolean = false): ByteArray {
        val formulaCell = if (formula) """<c r="C3"><f>IF(A3=&quot;A3&quot;,${'$'}A${'$'}3,0)</f><v>1</v></c>""" else ""
        val sheet = """<?xml version="1.0" encoding="UTF-8"?>
          <worksheet xmlns="$ns"><dimension ref="A1:B3"/><sheetData>
          <row r="1"><c r="A1" t="inlineStr"><is><t>Name</t></is></c><c r="B1" t="inlineStr"><is><t>Status</t></is></c></row>
          <row r="2"><c r="A2" t="inlineStr"><is><t>Beta</t></is></c><c r="B2" t="inlineStr"><is><t>Closed</t></is></c></row>
          <row r="3"><c r="A3" t="inlineStr"><is><t>Alpha</t></is></c><c r="B3" t="inlineStr"><is><t>Open</t></is></c>$formulaCell</row>
          </sheetData></worksheet>"""
        val workbook = """<workbook xmlns="$ns" xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships"><sheets><sheet name="Sheet1" sheetId="1" r:id="rId1"/></sheets></workbook>"""
        val rels = """<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships"><Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/worksheet" Target="worksheets/sheet1.xml"/></Relationships>"""
        return zip(mapOf("xl/workbook.xml" to workbook,"xl/_rels/workbook.xml.rels" to rels,"xl/worksheets/sheet1.xml" to sheet))
    }

    private fun ods(): ByteArray {
        val content = """<office:document-content xmlns:office="$officeNs" xmlns:table="$tableNs" xmlns:text="$textNs">
          <office:body><office:spreadsheet><table:table table:name="Sheet1">
          <table:table-row><table:table-cell><text:p>Name</text:p></table:table-cell><table:table-cell><text:p>Status</text:p></table:table-cell></table:table-row>
          <table:table-row><table:table-cell><text:p>Beta</text:p></table:table-cell><table:table-cell><text:p>Closed</text:p></table:table-cell></table:table-row>
          <table:table-row><table:table-cell><text:p>Alpha</text:p></table:table-cell><table:table-cell><text:p>Open</text:p></table:table-cell></table:table-row>
          </table:table></office:spreadsheet></office:body></office:document-content>"""
        return zip(mapOf("content.xml" to content))
    }

    private fun zip(entries: Map<String,String>) = ByteArrayOutputStream().use { out ->
        ZipOutputStream(out).use { zip -> entries.forEach { (name,value) -> zip.putNextEntry(ZipEntry(name)); zip.write(value.toByteArray()); zip.closeEntry() } }
        out.toByteArray()
    }
    private fun unzip(bytes: ByteArray): Map<String,ByteArray> {
        val result = linkedMapOf<String,ByteArray>()
        ZipInputStream(ByteArrayInputStream(bytes)).use { zip -> while (true) { val entry=zip.nextEntry?:break; if(!entry.isDirectory)result[entry.name]=zip.readBytes();zip.closeEntry() } }
        return result
    }
    private fun parse(bytes: ByteArray) = DocumentBuilderFactory.newInstance().apply { isNamespaceAware=true }.newDocumentBuilder().parse(ByteArrayInputStream(bytes))
}
