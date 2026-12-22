package com.luo.apps

import android.content.Context
import android.graphics.Color
import android.graphics.Paint
import android.graphics.pdf.PdfDocument
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.io.MemoryUsageSetting
import com.tom_roush.pdfbox.text.PDFTextStripper
import java.io.File
import java.io.FileOutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class LuoWordEngineInstrumentedTest {
    private val context: Context
        get() = InstrumentationRegistry.getInstrumentation().targetContext

    @Test
    fun opensPdfIntoOfflineDocumentPreview() {
        val source = createSamplePdf()
        val session = LuoDocumentEngine.openFile(context, source, "sample.pdf", "instrumented-preview")
        try {
            assertTrue(session.isPdf)
            assertTrue(session.pages.isNotEmpty())
            assertTrue(File(session.renderDirectory, session.pages.first().relativePath).isFile)
        } finally {
            session.close()
            source.delete()
        }
    }

    @Test
    fun permanentRedactionRemovesSelectableTextLayer() {
        PDFBoxResourceLoader.init(context)
        val source = createSamplePdf()
        val redactions = """[{"page":0,"left":0.04,"top":0.10,"right":0.90,"bottom":0.30}]"""
        val bytes = LuoPdfPermanentRedactor.redact(context, source.readBytes(), redactions, null)
        val output = File(context.cacheDir, "luoword-redaction-check.pdf")
        output.writeBytes(bytes)
        try {
            PDDocument.load(output, MemoryUsageSetting.setupTempFileOnly()).use { document ->
                assertEquals("", PDFTextStripper().getText(document).trim())
            }
        } finally {
            source.delete()
            output.delete()
        }
    }

    private fun createSamplePdf(): File {
        val file = File(context.cacheDir, "luoword-sample-${System.nanoTime()}.pdf")
        val document = PdfDocument()
        try {
            val page = document.startPage(PdfDocument.PageInfo.Builder(400, 500, 1).create())
            val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.BLACK
                textSize = 30f
            }
            page.canvas.drawText("CONFIDENTIAL CONTENT", 24f, 120f, paint)
            document.finishPage(page)
            FileOutputStream(file).use { document.writeTo(it) }
        } finally {
            document.close()
        }
        return file
    }
}
