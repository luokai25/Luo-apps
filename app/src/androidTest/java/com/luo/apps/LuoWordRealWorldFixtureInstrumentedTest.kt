package com.luo.apps

import android.util.Base64
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.ByteArrayInputStream
import java.io.File
import java.util.zip.ZipInputStream

/**
 * Real-world RTL fixture from LibreOffice core's Writer ODF-export QA suite:
 * sw/qa/extras/odfexport/data/arabic-zero-numbering.docx
 * Source repository: https://github.com/LibreOffice/core (MPL-2.0).
 */
@RunWith(AndroidJUnit4::class)
class LuoWordRealWorldFixtureInstrumentedTest {
    @Test
    fun opensExportsAndReopensLibreOfficeArabicNumberingDocx() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val encoded = """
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
        """.trimIndent()
        val bytes = Base64.decode(encoded, Base64.DEFAULT)
        val fixture = File(context.cacheDir, "arabic-zero-numbering-fixture.docx")
        val exported = File(context.cacheDir, "arabic-zero-numbering-roundtrip.docx")
        var first: LuoWordSession? = null
        var second: LuoWordSession? = null
        try {
            fixture.writeBytes(bytes)
            val firstSession = LuoDocumentEngine.openFile(
                context, fixture, "arabic-zero-numbering.docx", "fixture-libreoffice-arabic"
            )
            first = firstSession
            assertTrue("The real-world DOCX must render at least one page.", firstSession.pages.isNotEmpty())
            assertTrue("The real-world DOCX must remain editable.", firstSession.canEdit)
            val output = firstSession.exportBytes(null, null)
            assertTrue("The DOCX export must contain bytes.", output.isNotEmpty())
            val xmlParts = ZipInputStream(ByteArrayInputStream(output)).use { zip ->
                val values = mutableListOf<String>()
                while (true) {
                    val entry = zip.nextEntry ?: break
                    if (!entry.isDirectory && entry.name.endsWith(".xml")) values += zip.readBytes().toString(Charsets.UTF_8)
                    zip.closeEntry()
                }
                values
            }
            assertTrue("The exported DOCX must retain its native document part.", xmlParts.any { it.contains("w:document") })
            assertTrue("The fixture must exercise Arabic numbering properties.",
                xmlParts.any { it.contains("numPr") || it.contains("numFmt") })
            exported.writeBytes(output)
            val secondSession = LuoDocumentEngine.openFile(
                context, exported, "arabic-zero-numbering-roundtrip.docx", "fixture-libreoffice-arabic-roundtrip"
            )
            second = secondSession
            assertTrue("The exported DOCX must reopen and render.", secondSession.pages.isNotEmpty())
        } finally {
            second?.close()
            first?.close()
            fixture.delete()
            exported.delete()
        }
    }
}
