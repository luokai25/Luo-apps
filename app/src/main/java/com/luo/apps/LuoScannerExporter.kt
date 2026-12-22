package com.luo.apps

import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

internal object LuoScannerExporter {
    data class Table(val headers: List<String>, val rows: List<List<String>>)

    fun hasTables(markdown: String): Boolean = extractTables(markdown).isNotEmpty()

    fun export(format: String, title: String, markdown: String, pageCount: Int): ByteArray {
        return when (format.lowercase()) {
            "md" -> markdown.toByteArray(Charsets.UTF_8)
            "txt" -> plainText(markdown).toByteArray(Charsets.UTF_8)
            "html" -> html(title, markdown).toByteArray(Charsets.UTF_8)
            "json" -> json(title, markdown, pageCount).toByteArray(Charsets.UTF_8)
            "csv" -> csv(markdown).toByteArray(Charsets.UTF_8)
            "docx" -> docx(markdown)
            "pdf" -> pdf(title, markdown)
            else -> error("Unsupported export format: $format")
        }
    }

    private fun plainText(markdown: String): String = markdown
        .replace(Regex("(?m)^#{1,6}\\s*"), "")
        .replace(Regex("(?m)^\\s*[-*+]\\s+"), "• ")
        .replace(Regex("(?m)^\\s*>\\s?"), "")
        .replace(Regex("\\*\\*(.*?)\\*\\*"), "$1")
        .replace(Regex("(?<!\\*)\\*(?!\\s)(.*?)(?<!\\s)\\*(?!\\*)"), "$1")
        .replace(Regex("`{1,3}"), "")

    private fun escapeHtml(value: String): String = value
        .replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
        .replace("\"", "&quot;").replace("'", "&#39;")

    private fun html(title: String, markdown: String): String {
        val lines = markdown.lines()
        val body = buildString {
            var index = 0
            while (index < lines.size) {
                val trimmed = lines[index].trim()
                if (trimmed.startsWith("|")) {
                    val block = mutableListOf<String>()
                    while (index < lines.size && lines[index].trim().startsWith("|")) block += lines[index++]
                    val rows = block.map { it.trim().trim('|').split('|').map(String::trim) }.filterNot { row ->
                        row.isNotEmpty() && row.all { cell -> cell.isNotEmpty() && cell.all { it == '-' || it == ':' || it == ' ' } }
                    }
                    append("<table><tbody>")
                    rows.forEachIndexed { rowIndex, cells ->
                        append("<tr>")
                        cells.forEach { cell ->
                            val tag = if (rowIndex == 0) "th" else "td"
                            append("<$tag>${escapeHtml(cell)}</$tag>")
                        }
                        append("</tr>")
                    }
                    append("</tbody></table>")
                } else {
                    when {
                        trimmed.startsWith("###### ") -> append("<h6>${escapeHtml(trimmed.drop(7))}</h6>")
                        trimmed.startsWith("##### ") -> append("<h5>${escapeHtml(trimmed.drop(6))}</h5>")
                        trimmed.startsWith("#### ") -> append("<h4>${escapeHtml(trimmed.drop(5))}</h4>")
                        trimmed.startsWith("### ") -> append("<h3>${escapeHtml(trimmed.drop(4))}</h3>")
                        trimmed.startsWith("## ") -> append("<h2>${escapeHtml(trimmed.drop(3))}</h2>")
                        trimmed.startsWith("# ") -> append("<h1>${escapeHtml(trimmed.drop(2))}</h1>")
                        trimmed.startsWith("- [ ] ") -> append("<p>☐ ${escapeHtml(trimmed.drop(6))}</p>")
                        trimmed.startsWith("- [x] ", true) -> append("<p>☑ ${escapeHtml(trimmed.drop(6))}</p>")
                        trimmed.startsWith("- ") || trimmed.startsWith("* ") -> append("<p>• ${escapeHtml(trimmed.drop(2))}</p>")
                        trimmed.startsWith("> ") -> append("<blockquote>${escapeHtml(trimmed.drop(2))}</blockquote>")
                        trimmed.startsWith("```") -> append("<pre><code>")
                        trimmed.isBlank() -> append("")
                        else -> append("<p>${escapeHtml(trimmed)}</p>")
                    }
                    index++
                }
            }
        }
        return "<!doctype html><html lang=\"en\"><head><meta charset=\"utf-8\"><meta name=\"viewport\" content=\"width=device-width,initial-scale=1\"><title>${escapeHtml(title)}</title><style>body{font:16px/1.65 system-ui,sans-serif;max-width:850px;margin:40px auto;padding:0 20px;color:#202632}h1,h2,h3{line-height:1.25}table{border-collapse:collapse;width:100%;margin:18px 0}th,td{border:1px solid #ccd2dc;padding:8px;text-align:left}th{background:#f3f5f8}blockquote{border-left:3px solid #9aa7b8;padding-left:12px;color:#586579}</style></head><body>$body</body></html>"
    }

    private fun json(title: String, markdown: String, pageCount: Int): String {
        val tables = JSONArray()
        extractTables(markdown).forEach { table ->
            val rows = JSONArray()
            table.rows.forEach { row -> rows.put(JSONArray(row)) }
            tables.put(JSONObject().put("headers", JSONArray(table.headers)).put("rows", rows))
        }
        return JSONObject()
            .put("title", title)
            .put("pageCount", pageCount)
            .put("markdown", markdown)
            .put("plainText", plainText(markdown))
            .put("tables", tables)
            .toString(2)
    }

    private fun extractTables(markdown: String): List<Table> {
        val lines = markdown.lines()
        val tables = mutableListOf<Table>()
        var index = 0
        while (index < lines.size) {
            if (!lines[index].trim().startsWith("|")) { index++; continue }
            val block = mutableListOf<String>()
            while (index < lines.size && lines[index].trim().startsWith("|")) block += lines[index++]
            if (block.isEmpty()) continue
            fun cells(line: String) = line.trim().trim('|').split('|').map { it.trim() }
            val headers = cells(block.first())
            val data = block.drop(1).filterNot { row ->
                cells(row).all { cell -> cell.isNotEmpty() && cell.all { it == '-' || it == ':' || it == ' ' } }
            }.map(::cells)
            if (headers.isNotEmpty() && data.isNotEmpty()) tables += Table(headers, data)
        }
        return tables
    }

    private fun csv(markdown: String): String {
        val table = extractTables(markdown).firstOrNull()
            ?: throw IllegalArgumentException("CSV export needs at least one Markdown table.")
        fun quote(value: String) = "\"" + value.replace("\"", "\"\"") + "\""
        return (listOf(table.headers) + table.rows).joinToString("\r\n") { row ->
            row.joinToString(",") { quote(it) }
        }
    }

    private fun xmlEscape(value: String): String = value
        .replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
        .replace("\"", "&quot;").replace("'", "&apos;")

    private fun docx(markdown: String): ByteArray {
        val documentXml = buildString {
            append("<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?><w:document xmlns:w=\"http://schemas.openxmlformats.org/wordprocessingml/2006/main\"><w:body>")
            markdown.lines().forEach { line ->
                val value = line.trimEnd()
                if (value.isBlank()) append("<w:p/>")
                else append("<w:p><w:r><w:t xml:space=\"preserve\">${xmlEscape(value)}</w:t></w:r></w:p>")
            }
            append("<w:sectPr><w:pgSz w:w=\"12240\" w:h=\"15840\"/><w:pgMar w:top=\"1440\" w:right=\"1440\" w:bottom=\"1440\" w:left=\"1440\"/></w:sectPr></w:body></w:document>")
        }
        return ByteArrayOutputStream().use { bytes ->
            ZipOutputStream(bytes).use { zip ->
                fun entry(name: String, content: String) {
                    zip.putNextEntry(ZipEntry(name))
                    zip.write(content.toByteArray(Charsets.UTF_8))
                    zip.closeEntry()
                }
                entry("[Content_Types].xml", "<?xml version=\"1.0\" encoding=\"UTF-8\"?><Types xmlns=\"http://schemas.openxmlformats.org/package/2006/content-types\"><Default Extension=\"rels\" ContentType=\"application/vnd.openxmlformats-package.relationships+xml\"/><Default Extension=\"xml\" ContentType=\"application/xml\"/><Override PartName=\"/word/document.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.wordprocessingml.document.main+xml\"/></Types>")
                entry("_rels/.rels", "<?xml version=\"1.0\" encoding=\"UTF-8\"?><Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\"><Relationship Id=\"rId1\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument\" Target=\"word/document.xml\"/></Relationships>")
                entry("word/document.xml", documentXml)
            }
            bytes.toByteArray()
        }
    }

    private fun pdf(title: String, markdown: String): ByteArray {
        val document = PdfDocument()
        val bodyPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = android.graphics.Color.rgb(35, 42, 52); textSize = 11f; typeface = Typeface.create("sans-serif", Typeface.NORMAL) }
        val titlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = android.graphics.Color.rgb(18, 32, 50); textSize = 20f; typeface = Typeface.create("sans-serif", Typeface.BOLD) }
        val footerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = android.graphics.Color.rgb(112, 122, 136)
            textSize = 8f
            typeface = Typeface.create("sans-serif", Typeface.NORMAL)
        }
        val footerLinePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = android.graphics.Color.rgb(218, 224, 232)
            strokeWidth = 0.7f
        }
        val pageWidth = 595
        val pageHeight = 842
        val margin = 48f
        val maxWidth = pageWidth - margin * 2
        var pageNumber = 0
        var page: PdfDocument.Page? = null
        var y = 0f
        fun startPage() {
            pageNumber++
            val info = PdfDocument.PageInfo.Builder(pageWidth, pageHeight, pageNumber).create()
            page = document.startPage(info)
            y = margin
            if (pageNumber == 1) {
                page!!.canvas.drawText(title.take(70), margin, y + 12f, titlePaint)
                y += 38f
            }
        }
        fun finishPage() {
            page?.let { current ->
                val footerY = pageHeight - 28f
                current.canvas.drawLine(margin, footerY - 13f, pageWidth - margin, footerY - 13f, footerLinePaint)
                current.canvas.drawText("Luo Scanner  ·  Page $pageNumber", margin, footerY, footerPaint)
                document.finishPage(current)
            }
            page = null
        }
        fun drawLine(text: String, size: Float = 11f, bold: Boolean = false) {
            bodyPaint.textSize = size
            bodyPaint.typeface = Typeface.create("sans-serif", if (bold) Typeface.BOLD else Typeface.NORMAL)
            val content = text.ifBlank { " " }
            var rest = content
            while (rest.isNotEmpty()) {
                if (page == null || y > pageHeight - margin) {
                    if (page != null) finishPage()
                    startPage()
                }
                val count = bodyPaint.breakText(rest, true, maxWidth, null).coerceAtLeast(1)
                val part = rest.substring(0, count)
                page!!.canvas.drawText(part, margin, y, bodyPaint)
                rest = rest.substring(count)
                y += size + 7f
            }
        }
        try {
            startPage()
            markdown.lines().forEach { line ->
                when {
                    line.startsWith("# ") -> { y += 8f; drawLine(line.removePrefix("# "), 17f, true); y += 3f }
                    line.startsWith("## ") -> { y += 5f; drawLine(line.removePrefix("## "), 14f, true) }
                    line.startsWith("### ") -> drawLine(line.removePrefix("### "), 12f, true)
                    else -> drawLine(plainText(line), 11f)
                }
            }
            finishPage()
            return ByteArrayOutputStream().use { output -> document.writeTo(output); output.toByteArray() }
        } finally {
            if (page != null) finishPage()
            document.close()
        }
    }
}
