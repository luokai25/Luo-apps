package com.luo.apps

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.text.Layout
import android.text.StaticLayout
import android.text.TextDirectionHeuristics
import android.text.TextPaint
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.googlecode.tesseract.android.TessBaseAPI
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class LuoMdScannerOcrInstrumentedTest {
    @Test
    fun bundledModelsLoadAndRecognizeArabicAndEnglishText() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val dataPath = prepareLuoTesseractData(context)
        assertTrue("Tesseract datapath must end with a separator", dataPath.endsWith("/"))
        val tessdata = java.io.File(dataPath, "tessdata")
        assertTrue("Arabic model is missing or truncated", java.io.File(tessdata, "ara.traineddata").length() == 1_432_056L)
        assertTrue("English model is missing or truncated", java.io.File(tessdata, "eng.traineddata").length() == 4_113_088L)

        val tess = TessBaseAPI()
        assertTrue("Bundled ara+eng OCR models must initialize", tess.init(dataPath, "ara+eng"))
        try {
            tess.setPageSegMode(TessBaseAPI.PageSegMode.PSM_SINGLE_BLOCK)
            val english = renderText("LUO OCR TEST 12345", TextDirectionHeuristics.LTR)
            try {
                tess.setImage(english)
                val recognized = tess.getUTF8Text().orEmpty()
                assertTrue("English OCR returned no expected text: $recognized", recognized.contains("LUO", true))
                assertTrue("English OCR missed digits: $recognized", recognized.contains("12345"))
            } finally { english.recycle() }

            val arabic = renderText("هذا اختبار للتعرف على النص العربي", TextDirectionHeuristics.RTL)
            try {
                tess.setImage(arabic)
                val recognized = tess.getUTF8Text().orEmpty()
                assertTrue("Arabic OCR returned no Arabic characters: $recognized", recognized.any { it in '\u0600'..'\u06FF' })
            } finally { arabic.recycle() }
        } finally { tess.recycle() }
    }

    private fun renderText(text: String, direction: android.text.TextDirectionHeuristic): Bitmap {
        val paint = TextPaint(TextPaint.ANTI_ALIAS_FLAG).apply { color = Color.BLACK; textSize = 72f }
        val width = 1800
        val layout = StaticLayout.Builder.obtain(text, 0, text.length, paint, width)
            .setAlignment(Layout.Alignment.ALIGN_NORMAL)
            .setTextDirection(direction)
            .setIncludePad(true)
            .build()
        return Bitmap.createBitmap(width, layout.height + 64, Bitmap.Config.ARGB_8888).also { bitmap ->
            val canvas = Canvas(bitmap)
            canvas.drawColor(Color.WHITE)
            canvas.save()
            canvas.translate(32f, 32f)
            layout.draw(canvas)
            canvas.restore()
        }
    }
}
