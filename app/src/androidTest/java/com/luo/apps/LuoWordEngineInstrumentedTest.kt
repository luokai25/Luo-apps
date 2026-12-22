package com.luo.apps

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Paint
import android.graphics.pdf.PdfDocument
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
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

    @Test
    fun permanentPdfReplacementRemovesSourceTextAndRendersReplacement() {
        PDFBoxResourceLoader.init(context)
        val source = createSamplePdf()
        val redactions = """[{"page":0,"left":0.04,"top":0.10,"right":0.90,"bottom":0.30,"replacementText":"تم الاستبدال","fontSizeRatio":0.025,"textColor":"#111111","fontFamily":"sans-serif","bold":true}]"""
        val bytes = LuoPdfPermanentRedactor.redact(context, source.readBytes(), redactions, null)
        val output = File(context.cacheDir, "luoword-replacement-check.pdf")
        output.writeBytes(bytes)
        try {
            PDDocument.load(output, MemoryUsageSetting.setupTempFileOnly()).use { document ->
                assertEquals("", PDFTextStripper().getText(document).trim())
            }
            ParcelFileDescriptor.open(output, ParcelFileDescriptor.MODE_READ_ONLY).use { descriptor ->
                PdfRenderer(descriptor).use { renderer ->
                    renderer.openPage(0).use { page ->
                        val bitmap = Bitmap.createBitmap(page.width, page.height, Bitmap.Config.ARGB_8888)
                        try {
                            page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_PRINT)
                            var darkPixels = 0
                            for (y in 0 until bitmap.height) {
                                for (x in 0 until bitmap.width) {
                                    val pixel = bitmap.getPixel(x, y)
                                    if (android.graphics.Color.red(pixel) < 180 &&
                                        android.graphics.Color.green(pixel) < 180 &&
                                        android.graphics.Color.blue(pixel) < 180
                                    ) darkPixels++
                                }
                            }
                            assertTrue("Replacement text should remain visible in the redacted PDF.", darkPixels > 0)
                        } finally {
                            bitmap.recycle()
                        }
                    }
                }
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
