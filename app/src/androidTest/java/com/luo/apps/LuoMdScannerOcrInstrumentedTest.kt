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
    fun bundledArabicAndEnglishModelsLoadAndRecognizeRenderedText() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val dataPath = prepareLuoTesseractData(context)

        // Tesseract4Android's datapath contract requires the trailing separator.
        assertTrue("Tesseract data path must end with /", dataPath.endsWith("/"))

        val tess = TessBaseAPI()
        assertTrue("Bundled ara+eng models must initialize", tess.init(dataPath, "ara+eng"))
        try {
            val english = renderText("LUO OCR TEST 12345", TextDirectionHeuristics.LTR)
            try {
                tess.setPageSegMode(TessBaseAPI.PageSegMode.PSM_SINGLE_BLOCK)
                tess.setImage(english)
                val recognized = tess.getUTF8Text().orEmpty()
                assertTrue("English OCR returned no text", recognized.contains("LUO", ignoreCase = true))
                assertTrue("English OCR did not recognize digits", recognized.contains("12345"))
            } finally {
                english.recycle()
            }

            val arabic = renderText("هذا اختبار للتعرف على النص العربي", TextDirectionHeuristics.RTL)
            try {
                tess.setPageSegMode(TessBaseAPI.PageSegMode.PSM_SINGLE_BLOCK)
                tess.setImage(arabic)
                val recognized = tess.getUTF8Text().orEmpty()
                assertTrue("Arabic OCR returned no Arabic characters: $recognized",
                    recognized.any { it in '\\u0600'..'\\u06FF' })
            } finally {
                arabic.recycle()
            }
        } finally {
            tess.recycle()
        }
    }

    private fun renderText(text: String, direction: android.text.TextDirectionHeuristic): Bitmap {
        val paint = TextPaint(TextPaint.ANTI_ALIAS_FLAG).apply {
            color = Color.BLACK
            textSize = 54f
        }
        val width = 1400
        val layout = StaticLayout.Builder.obtain(text, 0, text.length, paint, width)
            .setAlignment(Layout.Alignment.ALIGN_NORMAL)
            .setTextDirection(direction)
            .setIncludePad(true)
            .build()
        return Bitmap.createBitmap(width, layout.height + 48, Bitmap.Config.ARGB_8888).also { bitmap ->
            val canvas = Canvas(bitmap)
            canvas.drawColor(Color.WHITE)
            canvas.save()
            canvas.translate(24f, 24f)
            layout.draw(canvas)
            canvas.restore()
        }
    }
}
