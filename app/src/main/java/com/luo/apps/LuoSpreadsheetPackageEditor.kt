package com.luo.apps

import org.json.JSONArray
import org.json.JSONObject
import org.w3c.dom.Document
import org.w3c.dom.Element
import org.w3c.dom.Node
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.LinkedHashMap
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream
import javax.xml.XMLConstants
import javax.xml.parsers.DocumentBuilderFactory
import javax.xml.transform.OutputKeys
import javax.xml.transform.TransformerFactory
import javax.xml.transform.dom.DOMSource
import javax.xml.transform.stream.StreamResult

/** Persistent workbook sort/filter operations for OOXML and OpenDocument packages. */
internal object LuoSpreadsheetPackageEditor {
    private const val MAIN = "http://schemas.openxmlformats.org/spreadsheetml/2006/main"
    private const val RELS = "http://schemas.openxmlformats.org/officeDocument/2006/relationships"
    private const val PKG_RELS = "http://schemas.openxmlformats.org/package/2006/relationships"
    private const val TABLE = "urn:oasis:names:tc:opendocument:xmlns:table:1.0"
    private const val OFFICE = "urn:oasis:names:tc:opendocument:xmlns:office:1.0"
    private const val TEXT = "urn:oasis:names:tc:opendocument:xmlns:text:1.0"
    private const val MAX_ENTRIES = 20_000
    private const val MAX_EXPANDED_BYTES = 256L * 1024L * 1024L

    private data class Range(val c1: Int, val r1: Int, val c2: Int, val r2: Int)
    private data class Op(val type: String, val sheet: Int, val range: Range, val column: Int,
                          val ascending: Boolean, val header: Boolean, val values: List<String>)
    private data class OdsFormulaRewrite(val formula: String, val invalidateCachedResult: Boolean)

    fun apply(bytes: ByteArray, extension: String, json: String?): ByteArray {
        if (json.isNullOrBlank() || json == "null") return bytes
        val ops = JSONObject(json).optJSONArray("ops") ?: JSONArray()
        if (ops.length() == 0) return bytes
        require(ops.length() <= 100) { "A workbook export can contain at most 100 sort/filter operations." }
        val entries = readPackage(bytes)
        when (extension.lowercase()) {
            "xlsx" -> applyXlsx(entries, ops)
            "ods" -> applyOds(entries, ops)
            else -> throw IllegalArgumentException("Persistent sorting and filtering are supported for XLSX and ODS workbooks.")
        }
        return writePackage(entries)
    }

    private fun applyXlsx(entries: MutableMap<String, ByteArray>, ops: JSONArray) {
        val workbook = parse(entries["xl/workbook.xml"] ?: error("XLSX workbook part is missing."))
        val rels = parse(entries["xl/_rels/workbook.xml.rels"] ?: error("XLSX relationships are missing."))
        val sheets = elements(workbook, MAIN, "sheet")
        val relations = elements(rels, PKG_RELS, "Relationship")
        val shared = entries["xl/sharedStrings.xml"]?.let(::parse)?.let { doc ->
            elements(doc, MAIN, "si").map { si -> elements(si, MAIN, "t").joinToString("") { it.textContent } }
        }.orEmpty()
        val worksheetPaths = sheets.map { sheet ->
            val rid = sheet.getAttributeNS(RELS, "id")
            val target = relations.firstOrNull { it.getAttribute("Id") == rid }?.getAttribute("Target")
                ?: error("Worksheet relationship is missing.")
            resolvePath("xl/workbook.xml", target)
        }
        var requiresRecalculation = false
        for (i in 0 until ops.length()) {
            val op = parseOp(ops.getJSONObject(i))
            require(op.sheet in sheets.indices) { "The selected worksheet no longer exists." }
            val rid = sheets[op.sheet].getAttributeNS(RELS, "id")
            val target = relations.firstOrNull { it.getAttribute("Id") == rid }?.getAttribute("Target")
                ?: error("Worksheet relationship is missing.")
            val path = resolvePath("xl/workbook.xml", target)
            val sheet = parse(entries[path] ?: error("Worksheet XML is missing."))
            val formulasOnOtherSheets = worksheetPaths.any { otherPath ->
                otherPath != path && entries[otherPath]?.let { parse(it).getElementsByTagNameNS(MAIN, "f").length > 0 } == true
            }
            when (op.type) {
                "sort" -> {
                    sortXlsx(sheet, op, shared, formulasOnOtherSheets)
                    if (elements(sheet, MAIN, "f").isNotEmpty()) requiresRecalculation = true
                }
                "filter" -> filterXlsx(sheet, op)
                "clearFilter" -> clearXlsxFilter(sheet, op)
            }
            entries[path] = serialize(sheet)
        }
        if (requiresRecalculation) {
            val calcPr = elements(workbook, MAIN, "calcPr").firstOrNull()
                ?: workbook.createElementNS(MAIN, "calcPr").also { node ->
                    val extensionList = elements(workbook, MAIN, "extLst").firstOrNull()
                    if (extensionList == null) workbook.documentElement.appendChild(node)
                    else workbook.documentElement.insertBefore(node, extensionList)
                }
            calcPr.setAttribute("fullCalcOnLoad", "1")
            calcPr.setAttribute("forceFullCalc", "1")
            calcPr.setAttribute("calcMode", "auto")
            entries["xl/workbook.xml"] = serialize(workbook)
        }
    }

    private fun sortXlsx(doc: Document, op: Op, shared: List<String>, formulasOnOtherSheets: Boolean) {
        val data = elements(doc, MAIN, "sheetData").firstOrNull() ?: error("Worksheet rows are missing.")
        require(!formulasOnOtherSheets) {
            "Sorting is paused when other worksheets contain formulas; cross-sheet reference relocation is not yet supported."
        }
        require(elements(doc, MAIN, "mergeCell").isEmpty()) {
            "Sorting is paused for worksheets containing merged cells until merged references can be relocated safely."
        }
        val rows = children(data).filter { it.namespaceURI == MAIN && it.localName == "row" }
        val selected = rows.filter { (it.getAttribute("r").toIntOrNull() ?: -1) in op.range.r1..op.range.r2 }
        require(selected.size == op.range.r2 - op.range.r1 + 1) { "Choose a continuous populated row range." }
        selected.forEach { row ->
            children(row).filter { it.namespaceURI == MAIN && it.localName == "c" }.forEach { cell ->
                val col = cellAddress(cell.getAttribute("r")).first
                require(col in op.range.c1..op.range.c2) { "Sort the complete table, including all populated columns." }
            }
        }
        val formulaCells = elements(doc, MAIN, "c").flatMap { cell ->
            elements(cell, MAIN, "f").map { formula -> Triple(cell, formula, formula.textContent) }
        }
        formulaCells.forEach { (_, formula, expression) ->
            require(formula.getAttribute("t").isBlank() && !expression.contains('!') &&
                !expression.contains('[') && !expression.contains(']') && isRelocatableFormula(expression)) {
                "This workbook uses shared, external, structured, cross-sheet or unsupported formulas. Sorting is paused to protect their references."
            }
        }
        val body = if (op.header) selected.drop(1) else selected
        val sorted = body.sortedWith { a, b ->
            compareCell(valueAt(a, op.column, shared), valueAt(b, op.column, shared)) * if (op.ascending) 1 else -1
        }
        val result = if (op.header) listOf(selected.first()) + sorted else sorted
        val destinationBySourceRow = result.mapIndexed { offset, row ->
            (row.getAttribute("r").toIntOrNull() ?: -1) to (op.range.r1 + offset)
        }.toMap()
        formulaCells.forEach { (_, formula, expression) ->
            formula.textContent = relocateFormulaRows(expression, destinationBySourceRow, op.range.r1, op.range.r2)
        }
        selected.forEach { data.removeChild(it) }
        val anchor = rows.firstOrNull { (it.getAttribute("r").toIntOrNull() ?: Int.MAX_VALUE) > op.range.r2 }
        result.forEachIndexed { offset, row ->
            val rowNumber = op.range.r1 + offset
            row.setAttribute("r", rowNumber.toString())
            children(row).filter { it.namespaceURI == MAIN && it.localName == "c" }.forEach { cell ->
                cellAddress(cell.getAttribute("r")).first.let { cell.setAttribute("r", colName(it) + rowNumber) }
            }
            if (anchor == null) data.appendChild(row) else data.insertBefore(row, anchor)
        }
    }

    private val formulaCellReference = Regex("(?<![A-Za-z0-9_.])\\$?([A-Za-z]{1,3})\\$?([1-9][0-9]{0,6})(?![A-Za-z0-9_(])")

    private fun isRelocatableFormula(expression: String): Boolean {
        var quoted = false
        var index = 0
        while (index < expression.length) {
            if (expression[index] == '"') {
                if (quoted && index + 1 < expression.length && expression[index + 1] == '"') { index += 2; continue }
                quoted = !quoted
                index++
                continue
            }
            if (!quoted && expression[index] == '!') return false
            index++
        }
        return !quoted
    }

    private fun relocateFormulaRows(expression: String, destinationBySourceRow: Map<Int, Int>, firstRow: Int, lastRow: Int): String {
        val out = StringBuilder()
        var index = 0
        var quoted = false
        while (index < expression.length) {
            val ch = expression[index]
            if (ch == '"') {
                out.append(ch)
                if (quoted && index + 1 < expression.length && expression[index + 1] == '"') {
                    out.append('"'); index += 2; continue
                }
                quoted = !quoted
                index++
                continue
            }
            if (!quoted) {
                val match = formulaCellReference.find(expression, index)
                if (match != null && match.range.first == index) {
                    val row = match.groupValues[2].toIntOrNull()
                    val target = row?.takeIf { it in firstRow..lastRow }?.let(destinationBySourceRow::get)
                    if (target != null) {
                        val absCol = match.value.startsWith("$")
                        val rowPart = if (match.value.drop(1).contains("$")) "$" else ""
                        out.append(if (absCol) "$" else "")
                        out.append(match.groupValues[1])
                        out.append(rowPart)
                        out.append(target)
                        index = match.range.last + 1
                        continue
                    }
                }
            }
            out.append(ch)
            index++
        }
        return out.toString()
    }

    private fun valueAt(row: Element, column: Int, shared: List<String>): String {
        val cell = children(row).firstOrNull { it.namespaceURI == MAIN && it.localName == "c" &&
            cellAddress(it.getAttribute("r")).first == column } ?: return ""
        return when (cell.getAttribute("t")) {
            "inlineStr" -> elements(cell, MAIN, "t").joinToString("") { it.textContent }
            "s" -> shared.getOrNull(elements(cell, MAIN, "v").firstOrNull()?.textContent?.toIntOrNull() ?: -1).orEmpty()
            "b" -> if (elements(cell, MAIN, "v").firstOrNull()?.textContent == "1") "TRUE" else "FALSE"
            else -> elements(cell, MAIN, "v").firstOrNull()?.textContent.orEmpty()
        }
    }

    private fun filterXlsx(doc: Document, op: Op) {
        require(op.header && op.values.isNotEmpty() && op.values.size <= 100) {
            "Filtering requires a header row and between 1 and 100 values."
        }
        val auto = elements(doc, MAIN, "autoFilter").firstOrNull() ?: run {
            elements(doc, MAIN, "sheetData").firstOrNull() ?: error("Worksheet rows are missing.")
            doc.createElementNS(MAIN, "autoFilter").also { node ->
                val order = listOf(
                    "sheetPr", "dimension", "sheetViews", "sheetFormatPr", "cols", "sheetData",
                    "sheetCalcPr", "sheetProtection", "protectedRanges", "scenarios", "autoFilter",
                    "sortState", "dataConsolidate", "customSheetViews", "mergeCells", "phoneticPr",
                    "conditionalFormatting", "dataValidations", "hyperlinks", "printOptions", "pageMargins",
                    "pageSetup", "headerFooter", "rowBreaks", "colBreaks", "customProperties", "cellWatches",
                    "ignoredErrors", "smartTags", "drawing", "legacyDrawing", "legacyDrawingHF", "picture",
                    "oleObjects", "controls", "webPublishItems", "tableParts", "extLst"
                )
                val later = children(doc.documentElement).firstOrNull { child ->
                    val index = order.indexOf(child.localName)
                    index > order.indexOf("autoFilter")
                }
                if (later == null) doc.documentElement.appendChild(node) else doc.documentElement.insertBefore(node, later)
            }
        }
        val requestedRange = rangeText(op.range)
        if (auto.getAttribute("ref").isNotBlank() && auto.getAttribute("ref") != requestedRange) {
            children(auto).filter { it.namespaceURI == MAIN && it.localName == "filterColumn" }.forEach { auto.removeChild(it) }
        }
        auto.setAttribute("ref", requestedRange)
        val targetColumnId = (op.column - op.range.c1).toString()
        children(auto).filter { it.namespaceURI == MAIN && it.localName == "filterColumn" &&
            it.getAttribute("colId") == targetColumnId }.forEach { auto.removeChild(it) }
        val col = doc.createElementNS(MAIN, "filterColumn")
        col.setAttribute("colId", (op.column - op.range.c1).toString())
        val filters = doc.createElementNS(MAIN, "filters")
        val values = op.values.filter { it.isNotEmpty() }.distinct()
        values.forEach { value ->
            require(value.length <= 255 && value.none { it == '\u0000' }) { "Filter value is too long or invalid." }
            doc.createElementNS(MAIN, "filter").also { it.setAttribute("val", value); filters.appendChild(it) }
        }
        if (values.isEmpty() || op.values.any { it.isEmpty() }) filters.setAttribute("blank", "1")
        col.appendChild(filters)
        auto.appendChild(col)
    }

    private fun clearXlsxFilter(doc: Document, op: Op) {
        val auto = elements(doc, MAIN, "autoFilter").firstOrNull() ?: return
        if (op.column < 0) { auto.parentNode?.removeChild(auto); return }
        val id = (op.column - op.range.c1).toString()
        children(auto).filter { it.namespaceURI == MAIN && it.localName == "filterColumn" && it.getAttribute("colId") == id }
            .forEach { auto.removeChild(it) }
        if (children(auto).none { it.namespaceURI == MAIN && it.localName == "filterColumn" }) auto.parentNode?.removeChild(auto)
    }

    private fun applyOds(entries: MutableMap<String, ByteArray>, ops: JSONArray) {
        val content = parse(entries["content.xml"] ?: error("ODS content.xml is missing."))
        val tables = elements(content, TABLE, "table")
        for (i in 0 until ops.length()) {
            val op = parseOp(ops.getJSONObject(i))
            require(op.sheet in tables.indices) { "The selected OpenDocument sheet no longer exists." }
            val table = tables[op.sheet]
            when (op.type) {
                "sort" -> sortOds(content, table, op)
                "filter" -> filterOds(content, table, op)
                "clearFilter" -> clearOds(content, table, op)
            }
        }
        entries["content.xml"] = serialize(content)
    }

    private fun sortOds(doc: Document, table: Element, op: Op) {
        expandRepeatedOdsRows(table)
        val rows = children(table).filter { it.namespaceURI == TABLE && it.localName == "table-row" }
        rows.forEach(::expandRepeatedOdsCells)
        val otherSheetsHaveFormulas = elements(doc, TABLE, "table").any { other ->
            other !== table && elements(other, TABLE, "table-cell").any { it.hasAttributeNS(TABLE, "formula") }
        }
        require(!otherSheetsHaveFormulas) {
            "Sorting is paused when another OpenDocument sheet contains formulas; cross-sheet references are not yet relocated."
        }
        require(elements(doc, TABLE, "named-expression").isEmpty() &&
            elements(doc, TABLE, "named-range").isEmpty()) {
            "Sorting is paused for OpenDocument workbooks with named ranges or named expressions."
        }
        require(elements(table, TABLE, "covered-table-cell").isEmpty() &&
            elements(table, TABLE, "table-cell").none { cell ->
                (cell.getAttributeNS(TABLE, "number-columns-spanned").toIntOrNull() ?: 1) > 1 ||
                    (cell.getAttributeNS(TABLE, "number-rows-spanned").toIntOrNull() ?: 1) > 1
            }) {
            "Sorting is paused for OpenDocument sheets containing merged cells."
        }
        val start = op.range.r1 - 1
        val end = op.range.r2 - 1
        require(start >= 0 && end < rows.size) { "The selected range extends beyond the populated OpenDocument rows." }
        val selected = rows.subList(start, end + 1)
        require(selected.all { row ->
            val cells = children(row).filter { it.namespaceURI == TABLE && it.localName in setOf("table-cell", "covered-table-cell") }
            cells.take(op.range.c1 - 1).all(::isOdsCellEmpty) &&
                cells.drop(op.range.c2).all(::isOdsCellEmpty)
        }) {
            "Sort cannot move populated or formatted cells outside the selected OpenDocument columns."
        }
        val data = if (op.header) selected.drop(1) else selected
        val sorted = data.sortedWith { a, b ->
            compareCell(odsValue(a, op.column - 1), odsValue(b, op.column - 1)) * if (op.ascending) 1 else -1
        }
        val result = if (op.header) listOf(selected.first()) + sorted else sorted
        val rowMap = buildMap {
            // Map each original row to its final position after sorting. Iterating
            // the unsorted input here leaves every reference unchanged even though
            // the physical rows are moved below.
            sorted.forEachIndexed { index, row ->
                val oldRow = rows.indexOf(row) + 1
                val newRow = start + (if (op.header) 2 else 1) + index
                put(oldRow, newRow)
            }
        }
        val movedRows = rowMap.filter { (oldRow, newRow) -> oldRow != newRow }.keys
        val formulaUpdates = elements(table, TABLE, "table-cell")
            .filter { it.hasAttributeNS(TABLE, "formula") }
            .map { cell ->
                val rowIndex = (cell.parentNode as? Element)?.let { rows.indexOf(it) } ?: -1
                val moved = rowIndex >= 0 && rowIndex + 1 in movedRows
                cell to rewriteOdsFormula(cell.getAttributeNS(TABLE, "formula"), rowMap, moved)
            }
        val anchor = rows.getOrNull(end + 1)
        selected.forEach { table.removeChild(it) }
        result.forEach { if (anchor == null) table.appendChild(it) else table.insertBefore(it, anchor) }
        formulaUpdates.forEach { (cell, rewrite) ->
            cell.setAttributeNS(TABLE, "table:formula", rewrite.formula)
            if (rewrite.invalidateCachedResult) clearOdsFormulaCache(cell)
        }
    }

    private val odsFormulaCellReference = Regex("""^\.(\$?[A-Z]{1,3})(\$?)([1-9][0-9]*)$""")

    private fun rewriteOdsFormula(formula: String, rowMap: Map<Int, Int>, formulaCellMoved: Boolean): OdsFormulaRewrite {
        val output = StringBuilder()
        var inString = false
        var changed = false
        var index = 0
        while (index < formula.length) {
            val ch = formula[index]
            if (ch == '"') {
                if (inString && formula.getOrNull(index + 1) == '"') {
                    output.append("\"\"")
                    index += 2
                    continue
                }
                inString = !inString
                output.append(ch)
                index++
                continue
            }
            if (!inString && ch == '[') {
                val end = formula.indexOf(']', index + 1)
                require(end >= 0) { "An OpenDocument formula contains an unterminated cell reference." }
                val reference = formula.substring(index + 1, end)
                if (reference == "#REF!") {
                    output.append(formula.substring(index, end + 1))
                    index = end + 1
                    continue
                }
                val match = odsFormulaCellReference.matchEntire(reference)
                    ?: throw IllegalArgumentException(
                        "ODS formula sorting currently supports same-sheet single-cell references only; ranges, external, and cross-sheet references are kept read-only."
                    )
                val oldRow = match.groupValues[3].toInt()
                val newRow = rowMap[oldRow] ?: oldRow
                val rewritten = ".${match.groupValues[1]}${match.groupValues[2]}$newRow"
                if (rewritten != reference) changed = true
                output.append('[').append(rewritten).append(']')
                index = end + 1
                continue
            }
            output.append(ch)
            index++
        }
        require(!inString) { "An OpenDocument formula contains an unterminated string." }
        return OdsFormulaRewrite(output.toString(), changed || formulaCellMoved)
    }

    /**
     * OpenFormula uses exactly one '=' after its namespace prefix (for example,
     * of:=SUM(...)). Never mutate formula syntax to request recalculation. Instead,
     * discard the stale cached result so spreadsheet consumers recalculate the valid
     * formula when the workbook is opened.
     */
    private fun clearOdsFormulaCache(cell: Element) {
        listOf("value", "value-type", "date-value", "time-value", "boolean-value", "string-value")
            .forEach { cell.removeAttributeNS(OFFICE, it) }
        children(cell).filter { it.namespaceURI == TEXT && it.localName == "p" }.forEach { paragraph ->
            while (paragraph.firstChild != null) paragraph.removeChild(paragraph.firstChild)
        }
    }

    private fun isOdsCellEmpty(cell: Element): Boolean {
        if (cell.hasAttributeNS(TABLE, "formula")) return false
        if (listOf("value", "date-value", "time-value", "boolean-value", "string-value")
                .any { cell.hasAttributeNS(OFFICE, it) }) return false
        if (elements(cell, TEXT, "p").any { it.textContent.isNotBlank() }) return false
        if (children(cell).any { it.namespaceURI != TEXT || it.localName != "p" }) return false
        return cell.getAttributeNS(TABLE, "style-name").isBlank() &&
            cell.getAttributeNS(TABLE, "content-validation-name").isBlank()
    }

    private fun expandRepeatedOdsRows(table: Element) {
        val rows = children(table).filter { it.namespaceURI == TABLE && it.localName == "table-row" }
        var expanded = rows.size
        rows.forEach { row ->
            val count = row.getAttributeNS(TABLE, "number-rows-repeated").toIntOrNull() ?: 1
            require(count in 1..100_000 && expanded + count - 1 <= 100_000) {
                "This OpenDocument sheet has too many repeated rows to sort safely."
            }
            row.removeAttributeNS(TABLE, "number-rows-repeated")
            repeat(count - 1) {
                val clone = row.cloneNode(true) as Element
                table.insertBefore(clone, row.nextSibling)
                expanded++
            }
        }
    }

    private fun expandRepeatedOdsCells(row: Element) {
        val cells = children(row).filter { it.namespaceURI == TABLE && it.localName in setOf("table-cell", "covered-table-cell") }
        var expanded = cells.size
        cells.forEach { cell ->
            val count = cell.getAttributeNS(TABLE, "number-columns-repeated").toIntOrNull() ?: 1
            require(count in 1..16_384 && expanded + count - 1 <= 16_384) {
                "This OpenDocument row has too many repeated cells to sort safely."
            }
            cell.removeAttributeNS(TABLE, "number-columns-repeated")
            repeat(count - 1) {
                val clone = cell.cloneNode(true) as Element
                row.insertBefore(clone, cell.nextSibling)
                expanded++
            }
        }
    }

    private fun odsCellAtColumn(row: Element, column: Int): Element? {
        if (column < 0) return null
        var firstColumn = 0
        children(row).filter { it.namespaceURI == TABLE && it.localName in setOf("table-cell", "covered-table-cell") }
            .forEach { cell ->
                val repeat = cell.getAttributeNS(TABLE, "number-columns-repeated").toIntOrNull()
                    ?.takeIf { it > 0 } ?: 1
                if (column in firstColumn until firstColumn + repeat) return cell
                firstColumn += repeat
            }
        return null
    }

    private fun hasOdsCellValue(cell: Element): Boolean =
        cell.hasAttributeNS(TABLE, "formula") ||
            listOf("value", "date-value", "time-value", "boolean-value", "string-value")
                .any { cell.hasAttributeNS(OFFICE, it) } ||
            elements(cell, TEXT, "p").any { it.textContent.isNotBlank() }

    private fun odsFilterDataType(table: Element, op: Op): String {
        val rows = children(table).filter { it.namespaceURI == TABLE && it.localName == "table-row" }
        val sample = rows.drop(op.range.r1).asSequence()
            .mapNotNull { odsCellAtColumn(it, op.column - 1) }
            .firstOrNull(::hasOdsCellValue)
        return when (sample?.getAttributeNS(OFFICE, "value-type")) {
            "float", "currency", "percentage" -> "number"
            "date" -> "date"
            "time" -> "time"
            "boolean" -> "boolean"
            else -> "text"
        }
    }

    private fun odsValue(row: Element, column: Int): String {
        val cell = odsCellAtColumn(row, column) ?: return ""
        return when (cell.getAttributeNS(OFFICE, "value-type")) {
            "float", "currency", "percentage" -> cell.getAttributeNS(OFFICE, "value")
            "date" -> cell.getAttributeNS(OFFICE, "date-value")
            "time" -> cell.getAttributeNS(OFFICE, "time-value")
            "boolean" -> cell.getAttributeNS(OFFICE, "boolean-value")
            else -> elements(cell, TEXT, "p").joinToString(" ") { it.textContent }
        }
    }

    private fun filterOds(doc: Document, table: Element, op: Op) {
        require(op.header && op.values.isNotEmpty() && op.values.size <= 100) {
            "OpenDocument filtering requires a header row and between 1 and 100 selected values."
        }
        val spreadsheet = elements(doc, OFFICE, "spreadsheet").firstOrNull() ?: error("ODS spreadsheet root is missing.")
        val ranges = children(spreadsheet).firstOrNull { it.namespaceURI == TABLE && it.localName == "database-ranges" }
            ?: doc.createElementNS(TABLE, "table:database-ranges").also(spreadsheet::appendChild)
        val sheetName = table.getAttributeNS(TABLE, "name")
        val safeName = "LuoWordFilter_" + sheetName.replace(Regex("[^A-Za-z0-9_]"), "_")
        val range = children(ranges).firstOrNull { it.namespaceURI == TABLE && it.localName == "database-range" &&
            it.getAttributeNS(TABLE, "name") == safeName } ?: doc.createElementNS(TABLE, "table:database-range").also {
            it.setAttributeNS(TABLE, "table:name", safeName); ranges.appendChild(it)
        }
        val startCell = "$" + colName(op.range.c1) + "$" + op.range.r1
        val endCell = "$" + colName(op.range.c2) + "$" + op.range.r2
        val newAddress = "$" + sheetName + "." + startCell + ":" + endCell
        val existingAddress = range.getAttributeNS(TABLE, "target-range-address")
        val existingFilter = children(range).firstOrNull { it.namespaceURI == TABLE && it.localName == "filter" }
        if (existingAddress.isNotBlank() && existingAddress != newAddress) {
            existingFilter?.let(range::removeChild)
        }
        range.setAttributeNS(TABLE, "table:target-range-address", newAddress)
        range.setAttributeNS(TABLE, "table:contains-header", "true")
        range.setAttributeNS(TABLE, "table:display-filter-buttons", "true")
        val filter = if (existingAddress == newAddress && existingFilter != null) existingFilter
            else doc.createElementNS(TABLE, "table:filter").also { range.appendChild(it) }
        val fieldNumber = (op.column - op.range.c1).toString()
        children(filter).filter { it.namespaceURI == TABLE && it.localName == "filter-condition" &&
            it.getAttributeNS(TABLE, "field-number") == fieldNumber }.forEach { filter.removeChild(it) }
        val selectedValues = op.values.distinct()
        require(selectedValues.all { it.length <= 255 && it.none { ch -> ch == '\u0000' } }) {
            "OpenDocument filter values must be 255 characters or fewer."
        }
        val condition = doc.createElementNS(TABLE, "table:filter-condition")
        condition.setAttributeNS(TABLE, "table:field-number", fieldNumber)
        condition.setAttributeNS(TABLE, "table:operator", "=")
        condition.setAttributeNS(TABLE, "table:value", selectedValues.first())
        condition.setAttributeNS(TABLE, "table:data-type", odsFilterDataType(table, op))
        if (selectedValues.size > 1) {
            selectedValues.forEach { value ->
                val item = doc.createElementNS(TABLE, "table:filter-set-item")
                item.setAttributeNS(TABLE, "table:value", value)
                condition.appendChild(item)
            }
        }
        filter.appendChild(condition)
    }

    private fun clearOds(doc: Document, table: Element, op: Op) {
        val spreadsheet = elements(doc, OFFICE, "spreadsheet").firstOrNull() ?: return
        val ranges = children(spreadsheet).firstOrNull { it.namespaceURI == TABLE && it.localName == "database-ranges" } ?: return
        val safeName = "LuoWordFilter_" + table.getAttributeNS(TABLE, "name").replace(Regex("[^A-Za-z0-9_]"), "_")
        val range = children(ranges).firstOrNull { it.namespaceURI == TABLE && it.localName == "database-range" &&
            it.getAttributeNS(TABLE, "name") == safeName } ?: return
        if (op.column < 0) {
            ranges.removeChild(range)
            return
        }
        val sheetName = table.getAttributeNS(TABLE, "name")
        val expectedAddress = "$" + sheetName + ".$" + colName(op.range.c1) + "$" + op.range.r1 +
            ":$" + colName(op.range.c2) + "$" + op.range.r2
        if (range.getAttributeNS(TABLE, "target-range-address") != expectedAddress) {
            ranges.removeChild(range)
            return
        }
        val fieldNumber = (op.column - op.range.c1).toString()
        val filter = children(range).firstOrNull { it.namespaceURI == TABLE && it.localName == "filter" } ?: return
        children(filter).filter { it.namespaceURI == TABLE && it.localName == "filter-condition" &&
            it.getAttributeNS(TABLE, "field-number") == fieldNumber }.forEach { filter.removeChild(it) }
        if (children(filter).none { it.namespaceURI == TABLE && it.localName == "filter-condition" }) {
            ranges.removeChild(range)
        }
    }

    private fun parseOp(json: JSONObject): Op {
        val type = json.optString("type")
        require(type in setOf("sort", "filter", "clearFilter")) { "Unknown spreadsheet operation." }
        val range = parseRange(json.optString("range"))
        val colRaw = json.optString("column")
        val column = if (type == "clearFilter" && colRaw.isBlank()) -1 else columnIndex(colRaw)
        if (column >= 0) require(column in range.c1..range.c2) { "The sort/filter column must be inside the selected range." }
        val values = json.optJSONArray("values")?.let { arr -> (0 until arr.length()).map { arr.optString(it) } }
            ?: json.optString("value").takeIf { it.isNotBlank() }?.let(::listOf).orEmpty()
        return Op(type, json.optInt("sheet", 0), range, column, json.optBoolean("ascending", true), json.optBoolean("hasHeader", true), values)
    }

    private fun parseRange(value: String): Range {
        require(value.length <= 40 && value.contains(':')) { "Enter a range such as A1:D20." }
        val parts = value.trim().split(':'); require(parts.size == 2)
        val a = cellAddress(parts[0]); val b = cellAddress(parts[1])
        require(a.first <= b.first && a.second <= b.second && b.second - a.second <= 100_000) { "Invalid or oversized spreadsheet range." }
        return Range(a.first, a.second, b.first, b.second)
    }

    private fun cellAddress(value: String): Pair<Int, Int> {
        val m = Regex("^\\$?([A-Za-z]{1,3})\\$?(\\d{1,7})$").matchEntire(value.trim())
            ?: throw IllegalArgumentException("Invalid cell address: $value")
        return columnIndex(m.groupValues[1]) to (m.groupValues[2].toIntOrNull() ?: error("Invalid row number."))
    }

    private fun columnIndex(value: String): Int {
        require(value.matches(Regex("^[A-Za-z]{1,3}$"))) { "Enter a column such as A or AB." }
        var n = 0; value.uppercase().forEach { n = n * 26 + (it - 'A' + 1) }; return n
    }
    private fun colName(value: Int): String {
        var n = value; val out = StringBuilder()
        while (n > 0) { val d = (n - 1) % 26; out.append(('A'.code + d).toChar()); n = (n - 1) / 26 }
        return out.reverse().toString()
    }
    private fun rangeText(r: Range) = colName(r.c1) + r.r1 + ":" + colName(r.c2) + r.r2
    private fun overlaps(a: Range, b: Range) = a.c1 <= b.c2 && a.c2 >= b.c1 && a.r1 <= b.r2 && a.r2 >= b.r1
    private fun compareCell(a: String, b: String): Int {
        if (a.isEmpty() && b.isNotEmpty()) return 1
        if (b.isEmpty() && a.isNotEmpty()) return -1
        val x = a.toBigDecimalOrNull(); val y = b.toBigDecimalOrNull()
        return if (x != null && y != null) x.compareTo(y) else a.compareTo(b, ignoreCase = true)
    }
    private fun resolvePath(base: String, target: String): String {
        if (target.startsWith("/")) return target.removePrefix("/")
        val stack = mutableListOf<String>()
        (base.substringBeforeLast('/') + "/" + target).split('/').forEach { when (it) {
            "", "." -> Unit
            ".." -> if (stack.isNotEmpty()) stack.removeAt(stack.lastIndex)
            else -> stack += it
        } }
        return stack.joinToString("/")
    }
    private fun readPackage(bytes: ByteArray): LinkedHashMap<String, ByteArray> {
        val out = LinkedHashMap<String, ByteArray>(); var total = 0L
        ZipInputStream(ByteArrayInputStream(bytes)).use { zip -> while (true) {
            val entry = zip.nextEntry ?: break
            if (!entry.isDirectory) {
                val data = ByteArrayOutputStream(); val buffer = ByteArray(32 * 1024)
                while (true) { val n = zip.read(buffer); if (n < 0) break; total += n
                    require(total <= MAX_EXPANDED_BYTES) { "Workbook exceeds Luo Word's safe package limit." }
                    data.write(buffer, 0, n)
                }
                out[entry.name] = data.toByteArray()
                require(out.size <= MAX_ENTRIES) { "Workbook contains too many package entries." }
            }
            zip.closeEntry()
        } }
        return out
    }
    private fun writePackage(entries: Map<String, ByteArray>) = ByteArrayOutputStream().use { out ->
        ZipOutputStream(out).use { zip -> entries.forEach { (name, bytes) ->
            zip.putNextEntry(ZipEntry(name)); zip.write(bytes); zip.closeEntry()
        } }; out.toByteArray()
    }
    private fun parse(bytes: ByteArray): Document = secureFactory().newDocumentBuilder().parse(ByteArrayInputStream(bytes))
    private fun secureFactory() = DocumentBuilderFactory.newInstance().apply {
        isNamespaceAware = true; isXIncludeAware = false; setExpandEntityReferences(false)
        setFeature("http://apache.org/xml/features/disallow-doctype-decl", true)
        setFeature("http://xml.org/sax/features/external-general-entities", false)
        setFeature("http://xml.org/sax/features/external-parameter-entities", false)
        runCatching { setAttribute("http://javax.xml.XMLConstants/property/accessExternalDTD", "") }
        runCatching { setAttribute("http://javax.xml.XMLConstants/property/accessExternalSchema", "") }
    }
    private fun serialize(doc: Document): ByteArray {
        val transformer = TransformerFactory.newInstance().apply {
            setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true)
            runCatching { setAttribute("http://javax.xml.XMLConstants/property/accessExternalDTD", "") }
            runCatching { setAttribute("http://javax.xml.XMLConstants/property/accessExternalStylesheet", "") }
        }.newTransformer().apply { setOutputProperty(OutputKeys.ENCODING, "UTF-8"); setOutputProperty(OutputKeys.OMIT_XML_DECLARATION, "no") }
        return ByteArrayOutputStream().use { out -> transformer.transform(DOMSource(doc), StreamResult(out)); out.toByteArray() }
    }
    private fun elements(node: Node, ns: String, name: String): List<Element> {
        val nodes = (node as? Document)?.getElementsByTagNameNS(ns, name)
            ?: (node as? Element)?.getElementsByTagNameNS(ns, name) ?: return emptyList()
        return (0 until nodes.length).mapNotNull { nodes.item(it) as? Element }
    }
    private fun children(parent: Element): List<Element> {
        val out = mutableListOf<Element>(); var node = parent.firstChild
        while (node != null) { if (node is Element) out += node; node = node.nextSibling }
        return out
    }
}
