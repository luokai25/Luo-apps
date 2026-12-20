package com.luo.apps

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.text.Layout
import android.text.StaticLayout
import android.text.TextDirectionHeuristics
import android.text.TextPaint
import android.net.Uri
import android.util.Base64
import androidx.core.content.FileProvider
import androidx.exifinterface.media.ExifInterface
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.googlecode.tesseract.android.TessBaseAPI
import org.junit.Assert.assertTrue
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.io.IOException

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
            val recognizedDigits = recognized.filter { it.isDigit() }
            assertTrue("English OCR did not retain a readable numeric run: $recognized", recognizedDigits.length >= 3)
            assertTrue("Arabic OCR returned no Arabic characters: $recognized", recognized.any { it in '\u0600'..'\u06FF' })
        } finally {
            imageFile.delete()
            cameraLike.recycle()
            source.recycle()
            tess.recycle()
        }
    }


    @Test
    fun decoderSupportsJpegPngWebpLargePhotosAndExifOrientation() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val source = Bitmap.createBitmap(3200, 2400, Bitmap.Config.ARGB_8888)
        Canvas(source).apply {
            drawColor(Color.WHITE)
            val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.BLACK
                textSize = 120f
            }
            drawText("Luo camera photo", 100f, 220f, paint)
        }
        val formats = listOf(
            Triple(Bitmap.CompressFormat.JPEG, "jpg", 82),
            Triple(Bitmap.CompressFormat.PNG, "png", 100),
            Triple(Bitmap.CompressFormat.WEBP, "webp", 82)
        )
        try {
            formats.forEach { (format, extension, quality) ->
                val file = createCaptureFile(context, "luo-format-", extension)
                try {
                    file.outputStream().use { output ->
                        assertTrue("Could not encode $extension test image", source.compress(format, quality, output))
                    }
                    val uri = FileProvider.getUriForFile(context, "${context.packageName}.provider", file)
                    val decoded = decodeLuoScannerBitmap(context, uri)
                    try {
                        assertTrue("$extension decode returned invalid dimensions", decoded.width > 0 && decoded.height > 0)
                        assertTrue("Large $extension photo was not downsampled", maxOf(decoded.width, decoded.height) <= 2200)
                    } finally {
                        decoded.recycle()
                    }
                } finally {
                    file.delete()
                }
            }
        } finally {
            source.recycle()
        }

        val landscape = Bitmap.createBitmap(900, 500, Bitmap.Config.ARGB_8888)
        val orientationFile = createCaptureFile(context, "luo-exif-", "jpg")
        try {
            orientationFile.outputStream().use { output ->
                assertTrue(landscape.compress(Bitmap.CompressFormat.JPEG, 90, output))
            }
            ExifInterface(orientationFile).apply {
                setAttribute(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_ROTATE_90.toString())
                saveAttributes()
            }
            val uri = FileProvider.getUriForFile(context, "${context.packageName}.provider", orientationFile)
            val decoded = decodeLuoScannerBitmap(context, uri)
            try {
                assertTrue("EXIF rotation must be applied exactly once", decoded.height > decoded.width)
            } finally {
                decoded.recycle()
            }
        } finally {
            landscape.recycle()
            orientationFile.delete()
        }
    }

    @Test
    fun publicWebPhotosRecognizeDocumentsAndRejectOrdinaryScenery() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val tess = TessBaseAPI()
        val dataPath = prepareLuoTesseractData(context)
        assertTrue("Bundled ara+eng models must initialize for web-photo tests", tess.init(dataPath, "ara+eng"))
        val fixtures = listOf("pd_english", "mixed_layout", "photo_scene").map { name ->
            writeWebFixture(context, name)
        }
        try {
            val english = recognizeLuoTesseractPage(context, tess, fixtures[0].second)
            assertTrue("Public-domain English page was not extracted: $english", english.contains("CHARLES BALL", true))

            val mixed = recognizeLuoTesseractPage(context, tess, fixtures[1].second)
            assertTrue("Complex web page layout was not extracted: $mixed", mixed.contains("spiral", true) || mixed.contains("Experts", true))

            val noTextFailure = runCatching {
                recognizeLuoTesseractPage(context, tess, fixtures[2].second)
            }.exceptionOrNull()
            assertTrue("A landscape photo without text must not become OCR gibberish: $noTextFailure", noTextFailure is IOException)
        } finally {
            fixtures.forEach { it.first.delete() }
            tess.recycle()
        }
    }

    @Test
    fun ocrBatchProcessesOneTwoFiveAndTenPagesSequentially() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val dataPath = prepareLuoTesseractData(context)
        val tess = TessBaseAPI()
        assertTrue(tess.init(dataPath, "ara+eng"))
        val page = renderTextPage()
        val file = createCaptureFile(context, "luo-batch-ocr-", "jpg")
        try {
            file.outputStream().use { output -> assertTrue(page.compress(Bitmap.CompressFormat.JPEG, 84, output)) }
            val uri = FileProvider.getUriForFile(context, "${context.packageName}.provider", file)
            listOf(1, 2, 5, 10).forEach { amount ->
                val extracted = ArrayList<String>(amount)
                repeat(amount) { extracted += recognizeLuoTesseractPage(context, tess, uri) }
                assertTrue("OCR batch $amount did not return every page", extracted.size == amount)
                assertTrue("OCR batch $amount lost expected text", extracted.all { it.contains("LUO OCR TEST", true) && it.contains("12345") })
            }
        } finally {
            file.delete()
            page.recycle()
            tess.recycle()
        }
    }

    @Test
    fun sequentialPhotoDecodeHandlesBatchSizesUpToThreeHundredPages() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val page = renderTextPage()
        val file = createCaptureFile(context, "luo-batch-decode-", "jpg")
        try {
            file.outputStream().use { output -> assertTrue(page.compress(Bitmap.CompressFormat.JPEG, 80, output)) }
            val uri = FileProvider.getUriForFile(context, "${context.packageName}.provider", file)
            listOf(1, 2, 5, 10, 25, 50, 100, 300).forEach { amount ->
                var completed = 0
                repeat(amount) {
                    val decoded = decodeLuoScannerBitmap(context, uri)
                    assertTrue("Decoded page $completed of $amount is empty", decoded.width > 0 && decoded.height > 0)
                    decoded.recycle()
                    completed++
                }
                assertTrue("Only $completed of $amount pages decoded", completed == amount)
            }
        } finally {
            file.delete()
            page.recycle()
        }
    }



    @Test
    fun importedPhotoCopiesRemainReadableAcrossBatchSizesUpToThreeHundred() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val bitmap = renderTextPage()
        val sourceFile = createCaptureFile(context, "luo-import-source-", "jpg")
        val allUris = mutableListOf<Uri>()
        try {
            sourceFile.outputStream().use { output -> assertTrue(bitmap.compress(Bitmap.CompressFormat.JPEG, 82, output)) }
            val sourceUri = FileProvider.getUriForFile(context, "${context.packageName}.provider", sourceFile)
            listOf(1, 2, 5, 10, 25, 50, 100, 300).forEach { amount ->
                val batch = mutableListOf<Uri>()
                repeat(amount) { batch += persistLuoScannerPage(context, sourceUri) }
                allUris.addAll(batch)
                assertEquals("Import batch size changed", amount, batch.size)
                batch.forEachIndexed { index, uri ->
                    val copiedBytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
                    assertTrue("Persisted URI $index of batch $amount could not be opened", copiedBytes != null && copiedBytes.isNotEmpty())
                }
                val representative = decodeLuoScannerBitmap(context, batch.last())
                try {
                    assertTrue("Last photo in import batch $amount did not decode", representative.width > 0 && representative.height > 0)
                } finally {
                    representative.recycle()
                }
            }
            assertEquals("All import batch sizes should be retained", 493, allUris.size)
        } finally {
            allUris.forEach { uri -> runCatching { context.contentResolver.delete(uri, null, null) } }
            sourceFile.delete()
            bitmap.recycle()
        }
    }

    @Test
    fun deletingRemovedPageDeletesOnlyItsPrivatePersistedCopy() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val source = renderTextPage()
        val sourceFile = createCaptureFile(context, "luo-delete-source-", "jpg")
        try {
            sourceFile.outputStream().use { output ->
                assertTrue(source.compress(Bitmap.CompressFormat.JPEG, 82, output))
            }
            val sourceUri = FileProvider.getUriForFile(context, "${context.packageName}.provider", sourceFile)
            val persistedUri = persistLuoScannerPage(context, sourceUri)
            assertTrue("Persisted page should be readable before deletion",
                context.contentResolver.openInputStream(persistedUri)?.use { it.read() >= 0 } == true)

            deleteLuoScannerPage(context, persistedUri)
            val stillReadable = runCatching {
                context.contentResolver.openInputStream(persistedUri)?.use { it.read() >= 0 } ?: false
            }.getOrDefault(false)
            assertTrue("Removed scanner page must not leave a private image file behind", !stillReadable)

            // A non-app URI and another path exposed by this provider must remain untouched.
            deleteLuoScannerPage(context, Uri.parse("content://example.invalid/not-owned"))
            val protectedFile = File(context.filesDir, "updates/scanner-delete-guard.txt")
            protectedFile.parentFile?.mkdirs()
            protectedFile.writeText("keep")
            try {
                val protectedUri = FileProvider.getUriForFile(context, "${context.packageName}.provider", protectedFile)
                deleteLuoScannerPage(context, protectedUri)
                assertTrue("Scanner deletion must not remove unrelated provider files", protectedFile.exists())
            } finally {
                protectedFile.delete()
            }
        } finally {
            sourceFile.delete()
            source.recycle()
        }
    }

    @Test
    fun partialPageCheckpointsRecoverInOrderAfterSessionReload() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val page = renderTextPage()
        val file = createCaptureFile(context, "luo-recovery-", "jpg")
        try {
            file.outputStream().use { output -> assertTrue(page.compress(Bitmap.CompressFormat.JPEG, 80, output)) }
            val uri = FileProvider.getUriForFile(context, "${context.packageName}.provider", file)
            val pages = listOf(uri, uri, uri)
            saveLuoScannerSession(context, pages, "")
            saveLuoScannerPageCheckpoint(context, 1, "First recovered page")
            saveLuoScannerPageCheckpoint(context, 2, null)
            saveLuoScannerPageCheckpoint(context, 3, "Third recovered page")

            val restored = loadLuoScannerSession(context)
            assertEquals("All original page references should restore", 3, restored.first.size)
            assertTrue("First page checkpoint was lost", restored.second.contains("## Page 1\n\nFirst recovered page"))
            assertTrue("Failed page marker was lost", restored.second.contains("## Page 2\n\n_OCR failed on this page."))
            assertTrue("Third page order was lost", restored.second.contains("## Page 3\n\nThird recovered page"))
        } finally {
            saveLuoScannerSession(context, emptyList(), "")
            file.delete()
            page.recycle()
        }
    }

    @Test
    fun distinctImportedImagesAcrossFormatsAndBatchSizesRemainReadable() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val cases = listOf(
            Triple(Bitmap.CompressFormat.JPEG, "jpg", "ALPHA 4821"),
            Triple(Bitmap.CompressFormat.PNG, "png", "BRAVO 5932"),
            Triple(Bitmap.CompressFormat.WEBP, "webp", "CHARLIE 6043")
        )
        val sourceFiles = mutableListOf<File>()
        val persistedUris = mutableListOf<Uri>()
        val tess = TessBaseAPI()
        try {
            val dataPath = prepareLuoTesseractData(context)
            assertTrue("Bundled ara+eng models must initialize for varied image inputs", tess.init(dataPath, "ara+eng"))

            val importedSources = cases.map { (format, extension, expectedText) ->
                val bitmap = renderDistinctInputPage(expectedText)
                val source = createCaptureFile(context, "luo-varied-input-", extension)
                sourceFiles += source
                try {
                    source.outputStream().use { output ->
                        assertTrue("Could not encode $extension source image", bitmap.compress(format, 82, output))
                    }
                } finally {
                    bitmap.recycle()
                }
                val sourceUri = FileProvider.getUriForFile(context, "${context.packageName}.provider", source)
                val persisted = persistLuoScannerPage(context, sourceUri)
                persistedUris += persisted
                val mime = context.contentResolver.getType(persisted)
                assertTrue("Imported $extension image lost its image MIME type: $mime", mime?.startsWith("image/") == true)
                val decoded = decodeLuoScannerBitmap(context, persisted)
                try {
                    assertTrue("Imported $extension image decoded with invalid dimensions", decoded.width >= 80 && decoded.height >= 80)
                } finally {
                    decoded.recycle()
                }
                val recognized = recognizeLuoTesseractPage(context, tess, persisted)
                assertTrue("OCR failed for distinct $extension input ($expectedText): $recognized", recognized.contains(expectedText.substringBefore(' '), true))
                persisted
            }

            // Exercise batches made from different original photos, not one duplicated URI.
            listOf(1, 2, 5, 10, 25, 50).forEach { amount ->
                val batch = List(amount) { index ->
                    persistLuoScannerPage(context, importedSources[index % importedSources.size]).also(persistedUris::add)
                }
                assertEquals("Import batch $amount changed its page count", amount, batch.size)
                batch.forEachIndexed { index, uri ->
                    val bytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
                    assertTrue("Imported page $index of mixed batch $amount is empty", bytes != null && bytes.isNotEmpty())
                    val decoded = decodeLuoScannerBitmap(context, uri)
                    try {
                        assertTrue("Imported page $index of mixed batch $amount did not decode", decoded.width > 0 && decoded.height > 0)
                    } finally {
                        decoded.recycle()
                    }
                }
            }
            assertEquals("All three distinct source photos should be tested", 3, importedSources.size)
            assertEquals("All mixed-format import batches should be retained", 96, persistedUris.size)
        } finally {
            persistedUris.forEach { uri -> runCatching { context.contentResolver.delete(uri, null, null) } }
            sourceFiles.forEach(File::delete)
            runCatching { tess.recycle() }
        }
    }

    private fun renderDistinctInputPage(label: String): Bitmap {
        val bitmap = Bitmap.createBitmap(1800, 1100, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        canvas.drawColor(Color.rgb(250, 249, 245))
        val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.BLACK
            textSize = 86f
            typeface = android.graphics.Typeface.create("sans-serif", android.graphics.Typeface.BOLD)
        }
        canvas.drawText("LUO SCANNER INPUT $label", 90f, 190f, paint)
        paint.textSize = 54f
        paint.typeface = android.graphics.Typeface.create("sans-serif", android.graphics.Typeface.NORMAL)
        canvas.drawText("A separate imported document photo for OCR regression testing.", 90f, 310f, paint)
        canvas.drawText("Format, page identity, and batch ordering must remain stable.", 90f, 405f, paint)
        return bitmap
    }

    private fun createCaptureFile(context: Context, prefix: String, extension: String): File {
        val directory = File(context.cacheDir, "md-scanner-capture").apply { mkdirs() }
        return File.createTempFile(prefix, ".$extension", directory)
    }

    private fun writeWebFixture(context: Context, name: String): Pair<File, Uri> {
        val testContext = InstrumentationRegistry.getInstrumentation().context
        val encoded = testContext.assets.open("luo-md-scanner/$name.jpg.b64").bufferedReader().use { it.readText() }
            .removePrefix("LUO_BASE64_V1\\n")
            .replace("\\n", "")
            .replace("\\r", "")
            .filterNot { it.isWhitespace() }
        val bytes = Base64.decode(encoded, Base64.DEFAULT)
        val file = createCaptureFile(context, "luo-web-$name-", "jpg")
        file.writeBytes(bytes)
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.provider", file)
        return file to uri
    }

    private fun renderTextPage(): Bitmap {
        val width = 1800
        val paint = TextPaint(TextPaint.ANTI_ALIAS_FLAG).apply { color = Color.BLACK; textSize = 68f }
        val lines = listOf(
            "LUO OCR TEST - PAGE 12345",
            "هذا اختبار للتعرف على النص العربي",
            "يجب استخراج النص من الصور وتحويله إلى Markdown",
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
