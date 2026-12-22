package com.luo.apps

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.cos.COSArray
import com.tom_roush.pdfbox.cos.COSName
import com.tom_roush.pdfbox.cos.COSString
import com.tom_roush.pdfbox.pdfwriter.ContentStreamWriter
import com.tom_roush.pdfbox.pdmodel.PDResources
import com.tom_roush.pdfbox.pdmodel.common.PDStream
import com.tom_roush.pdfbox.pdfparser.PDFStreamParser
import com.tom_roush.pdfbox.contentstream.operator.Operator
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.PDPageContentStream
import com.tom_roush.pdfbox.pdmodel.common.PDRectangle
import com.tom_roush.pdfbox.pdmodel.font.PDType1Font
import com.tom_roush.pdfbox.pdmodel.graphics.image.LosslessFactory
import com.tom_roush.pdfbox.text.PDFTextStripper
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.ByteArrayOutputStream
import java.io.File

@RunWith(AndroidJUnit4::class)
class LuoPdfNativeEditorInstrumentedTest {
    private val context: Context get() = InstrumentationRegistry.getInstrumentation().targetContext

    @Test fun replacesAndRemovesActualPdfTextOperators() {
        PDFBoxResourceLoader.init(context)
        val source = samplePdf()
        val replaced = LuoPdfNativeEditor.apply(context, source, mark("ORIGINAL", "REPLACED"))
        assertTrue(extract(replaced).contains("REPLACED"))
        assertFalse(extract(replaced).contains("ORIGINAL"))
        val removed = LuoPdfNativeEditor.apply(context, source, mark("ORIGINAL", null))
        assertFalse(extract(removed).contains("ORIGINAL"))
    }

    @Test fun refusesAmbiguousDuplicateTextInsteadOfEditingBothOccurrences() {
        PDFBoxResourceLoader.init(context)
        val source = samplePdf(duplicateText = true)
        try {
            LuoPdfNativeEditor.apply(context, source, mark("ORIGINAL", "REPLACED"))
            throw AssertionError("Ambiguous text should be rejected.")
        } catch (expected: IllegalArgumentException) {
            assertTrue(expected.message.orEmpty().contains("more than once"))
        }
        assertEquals(2, Regex("ORIGINAL").findAll(extract(source)).count())
    }

    @Test fun changesNativePdfTextSizeAndColorWithoutFlatteningTheTextLayer() {
        PDFBoxResourceLoader.init(context)
        val source = samplePdf()
        val mark = JSONObject().put("page",0).put("selectedText","ORIGINAL")
            .put("replacementText","ORIGINAL").put("nativeEdit",true).put("nativeFormat",true)
            .put("fontSizeRatio",0.045).put("textColor","#2878c8")
        val changed = LuoPdfNativeEditor.apply(context, source, JSONArray().put(mark).toString())
        assertTrue(extract(changed).contains("ORIGINAL"))
        val file = File(context.cacheDir,"luo-pdf-native-style-${System.nanoTime()}.pdf")
        try {
            file.writeBytes(changed)
            PDDocument.load(file).use { document ->
                val parser = PDFStreamParser(document.getPage(0))
                parser.parse()
                val tokens = parser.tokens
                val tfIndex = tokens.indices.first { i -> tokens[i] is Operator && (tokens[i] as Operator).name == "Tf" &&
                    i > 0 && tokens[i - 1] is com.tom_roush.pdfbox.cos.COSFloat &&
                    (tokens[i - 1] as com.tom_roush.pdfbox.cos.COSFloat).floatValue() in 17.9f..18.1f }
                assertTrue("Native text size should be updated to 18 pt.", tfIndex > 0)
                val operators = tokens.mapIndexedNotNull { index, item ->
                    (item as? Operator)?.let { it.name to index }
                }
                val rgbIndex = operators.first { it.first == "rg" }.second
                val showIndex = operators.first { it.first == "Tj" }.second
                assertTrue("RGB color must be set before the selected text is drawn.", rgbIndex < showIndex)
                assertTrue("Original text color must be restored after the selected run.", operators.any { it.first == "g" && it.second > showIndex })
                assertEquals("No q/Q graphics-state operators may be inserted inside the BT/ET text object.", 0,
                    operators.count { it.first == "q" || it.first == "Q" })
            }
        } finally { file.delete() }
    }

    @Test fun appliesNativePdfFontFamilyBoldAndItalicToACompleteRun() {
        PDFBoxResourceLoader.init(context)
        val source = samplePdf()
        val mark = JSONObject().put("page",0).put("selectedText","ORIGINAL")
            .put("replacementText","ORIGINAL").put("nativeEdit",true)
            .put("fontFamily","Times New Roman").put("bold",true).put("italic",true)
        val changed = LuoPdfNativeEditor.apply(context, source, JSONArray().put(mark).toString())
        val file = File(context.cacheDir, "luo-pdf-native-font-" + System.nanoTime() + ".pdf")
        try {
            file.writeBytes(changed)
            PDDocument.load(file).use { document ->
                val parser = PDFStreamParser(document.getPage(0)); parser.parse()
                val observedFonts = parser.tokens.mapIndexedNotNull { index, token ->
                    if (token is Operator && token.name == "Tf" && index >= 2) {
                        val resourceName = parser.tokens[index - 2] as? com.tom_roush.pdfbox.cos.COSName
                        val font = resourceName?.let { document.getPage(0).resources.getFont(it) }
                        font?.name
                    } else null
                }
                val styledFontSizes = parser.tokens.mapIndexedNotNull { index, token ->
                    if (token is Operator && token.name == "Tf" && index >= 2) {
                        val font = (parser.tokens[index - 2] as? com.tom_roush.pdfbox.cos.COSName)
                            ?.let { document.getPage(0).resources.getFont(it) }
                        if (font?.name?.contains("Times-BoldItalic", ignoreCase = true) == true) {
                            (parser.tokens[index - 1] as? com.tom_roush.pdfbox.cos.COSNumber)?.floatValue()
                        } else null
                    } else null
                }
                assertTrue("The selected text must use a native Times bold-italic font resource. Found: $observedFonts",
                    styledFontSizes.isNotEmpty())
                assertTrue("Bold/italic changes must not reset the original 24 pt font size.",
                    styledFontSizes.any { it in 23.9f..24.1f })
                assertTrue(extract(changed).contains("ORIGINAL"))
            }
        } finally { file.delete() }
    }

    @Test fun refusesNativeFormattingOfOneSegmentInsideKerningAdjustedTjArray() {
        PDFBoxResourceLoader.init(context)
        val mark = JSONObject().put("page",0).put("selectedText","ORIG")
            .put("replacementText","ORIG").put("nativeEdit",true).put("nativeFormat",true)
            .put("fontFamily","Times New Roman").put("bold",true)
        try {
            LuoPdfNativeEditor.apply(context, samplePdfWithTextArray(withKerning = true), JSONArray().put(mark).toString())
            throw AssertionError("Formatting one segment must not restyle adjacent kerning-adjusted text.")
        } catch (expected: IllegalArgumentException) {
            assertTrue(expected.message.orEmpty().contains("complete text run"))
        }
    }

    @Test fun replacesTextAcrossAdjacentStringsInsideOneTjArray() {
        PDFBoxResourceLoader.init(context)
        val source = samplePdfWithTextArray()
        val changed = LuoPdfNativeEditor.apply(context, source, mark("ORIGINAL", "REPLACED"))
        assertTrue(extract(changed).contains("REPLACED"))
        assertFalse(extract(changed).contains("ORIGINAL"))
    }

    @Test fun refusesPartialTextRunNativeFormattingToAvoidChangingNeighboringGlyphs() {
        PDFBoxResourceLoader.init(context)
        val source = samplePdf()
        val mark = JSONObject().put("page",0).put("selectedText","GIN")
            .put("replacementText","GIN").put("nativeEdit",true).put("nativeFormat",true)
            .put("fontSizeRatio",0.045)
        try {
            LuoPdfNativeEditor.apply(context, source, JSONArray().put(mark).toString())
            throw AssertionError("Partial text-run formatting should be refused.")
        } catch (expected: IllegalArgumentException) {
            assertTrue(expected.message.orEmpty().contains("complete text run"))
        }
        assertTrue(extract(source).contains("ORIGINAL"))
    }

    @Test fun usesRotatedVisiblePageWidthForNativeFontSizing() {
        PDFBoxResourceLoader.init(context)
        val source = samplePdf(rotation = 90)
        val mark = JSONObject().put("page",0).put("selectedText","ORIGINAL")
            .put("replacementText","ORIGINAL").put("nativeEdit",true).put("nativeFormat",true)
            .put("fontSizeRatio",0.045)
        val changed = LuoPdfNativeEditor.apply(context, source, JSONArray().put(mark).toString())
        val file = File(context.cacheDir,"luo-pdf-rotated-style-${System.nanoTime()}.pdf")
        try {
            file.writeBytes(changed)
            PDDocument.load(file).use { document ->
                val parser = PDFStreamParser(document.getPage(0))
                parser.parse()
                val tokens = parser.tokens
                assertTrue(tokens.indices.any { i ->
                    tokens[i] is Operator && (tokens[i] as Operator).name == "Tf" && i > 0 &&
                        tokens[i - 1] is com.tom_roush.pdfbox.cos.COSFloat &&
                        (tokens[i - 1] as com.tom_roush.pdfbox.cos.COSFloat).floatValue() in 22.4f..22.6f
                })
            }
        } finally { file.delete() }
    }

    @Test fun replacesImageXObjectBytesInTheOriginalPageResources() {
        PDFBoxResourceLoader.init(context)
        val source = samplePdf(true)
        val bitmap = Bitmap.createBitmap(8, 8, Bitmap.Config.ARGB_8888)
        val png = ByteArrayOutputStream()
        try {
            bitmap.eraseColor(Color.GREEN)
            bitmap.compress(Bitmap.CompressFormat.PNG, 100, png)
        } finally { bitmap.recycle() }
        val mark = JSONObject().put("page",0).put("imageIndex",0).put("nativeImageEdit",true)
            .put("action","replace").put("imageType","image/png")
            .put("imageData", android.util.Base64.encodeToString(png.toByteArray(), android.util.Base64.NO_WRAP))
        val result = LuoPdfNativeEditor.apply(context, source, JSONArray().put(mark).toString())
        val file = File(context.cacheDir, "luo-pdf-image-replace-${System.nanoTime()}.pdf")
        try {
            file.writeBytes(result)
            PDDocument.load(file).use { document ->
                val resources = document.getPage(0).resources
                val parser = PDFStreamParser(document.getPage(0))
                parser.parse()
                val tokens = parser.tokens
                val invokedImages = tokens.mapIndexedNotNull { index, token ->
                    if (token is Operator && token.name == "Do" && index > 0) {
                        val name = tokens[index - 1] as? com.tom_roush.pdfbox.cos.COSName
                        name?.let { resources.getXObject(it) as? com.tom_roush.pdfbox.pdmodel.graphics.image.PDImageXObject }
                    } else null
                }
                val containsReplacement = invokedImages.any { image ->
                    val decoded = image.image
                    try { decoded.getPixel(0, 0) == Color.GREEN } finally { decoded.recycle() }
                }
                assertTrue("The page must invoke the replacement image, not merely retain it as an unused resource.", containsReplacement)
            }
        } finally { file.delete() }
    }

    @Test fun removesAndTransformsImageXObjectInvocationsWithoutRasterizingPage() {
        PDFBoxResourceLoader.init(context)
        val source = samplePdf(true)
        val deletion = JSONArray().put(JSONObject().put("page",0).put("imageIndex",0).put("nativeImageEdit",true).put("action","delete")).toString()
        assertEquals(0, doCount(LuoPdfNativeEditor.apply(context, source, deletion)))
        val transform = JSONArray().put(JSONObject().put("page",0).put("imageIndex",0).put("nativeImageEdit",true)
            .put("action","transform").put("dx",10).put("dy",8).put("scaleX",1.2).put("scaleY",1.2)).toString()
        val names = operatorNames(LuoPdfNativeEditor.apply(context, source, transform))
        assertTrue(names.count { it == "q" } >= 2)
        assertTrue(names.count { it == "cm" } >= 2)
        assertTrue(names.count { it == "Q" } >= 2)
        assertEquals(1, names.count { it == "Do" })
        assertTrue(extract(LuoPdfNativeEditor.apply(context, source, transform)).contains("ORIGINAL"))
    }

    private fun mark(text: String, replacement: String?): String {
        val item = JSONObject().put("page",0).put("selectedText",text).put("nativeEdit",true)
        if (replacement == null) item.put("replacementText", JSONObject.NULL) else item.put("replacementText",replacement)
        return JSONArray().put(item).toString()
    }
    private fun samplePdfWithTextArray(withKerning: Boolean = false): ByteArray {
        val document = PDDocument()
        try {
            val page = PDPage(PDRectangle(400f, 500f))
            page.resources = PDResources()
            document.addPage(page)
            val fontName = page.resources.add(PDType1Font.HELVETICA)
            val array = COSArray().apply {
                add(COSString(PDType1Font.HELVETICA.encode("ORIG")))
                if (withKerning) add(com.tom_roush.pdfbox.cos.COSFloat(-20f))
                add(COSString(PDType1Font.HELVETICA.encode("INAL")))
            }
            val tokens = listOf<Any>(
                Operator.getOperator("BT"), fontName, com.tom_roush.pdfbox.cos.COSFloat(24f),
                Operator.getOperator("Tf"), com.tom_roush.pdfbox.cos.COSFloat(30f),
                com.tom_roush.pdfbox.cos.COSFloat(400f), Operator.getOperator("Td"),
                array, Operator.getOperator("TJ"), Operator.getOperator("ET")
            )
            val stream = PDStream(document)
            stream.createOutputStream(COSName.FLATE_DECODE).use { ContentStreamWriter(it).writeTokens(tokens) }
            page.setContents(stream)
            return ByteArrayOutputStream().use { document.save(it); it.toByteArray() }
        } finally { document.close() }
    }

    private fun samplePdf(withImage: Boolean = false, duplicateText: Boolean = false, rotation: Int = 0): ByteArray {
        val doc = PDDocument()
        try {
            val page = PDPage(PDRectangle(400f,500f)); page.rotation = rotation; doc.addPage(page)
            PDPageContentStream(doc,page).use { stream ->
                stream.beginText(); stream.setFont(PDType1Font.HELVETICA,24f); stream.newLineAtOffset(30f,400f)
                stream.showText("ORIGINAL"); stream.endText()
                if (duplicateText) {
                    stream.beginText(); stream.setFont(PDType1Font.HELVETICA, 24f)
                    stream.newLineAtOffset(30f, 360f); stream.showText("ORIGINAL"); stream.endText()
                }
                if (withImage) {
                    val bitmap=Bitmap.createBitmap(8,8,Bitmap.Config.ARGB_8888)
                    try { bitmap.eraseColor(Color.RED); stream.drawImage(LosslessFactory.createFromImage(doc,bitmap),60f,60f,80f,80f) }
                    finally { bitmap.recycle() }
                }
            }
            return ByteArrayOutputStream().use { doc.save(it); it.toByteArray() }
        } finally { doc.close() }
    }
    private fun extract(bytes: ByteArray): String {
        val file=File(context.cacheDir,"luo-native-text-${System.nanoTime()}.pdf")
        return try { file.writeBytes(bytes); PDDocument.load(file).use { PDFTextStripper().getText(it) } } finally { file.delete() }
    }
    private fun operatorNames(bytes: ByteArray): List<String> {
        val file=File(context.cacheDir,"luo-native-ops-${System.nanoTime()}.pdf")
        return try {
            file.writeBytes(bytes)
            PDDocument.load(file).use { doc -> PDFStreamParser(doc.getPage(0)).also { it.parse() }.tokens.filterIsInstance<Operator>().map { it.name } }
        } finally { file.delete() }
    }
    private fun doCount(bytes: ByteArray) = operatorNames(bytes).count { it == "Do" }
}
