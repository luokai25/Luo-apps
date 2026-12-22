package com.luo.apps

import android.content.Context
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.CRC32
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

@RunWith(AndroidJUnit4::class)
class LuoDocumentFormatCompatibilityInstrumentedTest {
    private val context: Context get() = InstrumentationRegistry.getInstrumentation().targetContext

    @Test
    fun modernOfficeAndOpenDocumentFormatsOpenRenderAndRoundTrip() {
        val fixtures = listOf(
            "docx" to docx(),
            "xlsx" to xlsx(),
            "pptx" to pptx(),
            "odt" to odf("application/vnd.oasis.opendocument.text", "text"),
            "ods" to odf("application/vnd.oasis.opendocument.spreadsheet", "spreadsheet"),
            "odp" to odf("application/vnd.oasis.opendocument.presentation", "presentation")
        )
        fixtures.forEach { (extension, bytes) ->
            val source = File(context.cacheDir, "luo-compat-${extension}-${System.nanoTime()}.$extension")
            source.writeBytes(bytes)
            var first: LuoWordSession? = null
            var second: LuoWordSession? = null
            try {
                val opened = LuoDocumentEngine.openFile(context, source, source.name, "compat-$extension")
                first = opened
                assertTrue("$extension should render at least one preview page.", opened.pages.isNotEmpty())
                assertTrue("$extension should expose editing in this format adapter.", opened.canEdit)
                val saved = opened.exportBytes(null, null)
                assertTrue("$extension round-trip should produce bytes.", saved.isNotEmpty())
                val copy = File(context.cacheDir, "luo-compat-roundtrip-${extension}-${System.nanoTime()}.$extension")
                copy.writeBytes(saved)
                try {
                    val reopened = LuoDocumentEngine.openFile(context, copy, copy.name, "compat-roundtrip-$extension")
                    second = reopened
                    assertTrue("$extension round-trip should reopen.", reopened.pages.isNotEmpty())
                } finally {
                    copy.delete()
                }
            } finally {
                second?.close()
                first?.close()
                source.delete()
            }
        }
    }

    private fun docx(): ByteArray {
        val word = "http://schemas.openxmlformats.org/wordprocessingml/2006/main"
        val rel = "http://schemas.openxmlformats.org/package/2006/relationships"
        val document = """<?xml version="1.0" encoding="UTF-8"?><w:document xmlns:w="$word"><w:body><w:p><w:r><w:t>Luo DOCX compatibility</w:t></w:r></w:p><w:sectPr/></w:body></w:document>"""
        return zip(mapOf(
            "[Content_Types].xml" to contentTypes("word/document.xml","application/vnd.openxmlformats-officedocument.wordprocessingml.document.main+xml"),
            "_rels/.rels" to """<Relationships xmlns="$rel"><Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument" Target="word/document.xml"/></Relationships>""",
            "word/document.xml" to document
        ))
    }

    private fun xlsx(): ByteArray {
        val main = "http://schemas.openxmlformats.org/spreadsheetml/2006/main"
        val rel = "http://schemas.openxmlformats.org/officeDocument/2006/relationships"
        val pkg = "http://schemas.openxmlformats.org/package/2006/relationships"
        return zip(mapOf(
            "[Content_Types].xml" to contentTypes("xl/workbook.xml","application/vnd.openxmlformats-officedocument.spreadsheetml.sheet.main+xml")
                .replace("</Types>", """<Override PartName="/xl/worksheets/sheet1.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.worksheet+xml"/></Types>"""),
            "_rels/.rels" to """<Relationships xmlns="$pkg"><Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument" Target="xl/workbook.xml"/></Relationships>""",
            "xl/workbook.xml" to """<workbook xmlns="$main" xmlns:r="$rel"><sheets><sheet name="Sheet1" sheetId="1" r:id="rId1"/></sheets></workbook>""",
            "xl/_rels/workbook.xml.rels" to """<Relationships xmlns="$pkg"><Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/worksheet" Target="worksheets/sheet1.xml"/></Relationships>""",
            "xl/worksheets/sheet1.xml" to """<worksheet xmlns="$main"><sheetData><row r="1"><c r="A1" t="inlineStr"><is><t>Luo XLSX compatibility</t></is></c></row></sheetData></worksheet>"""
        ))
    }

    private fun pptx(): ByteArray {
        val p = "http://schemas.openxmlformats.org/presentationml/2006/main"
        val a = "http://schemas.openxmlformats.org/drawingml/2006/main"
        val r = "http://schemas.openxmlformats.org/officeDocument/2006/relationships"
        val pkg = "http://schemas.openxmlformats.org/package/2006/relationships"
        val slide = """<p:sld xmlns:p="$p" xmlns:a="$a"><p:cSld><p:spTree>
            <p:nvGrpSpPr><p:cNvPr id="1" name=""/><p:cNvGrpSpPr/><p:nvPr/></p:nvGrpSpPr>
            <p:grpSpPr><a:xfrm><a:off x="0" y="0"/><a:ext cx="0" cy="0"/><a:chOff x="0" y="0"/><a:chExt cx="0" cy="0"/></a:xfrm></p:grpSpPr>
            <p:sp><p:nvSpPr><p:cNvPr id="2" name="Text"/><p:cNvSpPr/><p:nvPr/></p:nvSpPr><p:spPr/>
              <p:txBody><a:bodyPr/><a:lstStyle/><a:p><a:r><a:rPr lang="en-US"/><a:t>Luo PPTX compatibility</a:t></a:r><a:endParaRPr lang="en-US"/></a:p></p:txBody>
            </p:sp>
          </p:spTree></p:cSld></p:sld>"""
        return zip(mapOf(
            "[Content_Types].xml" to contentTypes("ppt/presentation.xml","application/vnd.openxmlformats-officedocument.presentationml.presentation.main+xml")
                .replace("</Types>", """<Override PartName="/ppt/slides/slide1.xml" ContentType="application/vnd.openxmlformats-officedocument.presentationml.slide+xml"/></Types>"""),
            "_rels/.rels" to """<Relationships xmlns="$pkg"><Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument" Target="ppt/presentation.xml"/></Relationships>""",
            "ppt/presentation.xml" to """<p:presentation xmlns:p="$p" xmlns:r="$r"><p:sldIdLst><p:sldId id="256" r:id="rId1"/></p:sldIdLst><p:sldSz cx="9144000" cy="6858000"/></p:presentation>""",
            "ppt/_rels/presentation.xml.rels" to """<Relationships xmlns="$pkg"><Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/slide" Target="slides/slide1.xml"/></Relationships>""",
            "ppt/slides/slide1.xml" to slide
        ))
    }

    private fun contentTypes(path: String, type: String) =
        """<Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types"><Default Extension="rels" ContentType="application/vnd.openxmlformats-package.relationships+xml"/><Default Extension="xml" ContentType="application/xml"/><Override PartName="/$path" ContentType="$type"/></Types>"""

    private fun odf(mime: String, bodyType: String): ByteArray {
        val office = "urn:oasis:names:tc:opendocument:xmlns:office:1.0"
        val text = "urn:oasis:names:tc:opendocument:xmlns:text:1.0"
        val table = "urn:oasis:names:tc:opendocument:xmlns:table:1.0"
        val draw = "urn:oasis:names:tc:opendocument:xmlns:drawing:1.0"
        val body = when (bodyType) {
            "text" -> """<office:text><text:p>Luo ODT compatibility</text:p></office:text>"""
            "spreadsheet" -> """<office:spreadsheet><table:table table:name="Sheet1"><table:table-row><table:table-cell office:value-type="string"><text:p>Luo ODS compatibility</text:p></table:table-cell></table:table-row></table:table></office:spreadsheet>"""
            else -> """<office:presentation><draw:page draw:name="Slide1" draw:style-name="dp1"><draw:frame draw:style-name="gr1" draw:name="Text" svg:width="8cm" svg:height="2cm" svg:x="1cm" svg:y="1cm"><draw:text-box><text:p>Luo ODP compatibility</text:p></draw:text-box></draw:frame></draw:page></office:presentation>"""
        }
        val svg = "urn:oasis:names:tc:opendocument:xmlns:svg-compatible:1.0"
        val content = """<?xml version="1.0" encoding="UTF-8"?><office:document-content xmlns:office="$office" xmlns:text="$text" xmlns:table="$table" xmlns:draw="$draw" xmlns:svg="$svg" office:version="1.3"><office:automatic-styles/><office:body>$body</office:body></office:document-content>"""
        val manifestNs = "urn:oasis:names:tc:opendocument:xmlns:manifest:1.0"
        val manifest = """<?xml version="1.0" encoding="UTF-8"?><manifest:manifest xmlns:manifest="$manifestNs" manifest:version="1.3"><manifest:file-entry manifest:full-path="/" manifest:media-type="$mime"/><manifest:file-entry manifest:full-path="content.xml" manifest:media-type="text/xml"/></manifest:manifest>"""
        return odfZip(mime, mapOf("content.xml" to content, "META-INF/manifest.xml" to manifest))
    }

    private fun zip(entries: Map<String, String>): ByteArray = ByteArrayOutputStream().use { out ->
        ZipOutputStream(out).use { zip -> entries.forEach { (name, content) ->
            zip.putNextEntry(ZipEntry(name)); zip.write(content.toByteArray(Charsets.UTF_8)); zip.closeEntry()
        } }
        out.toByteArray()
    }

    private fun odfZip(mime: String, entries: Map<String, String>): ByteArray = ByteArrayOutputStream().use { out ->
        ZipOutputStream(out).use { zip ->
            val bytes = mime.toByteArray(Charsets.US_ASCII)
            val crc = CRC32().apply { update(bytes) }
            zip.putNextEntry(ZipEntry("mimetype").apply { method = ZipEntry.STORED; size = bytes.size.toLong(); compressedSize = bytes.size.toLong(); this.crc = crc.value })
            zip.write(bytes); zip.closeEntry()
            entries.forEach { (name, content) ->
                zip.putNextEntry(ZipEntry(name)); zip.write(content.toByteArray(Charsets.UTF_8)); zip.closeEntry()
            }
        }
        out.toByteArray()
    }
}
