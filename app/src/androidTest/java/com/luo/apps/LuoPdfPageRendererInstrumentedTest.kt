package com.luo.apps

import android.graphics.Paint
import android.graphics.pdf.PdfDocument
import android.net.Uri
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.io.FileOutputStream

@RunWith(AndroidJUnit4::class)
class LuoPdfPageRendererInstrumentedTest {
    @Test fun rendersPagesWithinBitmapBudgetAndClampsRequestedPage() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val file = File(context.cacheDir, "luo-pdf-renderer-${System.nanoTime()}.pdf")
        val document = PdfDocument()
        try {
            repeat(2) { index ->
                val info = PdfDocument.PageInfo.Builder(1200, 1600, index + 1).create()
                val page = document.startPage(info)
                page.canvas.drawText("Luo PDF page ${index + 1}", 48f, 80f, Paint(Paint.ANTI_ALIAS_FLAG))
                document.finishPage(page)
            }
            FileOutputStream(file).use { document.writeTo(it) }
        } finally { document.close() }
        try {
            val second = renderLuoPdfPage(context, Uri.fromFile(file), 1)
            try {
                assertEquals(1, second.pageIndex)
                assertEquals(2, second.pageCount)
                assertTrue(second.bitmap.width.toLong() * second.bitmap.height <= 3_000_000L)
            } finally { if (!second.bitmap.isRecycled) second.bitmap.recycle() }
            val clamped = renderLuoPdfPage(context, Uri.fromFile(file), 99)
            try {
                assertEquals(1, clamped.pageIndex)
                assertEquals(2, clamped.pageCount)
            } finally { if (!clamped.bitmap.isRecycled) clamped.bitmap.recycle() }
        } finally { file.delete() }
    }
}
