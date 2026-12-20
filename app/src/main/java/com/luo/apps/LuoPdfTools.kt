package com.luo.apps

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.Matrix
import android.graphics.pdf.PdfDocument
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.ParcelFileDescriptor
import androidx.documentfile.provider.DocumentFile
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.multipdf.PDFMergerUtility
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.text.PDFTextStripper
import com.tom_roush.pdfbox.io.MemoryUsageSetting
import java.io.File
import java.io.FileOutputStream

internal fun hasLuoPdfHeader(prefix: ByteArray): Boolean {
    if (prefix.isEmpty()) return false
    val signature = byteArrayOf(0x25, 0x50, 0x44, 0x46, 0x2D) // %PDF-
    val limit = minOf(prefix.size, 1024)
    if (limit < signature.size) return false
    for (start in 0..(limit - signature.size)) {
        var matches = true
        for (offset in signature.indices) {
            if (prefix[start + offset] != signature[offset]) {
                matches = false
                break
            }
        }
        if (matches) return true
    }
    return false
}

private fun hasLuoPdfHeader(file: File): Boolean {
    if (!file.isFile || file.length() < 5L) return false
    return file.inputStream().use { input ->
        val prefix = ByteArray(1024)
        var count = 0
        while (count < prefix.size) {
            val read = input.read(prefix, count, prefix.size - count)
            if (read <= 0) break
            count += read
        }
        hasLuoPdfHeader(prefix.copyOf(count))
    }
}

private const val LUO_PDF_MAX_INPUT_BYTES = 80L * 1024L * 1024L
private const val LUO_PDF_MAX_TOTAL_BYTES = 200L * 1024L * 1024L
private const val LUO_PDF_MAX_PAGES = 500

internal fun parseLuoPdfPageRange(value: String, pageCount: Int): List<Int> {
    require(pageCount in 1..LUO_PDF_MAX_PAGES) { "PDF page count is outside the supported limit." }
    val input = value.trim()
    require(input.isNotEmpty() && input.length <= 80) { "Enter a page range, for example 1-3, 5." }
    val result = linkedSetOf<Int>()
    input.split(',').forEach { raw ->
        val part = raw.trim()
        require(part.isNotEmpty()) { "Page range contains an empty item." }
        val pieces = part.split('-')
        require(pieces.size in 1..2) { "Invalid page range: " + part }
        val first = pieces[0].trim().toIntOrNull() ?: throw IllegalArgumentException("Invalid page number: " + part)
        val last = if (pieces.size == 2) pieces[1].trim().toIntOrNull() ?: throw IllegalArgumentException("Invalid page range: " + part) else first
        require(first >= 1 && last >= first && last <= pageCount) { "Page range " + part + " is outside 1-" + pageCount + "." }
        for (page in first..last) result.add(page - 1)
        require(result.size <= LUO_PDF_MAX_PAGES) { "Too many pages selected." }
    }
    return result.toList()
}


internal fun parseLuoPdfPageOrder(value: String, pageCount: Int): List<Int> {
    require(pageCount in 1..LUO_PDF_MAX_PAGES) { "PDF page count is outside the supported limit." }
    val input = value.trim()
    require(input.isNotEmpty() && input.length <= 80) { "Enter page numbers in the desired order, for example 3, 1, 1, 4." }
    val pages = input.split(',').map { raw ->
        val page = raw.trim().toIntOrNull() ?: throw IllegalArgumentException("Invalid page number: " + raw.trim())
        require(page in 1..pageCount) { "Page " + page + " is outside 1-" + pageCount + "." }
        page - 1
    }
    require(pages.size <= LUO_PDF_MAX_PAGES) { "Too many output pages selected." }
    return pages
}

private fun copyPdfUriToTemp(context: Context, uri: Uri, target: File, remainingBudget: Long): Long {
    var total = 0L
    context.contentResolver.openInputStream(uri)?.use { input ->
        FileOutputStream(target).use { output ->
            val buffer = ByteArray(64 * 1024)
            while (true) {
                val read = input.read(buffer)
                if (read < 0) break
                total += read
                require(total <= LUO_PDF_MAX_INPUT_BYTES && total <= remainingBudget) {
                    "PDF input exceeds Luo Files' safe processing limit."
                }
                output.write(buffer, 0, read)
            }
            output.fd.sync()
        }
    } ?: error("Couldn't read the selected PDF.")
    require(total > 0L) { "The selected PDF is empty." }
    require(hasLuoPdfHeader(target)) { "The selected file does not contain a valid PDF header." }
    return total
}

private fun uniquePdfOutputName(folder: DocumentFile, base: String, extension: String): String {
    var name = base + "." + extension
    var index = 2
    while (folder.findFile(name) != null) {
        name = base + " (" + index + ")." + extension
        index++
    }
    return name
}

private fun savePdfToolOutput(context: Context, folder: DocumentFile, temp: File, base: String, extension: String, mime: String): String {
    require(temp.isFile && temp.length() > 0L) { "PDF operation produced an empty output." }
    require(temp.length() <= LUO_PDF_MAX_TOTAL_BYTES) { "Output exceeds Luo Files' safe processing limit." }
    if (extension.equals("pdf", true)) {
        require(hasLuoPdfHeader(temp)) { "PDF operation produced an invalid PDF file." }
    }
    val output = folder.createFile(mime, uniquePdfOutputName(folder, base, extension))
        ?: error("Couldn't create the output file in this folder.")
    return try {
        context.contentResolver.openOutputStream(output.uri, "w")?.use { sink ->
            temp.inputStream().use { source -> source.copyTo(sink, 64 * 1024) }
        } ?: error("Couldn't write the output file.")
        output.name ?: (base + "." + extension)
    } catch (error: Exception) {
        output.delete()
        throw error
    }
}


private const val LUO_PDF_COMPRESS_MAX_PAGES = 100
private const val LUO_PDF_COMPRESS_MAX_EDGE = 1600
private const val LUO_PDF_COMPRESS_DPI = 120
private const val LUO_PDF_COMPRESS_MAX_TOTAL_PIXELS = 48_000_000L

internal data class LuoPdfRasterDimensions(val width: Int, val height: Int) {
    val pixels: Long get() = width.toLong() * height.toLong()
}

internal fun calculateLuoPdfRasterDimensions(sourceWidth: Int, sourceHeight: Int): LuoPdfRasterDimensions {
    require(sourceWidth > 0 && sourceHeight > 0) { "PDF contains an invalid page size." }
    val scale = minOf(
        LUO_PDF_COMPRESS_DPI / 72f,
        LUO_PDF_COMPRESS_MAX_EDGE.toFloat() / maxOf(sourceWidth, sourceHeight)
    )
    return LuoPdfRasterDimensions(
        (sourceWidth * scale).toInt().coerceAtLeast(1),
        (sourceHeight * scale).toInt().coerceAtLeast(1)
    )
}

/**
 * Creates a smaller, image-based copy of a PDF at 120 DPI.
 * This is intentionally lossy: text selection, vector sharpness and form fields are flattened.
 * Pages are rendered one at a time to keep peak bitmap memory bounded.
 */
private fun compressLuoPdfRaster(input: File, output: File) {
    ParcelFileDescriptor.open(input, ParcelFileDescriptor.MODE_READ_ONLY).use { descriptor ->
        val renderer = PdfRenderer(descriptor)
        try {
            require(renderer.pageCount in 1..LUO_PDF_COMPRESS_MAX_PAGES) {
                "PDF compression supports up to $LUO_PDF_COMPRESS_MAX_PAGES pages per file."
            }
            val result = PdfDocument()
            var totalRasterPixels = 0L
            try {
                for (index in 0 until renderer.pageCount) {
                    val sourcePage = renderer.openPage(index)
                    try {
                        val sourceWidth = sourcePage.width
                        val sourceHeight = sourcePage.height
                        val dimensions = calculateLuoPdfRasterDimensions(sourceWidth, sourceHeight)
                        totalRasterPixels += dimensions.pixels
                        require(totalRasterPixels <= LUO_PDF_COMPRESS_MAX_TOTAL_PIXELS) {
                            "PDF is too large to rasterize safely on this device. Try a smaller page range or split the document first."
                        }
                        val bitmapWidth = dimensions.width
                        val bitmapHeight = dimensions.height
                        val bitmap = Bitmap.createBitmap(bitmapWidth, bitmapHeight, Bitmap.Config.RGB_565)
                        try {
                            bitmap.eraseColor(Color.WHITE)
                            val transform = Matrix().apply {
                                setScale(bitmapWidth.toFloat() / sourceWidth, bitmapHeight.toFloat() / sourceHeight)
                            }
                            sourcePage.render(bitmap, null, transform, PdfRenderer.Page.RENDER_MODE_FOR_PRINT)
                            val info = PdfDocument.PageInfo.Builder(sourceWidth, sourceHeight, index + 1).create()
                            val targetPage = result.startPage(info)
                            targetPage.canvas.drawColor(Color.WHITE)
                            targetPage.canvas.drawBitmap(
                                bitmap,
                                null,
                                Rect(0, 0, sourceWidth, sourceHeight),
                                Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
                            )
                            result.finishPage(targetPage)
                        } finally {
                            if (!bitmap.isRecycled) bitmap.recycle()
                        }
                    } finally {
                        sourcePage.close()
                    }
                }
                FileOutputStream(output).use { sink ->
                    result.writeTo(sink)
                    sink.fd.sync()
                }
            } finally {
                result.close()
            }
        } finally {
            renderer.close()
        }
    }
    require(output.isFile && output.length() > 0L) { "PDF compression produced an empty file." }
}

internal fun performLuoPdfTool(
    context: Context,
    sources: List<DocumentFile>,
    destination: DocumentFile,
    operation: String,
    pageRange: String
): String {
    require(sources.isNotEmpty()) { "Select at least one PDF." }
    require(sources.size <= 20) { "Select no more than 20 PDFs at once." }
    if (operation == "MERGE") require(sources.size >= 2) { "Select at least two PDFs to merge." }
    else require(sources.size == 1) { "Select exactly one PDF for this operation." }

    PDFBoxResourceLoader.init(context.applicationContext)
    val workDir = File(context.cacheDir, "luo-pdf-toolbox").apply { if (!exists()) mkdirs() }
    require(workDir.isDirectory) { "Couldn't prepare temporary PDF storage." }
    val operationDir = File(workDir, "job-" + System.nanoTime()).apply { mkdirs() }
    require(operationDir.isDirectory) { "Couldn't prepare temporary PDF workspace." }
    try {
        var totalBytes = 0L
        val inputs = sources.mapIndexed { index, source ->
            require(source.name?.substringAfterLast('.', "")?.equals("pdf", true) == true) { "Only PDF files can be processed here." }
            val temp = File(operationDir, "input-" + index + ".pdf")
            totalBytes += copyPdfUriToTemp(context, source.uri, temp, LUO_PDF_MAX_TOTAL_BYTES - totalBytes)
            temp
        }
        val stem = (sources.first().name ?: "Document").substringBeforeLast('.').ifBlank { "Document" }
        val output = File(operationDir, "result." + if (operation == "TEXT") "txt" else "pdf")
        var compressionPercent: Int? = null
        when (operation) {
            "MERGE" -> {
                var combinedPages = 0
                inputs.forEach { input ->
                    PDDocument.load(input, MemoryUsageSetting.setupTempFileOnly()).use { document ->
                        combinedPages += document.numberOfPages
                        require(combinedPages in 1..LUO_PDF_MAX_PAGES) { "Combined PDF exceeds the 500-page safety limit." }
                    }
                }
                val merger = PDFMergerUtility()
                inputs.forEach { merger.addSource(it) }
                merger.destinationFileName = output.absolutePath
                merger.mergeDocuments(MemoryUsageSetting.setupTempFileOnly())
            }
            "SPLIT" -> {
                PDDocument.load(inputs.single(), MemoryUsageSetting.setupTempFileOnly()).use { source ->
                    val selectedPages = parseLuoPdfPageRange(pageRange, source.numberOfPages)
                    PDDocument().use { result ->
                        selectedPages.forEach { index -> result.importPage(source.getPage(index)) }
                        result.save(output)
                    }
                }
            }
            "ROTATE" -> {
                PDDocument.load(inputs.single(), MemoryUsageSetting.setupTempFileOnly()).use { document ->
                    require(document.numberOfPages in 1..LUO_PDF_MAX_PAGES) { "PDF page count is outside the supported limit." }
                    document.pages.forEach { page -> page.rotation = (page.rotation + 90) % 360 }
                    document.save(output)
                }
            }
            "ORDER" -> {
                PDDocument.load(inputs.single(), MemoryUsageSetting.setupTempFileOnly()).use { source ->
                    val orderedPages = parseLuoPdfPageOrder(pageRange, source.numberOfPages)
                    PDDocument().use { result ->
                        orderedPages.forEach { index -> result.importPage(source.getPage(index)) }
                        result.save(output)
                    }
                }
            }
            "CLEAN" -> {
                PDDocument.load(inputs.single(), MemoryUsageSetting.setupTempFileOnly()).use { document ->
                    require(document.numberOfPages in 1..LUO_PDF_MAX_PAGES) { "PDF page count is outside the supported limit." }
                    document.documentInformation = com.tom_roush.pdfbox.pdmodel.PDDocumentInformation()
                    document.documentCatalog.metadata = null
                    document.save(output)
                }
            }
            "COMPRESS" -> {
                val inputBytes = inputs.single().length().coerceAtLeast(1L)
                compressLuoPdfRaster(inputs.single(), output)
                compressionPercent = (((inputBytes - output.length()).toDouble() / inputBytes) * 100.0).toInt()
            }
            "TEXT" -> {
                PDDocument.load(inputs.single(), MemoryUsageSetting.setupTempFileOnly()).use { document ->
                    require(document.numberOfPages in 1..LUO_PDF_MAX_PAGES) { "PDF page count is outside the supported limit." }
                    val text = PDFTextStripper().getText(document).trim()
                    require(text.isNotEmpty()) { "No selectable text was found. Scanned PDFs need OCR first." }
                    output.writeText(text, Charsets.UTF_8)
                }
            }
            else -> error("Unknown PDF operation.")
        }
        val baseName = when (operation) {
            "MERGE" -> "Luo-merged-" + sources.size + "-PDFs"
            "SPLIT" -> stem + "-pages-" + pageRange.replace(Regex("[^0-9,-]"), "")
            "ROTATE" -> stem + "-rotated"
            "ORDER" -> stem + "-reordered"
            "CLEAN" -> stem + "-metadata-clean"
            "COMPRESS" -> stem + "-compressed-120dpi"
            else -> stem + "-text"
        }
        val outputName = savePdfToolOutput(
            context, destination, output, baseName,
            if (operation == "TEXT") "txt" else "pdf",
            if (operation == "TEXT") "text/plain" else "application/pdf"
        )
        return when (operation) {
            "MERGE" -> "Merged " + sources.size + " PDFs · " + outputName
            "SPLIT" -> "Extracted pages · " + outputName
            "ROTATE" -> "Rotated all pages · " + outputName
            "ORDER" -> "Rebuilt page sequence · " + outputName
            "CLEAN" -> "Removed document information and XMP metadata · " + outputName
            "COMPRESS" -> if ((compressionPercent ?: 0) > 0) {
                "Reduced PDF size by " + compressionPercent + "% at 120 DPI. Text and vector content were flattened · " + outputName
            } else {
                "Created a 120 DPI raster copy; output is " + kotlin.math.abs(compressionPercent ?: 0) + "% larger. Text and vector content were flattened · " + outputName
            }
            else -> "Text extracted · " + outputName
        }
    } finally {
        operationDir.deleteRecursively()
    }
}
