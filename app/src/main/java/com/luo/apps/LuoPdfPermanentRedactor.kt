package com.luo.apps

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Typeface
import android.text.Layout
import android.text.StaticLayout
import android.text.TextDirectionHeuristics
import android.text.TextPaint
import android.graphics.pdf.PdfDocument
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import kotlin.math.ceil
import kotlin.math.min
import kotlin.math.sqrt

internal data class LuoPdfRedactionMark(
    val pageIndex: Int,
    val left: Float,
    val top: Float,
    val right: Float,
    val bottom: Float,
    val replacementText: String? = null,
    val fontSizeRatio: Float = 0.02f,
    val textColor: String = "#111111",
    val fontFamily: String = "sans-serif",
    val bold: Boolean = false,
    val italic: Boolean = false
)

internal object LuoPdfPermanentRedactor {
    private const val MAX_PAGES = 120
    private const val MAX_EDGE = 3600
    private const val MAX_TOTAL_PIXELS = 250_000_000L
    private const val TARGET_DPI = 180f

    fun parseMarks(redactionsJson: String?, annotationsJson: String?): List<LuoPdfRedactionMark> {
        if (redactionsJson.isNullOrBlank() || redactionsJson == "null") return emptyList()
        val rawMarks = JSONArray(redactionsJson)
        require(rawMarks.length() <= 2000) { "Too many redaction areas in one PDF." }

        val sourceToOutputPage = mutableMapOf<Int, Int>()
        val pageOrder = annotationsJson?.takeIf { it.isNotBlank() && it != "null" }
            ?.let { runCatching { JSONObject(it).optJSONArray("pages") }.getOrNull() }
        if (pageOrder != null) {
            for (outputIndex in 0 until pageOrder.length()) {
                val page = pageOrder.optJSONObject(outputIndex) ?: continue
                if (page.has("page")) sourceToOutputPage[page.optInt("page", -1)] = outputIndex
            }
        }

        return buildList {
            for (index in 0 until rawMarks.length()) {
                val item = rawMarks.optJSONObject(index) ?: continue
                val sourcePage = item.optInt("page", -1)
                require(sourcePage >= 0) { "A redaction area is missing its page identity." }
                val outputPage = if (pageOrder == null) sourcePage else sourceToOutputPage[sourcePage]
                    ?: throw IllegalArgumentException("A redaction targets a page that was removed. Review the PDF before saving.")
                val left = item.optDouble("left", Double.NaN).toFloat()
                val top = item.optDouble("top", Double.NaN).toFloat()
                val right = item.optDouble("right", Double.NaN).toFloat()
                val bottom = item.optDouble("bottom", Double.NaN).toFloat()
                require(left.isFinite() && top.isFinite() && right.isFinite() && bottom.isFinite()) {
                    "A redaction area has invalid coordinates."
                }
                val x0 = min(left, right).coerceIn(0f, 1f)
                val y0 = min(top, bottom).coerceIn(0f, 1f)
                val x1 = maxOf(left, right).coerceIn(0f, 1f)
                val y1 = maxOf(top, bottom).coerceIn(0f, 1f)
                require(x1 - x0 >= 0.002f && y1 - y0 >= 0.002f) { "A redaction area is too small or empty." }
                val replacement = if (item.has("replacementText") && !item.isNull("replacementText")) {
                    item.optString("replacementText").take(4000)
                } else null
                val fontRatio = item.optDouble("fontSizeRatio", 0.02).toFloat()
                    .takeIf { it.isFinite() }?.coerceIn(0.004f, 0.12f) ?: 0.02f
                add(
                    LuoPdfRedactionMark(
                        pageIndex = outputPage,
                        left = x0,
                        top = y0,
                        right = x1,
                        bottom = y1,
                        replacementText = replacement,
                        fontSizeRatio = fontRatio,
                        textColor = item.optString("textColor", "#111111").take(64),
                        fontFamily = item.optString("fontFamily", "sans-serif").take(120),
                        bold = item.optBoolean("bold", false),
                        italic = item.optBoolean("italic", false)
                    )
                )
            }
        }
    }

    fun redact(
        context: Context,
        annotatedPdf: ByteArray,
        redactionsJson: String?,
        annotationsJson: String?
    ): ByteArray {
        val marks = parseMarks(redactionsJson, annotationsJson)
        if (marks.isEmpty()) return annotatedPdf

        val input = File.createTempFile("luoword-redact-in-", ".pdf", context.cacheDir)
        val output = File.createTempFile("luoword-redact-out-", ".pdf", context.cacheDir)
        try {
            input.writeBytes(annotatedPdf)
            flattenWithRedactions(input, output, marks)
            require(output.length() in 1..(512L * 1024L * 1024L)) {
                "The redacted PDF exceeded the safe export size limit."
            }
            return output.readBytes()
        } finally {
            input.delete()
            output.delete()
        }
    }

    private fun parseCssColor(value: String): Int {
        val trimmed = value.trim()
        if (trimmed.matches(Regex("#[0-9a-fA-F]{6}"))) {
            return runCatching { Color.parseColor(trimmed) }.getOrDefault(Color.BLACK)
        }
        val channels = Regex("\\d+").findAll(trimmed).take(3).mapNotNull { it.value.toIntOrNull() }.toList()
        return if (channels.size == 3) Color.rgb(
            channels[0].coerceIn(0, 255),
            channels[1].coerceIn(0, 255),
            channels[2].coerceIn(0, 255)
        ) else Color.BLACK
    }

    private fun drawWrappedText(canvas: Canvas, text: String, box: RectF, paint: Paint) {
        val padding = maxOf(2f, paint.textSize * 0.12f)
        val availableWidth = (box.width() - padding * 2).toInt().coerceAtLeast(1)
        val availableHeight = (box.height() - padding * 2).coerceAtLeast(1f)
        val textPaint = TextPaint(paint)
        fun layoutAt(size: Float): StaticLayout {
            textPaint.textSize = size.coerceAtLeast(6f)
            return StaticLayout.Builder.obtain(text, 0, text.length, textPaint, availableWidth)
                .setAlignment(Layout.Alignment.ALIGN_NORMAL)
                .setTextDirection(TextDirectionHeuristics.FIRSTSTRONG_LTR)
                .setIncludePad(false)
                .setMaxLines(12)
                .build()
        }
        var layout = layoutAt(minOf(paint.textSize, availableHeight * 0.82f))
        if (layout.height > availableHeight) {
            val fittedSize = textPaint.textSize * (availableHeight / layout.height.toFloat()).coerceAtMost(1f)
            layout = layoutAt(fittedSize)
        }
        val saveCount = canvas.save()
        canvas.clipRect(box)
        canvas.translate(box.left + padding, box.top + padding)
        layout.draw(canvas)
        canvas.restoreToCount(saveCount)
    }

    private fun flattenWithRedactions(
        input: File,
        output: File,
        marks: List<LuoPdfRedactionMark>
    ) {
        val marksByPage = marks.groupBy { it.pageIndex }
        val descriptor = ParcelFileDescriptor.open(input, ParcelFileDescriptor.MODE_READ_ONLY)
        try {
            val renderer = PdfRenderer(descriptor)
            try {
                require(renderer.pageCount in 1..MAX_PAGES) {
                    "Permanent redaction supports up to $MAX_PAGES pages per export."
                }
                require(marksByPage.keys.all { it in 0 until renderer.pageCount }) {
                    "A redaction area points outside the final PDF page range."
                }

                val outputDocument = PdfDocument()
                try {
                    var totalPixels = 0L
                    for (pageIndex in 0 until renderer.pageCount) {
                        val page = renderer.openPage(pageIndex)
                        try {
                            val sourceWidth = page.width.coerceAtLeast(1)
                            val sourceHeight = page.height.coerceAtLeast(1)
                            val baseScale = TARGET_DPI / 72f
                            val edgeScale = MAX_EDGE.toFloat() / maxOf(sourceWidth, sourceHeight)
                            val budgetScale = sqrt(
                                (MAX_TOTAL_PIXELS.toDouble() / renderer.pageCount.toDouble()) /
                                    (sourceWidth.toDouble() * sourceHeight.toDouble())
                            ).toFloat()
                            val scale = min(baseScale, min(edgeScale, budgetScale))
                            val bitmapWidth = ceil(sourceWidth * scale).toInt().coerceAtLeast(1)
                            val bitmapHeight = ceil(sourceHeight * scale).toInt().coerceAtLeast(1)
                            totalPixels += bitmapWidth.toLong() * bitmapHeight.toLong()
                            require(totalPixels <= MAX_TOTAL_PIXELS) {
                                "This PDF is too large to flatten safely on this device."
                            }

                            val bitmap = Bitmap.createBitmap(bitmapWidth, bitmapHeight, Bitmap.Config.ARGB_8888)
                            try {
                                bitmap.eraseColor(Color.WHITE)
                                val transform = Matrix().apply {
                                    setScale(bitmapWidth.toFloat() / sourceWidth, bitmapHeight.toFloat() / sourceHeight)
                                }
                                page.render(bitmap, null, transform, PdfRenderer.Page.RENDER_MODE_FOR_PRINT)

                                val redactionPaint = Paint().apply {
                                    color = Color.BLACK
                                    style = Paint.Style.FILL
                                    isAntiAlias = false
                                }
                                val canvas = Canvas(bitmap)
                                marksByPage[pageIndex].orEmpty().forEach { mark ->
                                    val padX = maxOf(2f, bitmapWidth * 0.002f)
                                    val padY = maxOf(2f, bitmapHeight * 0.002f)
                                    val box = RectF(
                                        (mark.left * bitmapWidth - padX).coerceAtLeast(0f),
                                        (mark.top * bitmapHeight - padY).coerceAtLeast(0f),
                                        (mark.right * bitmapWidth + padX).coerceAtMost(bitmapWidth.toFloat()),
                                        (mark.bottom * bitmapHeight + padY).coerceAtMost(bitmapHeight.toFloat())
                                    )
                                    redactionPaint.color = if (mark.replacementText == null) Color.BLACK else Color.WHITE
                                    canvas.drawRect(box, redactionPaint)
                                    mark.replacementText?.let { replacement ->
                                        val style = (if (mark.bold) Typeface.BOLD else Typeface.NORMAL) or
                                            (if (mark.italic) Typeface.ITALIC else Typeface.NORMAL)
                                        val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                                            color = parseCssColor(mark.textColor)
                                            textSize = (mark.fontSizeRatio * bitmapWidth).coerceIn(6f, 120f)
                                            typeface = Typeface.create(mark.fontFamily.substringBefore(',').trim().trim('"', '\''), style)
                                        }
                                        drawWrappedText(canvas, replacement, box, textPaint)
                                    }
                                }

                                val pageInfo = PdfDocument.PageInfo.Builder(sourceWidth, sourceHeight, pageIndex + 1).create()
                                val outputPage = outputDocument.startPage(pageInfo)
                                outputPage.canvas.drawBitmap(
                                    bitmap,
                                    null,
                                    Rect(0, 0, sourceWidth, sourceHeight),
                                    Paint(Paint.FILTER_BITMAP_FLAG)
                                )
                                outputDocument.finishPage(outputPage)
                            } finally {
                                bitmap.recycle()
                            }
                        } finally {
                            page.close()
                        }
                    }
                    FileOutputStream(output).use { stream ->
                        outputDocument.writeTo(stream)
                        stream.flush()
                        stream.fd.sync()
                    }
                } finally {
                    outputDocument.close()
                }
            } finally {
                renderer.close()
            }
        } finally {
            descriptor.close()
        }
    }
}
