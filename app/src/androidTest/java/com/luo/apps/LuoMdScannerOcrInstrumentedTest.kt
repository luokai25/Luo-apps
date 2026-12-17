package com.luo.apps

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.text.Layout
import android.text.StaticLayout
import android.text.TextDirectionHeuristics
import android.text.TextPaint
import android.net.Uri
import androidx.core.content.FileProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.googlecode.tesseract.android.TessBaseAPI
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

@RunWith(AndroidJUnit4::class)
class LuoMdScannerOcrInstrumentedTest {
    @Test
    fun bundledModelsRecognizeArabicAndEnglishFromCameraLikeJpeg() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val dataPath = prepareLuoTesseractData(context)
        assertTrue("Tesseract datapath must end with a separator", dataPath.endsWith("/"))
        val tessdata = File(dataPath, "tessdata")
        assertTrue("Arabic model is missing or truncated", File(tessdata, "ara.traineddata").length() == 1_432_056L)
        assertTrue("English model is missing or truncated", File(tessdata, "eng.traineddata").length() == 4_113_088L)

        val tess = TessBaseAPI()
        assertTrue("Bundled ara+eng OCR models must initialize", tess.init(dataPath, "ara+eng"))
        val source = renderTextPage()
        val matrix = Matrix().apply { postRotate(1.4f) }
        val cameraLike = Bitmap.createBitmap(source, 0, 0, source.width, source.height, matrix, true)
        val captureDir = File(context.cacheDir, "md-scanner-capture").apply { mkdirs() }
        val imageFile = File.createTempFile("luo-ocr-camera-", ".jpg", captureDir)
        val contentUri = FileProvider.getUriForFile(context, "${context.packageName}.provider", imageFile)
        try {
            imageFile.outputStream().use { output ->
                assertTrue("Could not encode camera-like JPEG", cameraLike.compress(Bitmap.CompressFormat.JPEG, 78, output))
            }
            val recognized = recognizeLuoTesseractPage(context, tess, contentUri)
            assertTrue("English OCR missed expected phrase: $recognized", recognized.contains("LUO OCR TEST", true))
            assertTrue("English OCR missed page digits: $recognized", recognized.contains("12345"))
            assertTrue("Arabic OCR returned no Arabic characters: $recognized", recognized.any { it in '\u0600'..'\u06FF' })
        } finally {
            imageFile.delete()
            cameraLike.recycle()
            source.recycle()
            tess.recycle()
        }
    }

    private fun renderTextPage(): Bitmap {
        val width = 1800
        val paint = TextPaint(TextPaint.ANTI_ALIAS_FLAG).apply { color = Color.BLACK; textSize = 68f }
        val lines = listOf(
            "LUO OCR TEST — PAGE 12345",
            "هذا اختبار للتعرف على النص العربي",
            "يجب استخراج النص من الصور وتحويله إلى ملف Markdown",
            "English text must remain readable after photo capture."
        )
        val text = lines.joinToString("\n\n")
        val layout = StaticLayout.Builder.obtain(text, 0, text.length, paint, width - 160)
            .setAlignment(Layout.Alignment.ALIGN_NORMAL)
            .setTextDirection(TextDirectionHeuristics.FIRSTSTRONG_LTR)
            .setIncludePad(true)
            .build()
        return Bitmap.createBitmap(width, layout.height + 160, Bitmap.Config.ARGB_8888).also { bitmap ->
            val canvas = Canvas(bitmap)
            canvas.drawColor(Color.rgb(247, 246, 241))
            canvas.save()
            canvas.translate(80f, 80f)
            layout.draw(canvas)
            canvas.restore()
        }
    }
}
