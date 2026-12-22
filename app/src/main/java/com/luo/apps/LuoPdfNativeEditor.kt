package com.luo.apps

import android.content.Context
import android.util.Base64
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.cos.COSArray
import com.tom_roush.pdfbox.cos.COSBase
import com.tom_roush.pdfbox.cos.COSFloat
import com.tom_roush.pdfbox.cos.COSName
import com.tom_roush.pdfbox.cos.COSString
import com.tom_roush.pdfbox.contentstream.operator.Operator
import com.tom_roush.pdfbox.pdfparser.PDFStreamParser
import com.tom_roush.pdfbox.pdfwriter.ContentStreamWriter
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.common.PDStream
import com.tom_roush.pdfbox.pdmodel.font.PDFont
import com.tom_roush.pdfbox.pdmodel.graphics.image.PDImageXObject
import com.tom_roush.pdfbox.io.MemoryUsageSetting
import org.json.JSONArray
import java.io.File
import java.io.FileOutputStream

/** Rewrites real PDF text-show operators and image XObject invocations without rasterizing pages. */
internal object LuoPdfNativeEditor {
    private data class TextEdit(val page: Int, val selected: String, val replacement: String)
    private data class ImageEdit(
        val page: Int, val imageIndex: Int, val action: String,
        val dx: Float = 0f, val dy: Float = 0f, val scaleX: Float = 1f, val scaleY: Float = 1f,
        val imageBytes: ByteArray? = null
    )

    fun apply(context: Context, sourceBytes: ByteArray, marksJson: String?, annotationsJson: String? = null): ByteArray {
        if (marksJson.isNullOrBlank() || marksJson == "null") return sourceBytes
        val marks = runCatching { JSONArray(marksJson) }.getOrElse { return sourceBytes }
        val pageOrder = annotationsJson?.takeIf { it.isNotBlank() && it != "null" }
            ?.let { runCatching { org.json.JSONObject(it).optJSONArray("pages") }.getOrNull() }
        val sourceToOutputPage = mutableMapOf<Int, Int>()
        if (pageOrder != null) for (outputIndex in 0 until pageOrder.length()) {
            val page = pageOrder.optJSONObject(outputIndex) ?: continue
            if (page.has("page")) sourceToOutputPage[page.optInt("page", -1)] = outputIndex
        }
        val textEdits = mutableListOf<TextEdit>()
        val imageEdits = mutableListOf<ImageEdit>()
        for (index in 0 until marks.length()) {
            val mark = marks.optJSONObject(index) ?: continue
            val isNativeText = mark.optBoolean("nativeEdit")
            val isNativeImage = mark.optBoolean("nativeImageEdit")
            if (!isNativeText && !isNativeImage) continue
            val sourcePage = mark.optInt("page", -1)
            if (sourcePage < 0) continue
            val page = if (pageOrder == null) sourcePage else sourceToOutputPage[sourcePage]
                ?: throw IllegalArgumentException("A PDF object edit targets a page that was removed.")
            if (isNativeText) {
                val selected = mark.optString("selectedText")
                require(selected.isNotBlank()) { "Select PDF text before editing it." }
                val replacement = if (mark.isNull("replacementText")) "" else mark.optString("replacementText")
                require(!selected.contains('\n') && !selected.contains('\r')) {
                    "Select one PDF text run at a time. Multi-line text replacement needs a separate layout operation."
                }
                textEdits += TextEdit(page, selected, replacement)
            }
            if (isNativeImage) {
                val imageIndex = mark.optInt("imageIndex", -1)
                val action = mark.optString("action")
                require(imageIndex >= 0 && action in setOf("delete", "replace", "transform")) {
                    "The selected PDF image operation is invalid."
                }
                val bytes = if (action == "replace") {
                    val encoded = mark.optString("imageData")
                    require(mark.optString("imageType") in setOf("image/png", "image/jpeg")) {
                        "PDF image replacement currently supports PNG and JPEG files."
                    }
                    require(encoded.isNotBlank() && encoded.length <= 14 * 1024 * 1024) {
                        "The replacement image is missing or too large."
                    }
                    Base64.decode(encoded, Base64.DEFAULT).also {
                        require(it.isNotEmpty() && it.size <= 10 * 1024 * 1024) { "Replacement image must be smaller than 10 MB." }
                    }
                } else null
                val sx = mark.optDouble("scaleX", 1.0).toFloat()
                val sy = mark.optDouble("scaleY", 1.0).toFloat()
                require(sx in 0.1f..8f && sy in 0.1f..8f) { "Image scale must be between 0.1× and 8×." }
                val dx = mark.optDouble("dx", 0.0).toFloat()
                val dy = mark.optDouble("dy", 0.0).toFloat()
                require(dx in -2000f..2000f && dy in -2000f..2000f) { "Image movement must be between -2000 and 2000 PDF points." }
                imageEdits += ImageEdit(page, imageIndex, action, dx, dy, sx, sy, bytes)
            }
        }
        if (textEdits.isEmpty() && imageEdits.isEmpty()) return sourceBytes
        PDFBoxResourceLoader.init(context)
        val input = File(context.cacheDir, "luo-pdf-native-in-${System.nanoTime()}.pdf")
        val output = File(context.cacheDir, "luo-pdf-native-out-${System.nanoTime()}.pdf")
        try {
            FileOutputStream(input).use { it.write(sourceBytes); it.fd.sync() }
            PDDocument.load(input, MemoryUsageSetting.setupTempFileOnly()).use { document ->
                val pageCount = document.numberOfPages
                (textEdits.map { it.page } + imageEdits.map { it.page }).distinct().forEach { pageIndex ->
                    require(pageIndex in 0 until pageCount) { "A selected PDF object no longer exists on its page." }
                    val page = document.getPage(pageIndex)
                    val pageText = textEdits.filter { it.page == pageIndex }.toMutableList()
                    val pageImages = imageEdits.filter { it.page == pageIndex }
                    applyImageReplacements(document, page, pageImages)
                    rewriteContentStream(document, page, pageText, pageImages.filter { it.action != "replace" })
                    require(pageText.isEmpty()) {
                        "Some selected text could not be matched to a single native PDF text run. Select a shorter text run and try again."
                    }
                }
                FileOutputStream(output).use { document.save(it); it.fd.sync() }
            }
            return output.readBytes()
        } finally {
            input.delete()
            output.delete()
        }
    }

    fun areaRedactionsOnly(marksJson: String?): String? {
        if (marksJson.isNullOrBlank() || marksJson == "null") return marksJson
        val source = JSONArray(marksJson)
        val filtered = JSONArray()
        for (index in 0 until source.length()) {
            val mark = source.optJSONObject(index) ?: continue
            if (!mark.optBoolean("nativeEdit") && !mark.optBoolean("nativeImageEdit")) filtered.put(mark)
        }
        return filtered.toString()
    }

    fun listImageObjects(context: Context, file: File, pageIndex: Int): List<String> {
        PDFBoxResourceLoader.init(context)
        PDDocument.load(file, MemoryUsageSetting.setupTempFileOnly()).use { document ->
            require(pageIndex in 0 until document.numberOfPages)
            val resources = document.getPage(pageIndex).resources ?: return emptyList()
            return resources.xObjectNames.mapNotNull { name ->
                val image = runCatching { resources.getXObject(name) as? PDImageXObject }.getOrNull()
                    ?: return@mapNotNull null
                "${name.name} · ${image.width}×${image.height}"
            }
        }
    }

    private fun applyImageReplacements(document: PDDocument, page: PDPage, edits: List<ImageEdit>) {
        if (edits.none { it.action == "replace" }) return
        val resources = page.resources ?: throw IllegalArgumentException("This PDF page has no image resources.")
        val names = resources.xObjectNames.filter { name ->
            runCatching { resources.getXObject(name) is PDImageXObject }.getOrDefault(false)
        }
        edits.filter { it.action == "replace" }.forEach { edit ->
            val name = names.getOrNull(edit.imageIndex)
                ?: throw IllegalArgumentException("The selected PDF image is no longer available.")
            val bytes = edit.imageBytes ?: throw IllegalArgumentException("Replacement image data is missing.")
            resources.put(name, PDImageXObject.createFromByteArray(document, bytes, "Luo Word replacement"))
        }
    }

    private fun rewriteContentStream(document: PDDocument, page: PDPage, textEdits: MutableList<TextEdit>, imageEdits: List<ImageEdit>) {
        if (textEdits.isEmpty() && imageEdits.isEmpty()) return
        val resources = page.resources
        val imageNames = resources?.xObjectNames?.filter { name ->
            runCatching { resources.getXObject(name) is PDImageXObject }.getOrDefault(false)
        }.orEmpty()
        val imageTargets = imageEdits.associateBy { edit ->
            imageNames.getOrNull(edit.imageIndex)?.name
                ?: throw IllegalArgumentException("The selected PDF image is no longer available.")
        }
        val parser = PDFStreamParser(page)
        parser.parse()
        fun countMatches(base: COSBase, selected: String): Int = when (base) {
            is COSString -> base.string.windowed(selected.length).count { it == selected }
            is COSArray -> (0 until base.size()).sumOf { index ->
                val item = base.getObject(index)
                if (item is COSString) item.string.windowed(selected.length).count { it == selected } else 0
            }
            else -> 0
        }
        textEdits.forEach { edit ->
            var pending: COSBase? = null
            var matches = 0
            parser.tokens.forEach { token ->
                if (token is Operator) {
                    if ((token.name == "Tj" || token.name == "TJ") && pending != null) {
                        matches += countMatches(pending!!, edit.selected)
                    }
                    pending = null
                } else if (token is COSBase) pending = token
            }
            require(matches == 1) {
                if (matches == 0) "The selected text is not one native PDF text run. Select a shorter phrase contained in one text run."
                else "This phrase appears more than once on the page. Select a longer, unique phrase so Luo Word edits the intended occurrence."
            }
        }
        val outputTokens = mutableListOf<Any>()
        val operands = mutableListOf<COSBase>()
        var activeFont: PDFont? = null
        val fontStack = mutableListOf<PDFont?>()
        val imageOccurrences = mutableMapOf<String, Int>()
        val appliedImages = mutableSetOf<ImageEdit>()
        var changed = false

        fun rewriteText(base: COSBase): COSBase {
            fun rewriteString(source: COSString): COSString {
                val value = source.string
                val editIndex = textEdits.indexOfFirst { value.contains(it.selected) }
                if (editIndex < 0) return source
                val edit = textEdits.removeAt(editIndex)
                val start = value.indexOf(edit.selected)
                val updated = value.substring(0, start) + edit.replacement + value.substring(start + edit.selected.length)
                val bytes = if (updated.isEmpty()) byteArrayOf() else {
                    activeFont?.encode(updated) ?: throw IllegalArgumentException(
                        "Luo Word could not encode the replacement using this PDF's original font."
                    )
                }
                changed = true
                return COSString(bytes)
            }
            return when (base) {
                is COSString -> rewriteString(base)
                is COSArray -> {
                    for (i in 0 until base.size()) {
                        val value = base.getObject(i)
                        if (value is COSString) {
                            val next = rewriteString(value)
                            if (next !== value) { base.set(i, next); break }
                        }
                    }
                    base
                }
                else -> base
            }
        }

        for (token in parser.tokens) {
            if (token is Operator) {
                val name = token.name
                if (name == "q") fontStack += activeFont
                if (name == "Q") activeFont = fontStack.removeLastOrNull()
                if (name == "Tf" && operands.size >= 2) {
                    val fontName = operands[operands.size - 2] as? COSName
                    activeFont = fontName?.let { resources?.getFont(it) }
                }
                if ((name == "Tj" || name == "TJ") && operands.isNotEmpty() && textEdits.isNotEmpty()) {
                    operands[operands.lastIndex] = rewriteText(operands.last())
                }
                if (name == "Do" && operands.isNotEmpty()) {
                    val objectName = (operands.lastOrNull() as? COSName)?.name
                    if (objectName != null) {
                        val image = runCatching { resources?.getXObject(COSName.getPDFName(objectName)) }.getOrNull()
                        if (image is PDImageXObject) {
                            val occurrence = imageOccurrences.getOrDefault(objectName, 0)
                            imageOccurrences[objectName] = occurrence + 1
                            val edit = imageTargets[objectName]
                            if (edit != null && (edit.action == "delete" || edit.action == "transform") &&
                                occurrence == 0
                            ) {
                                if (edit.action == "transform") {
                                    appliedImages += edit
                                    outputTokens += Operator.getOperator("q")
                                    outputTokens += COSFloat(edit.scaleX)
                                    outputTokens += COSFloat(0f)
                                    outputTokens += COSFloat(0f)
                                    outputTokens += COSFloat(edit.scaleY)
                                    outputTokens += COSFloat(edit.dx)
                                    outputTokens += COSFloat(edit.dy)
                                    outputTokens += Operator.getOperator("cm")
                                    outputTokens.addAll(operands)
                                    outputTokens += token
                                    outputTokens += Operator.getOperator("Q")
                                    changed = true
                                    operands.clear()
                                    continue
                                }
                                appliedImages += edit
                                changed = true
                                operands.clear()
                                continue
                            }
                        }
                    }
                }
                outputTokens.addAll(operands)
                outputTokens += token
                operands.clear()
            } else if (token is COSBase) operands += token
        }
        outputTokens.addAll(operands)
        require(imageEdits.all { it in appliedImages }) {
            "Luo Word could not locate the selected image invocation on this PDF page. Tap the image again and retry."
        }
        if (changed) {
            val stream = PDStream(document)
            stream.createOutputStream(COSName.FLATE_DECODE).use { output ->
                ContentStreamWriter(output).writeTokens(outputTokens)
            }
            page.setContents(stream)
        }
    }
}
