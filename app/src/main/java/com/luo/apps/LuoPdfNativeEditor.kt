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
import com.tom_roush.pdfbox.pdmodel.font.PDType1Font
import com.tom_roush.pdfbox.pdmodel.graphics.image.PDImageXObject
import com.tom_roush.pdfbox.io.MemoryUsageSetting
import org.json.JSONArray
import java.io.File
import java.io.FileOutputStream

/** Rewrites real PDF text-show operators and image XObject invocations without rasterizing pages. */
internal object LuoPdfNativeEditor {
    private data class TextEdit(
        val page: Int,
        val selected: String,
        val replacement: String,
        val fontSizeRatio: Float? = null,
        val textColor: String? = null,
        val fontFamily: String? = null,
        val bold: Boolean? = null,
        val italic: Boolean? = null,
        val nativeFormat: Boolean = false
    )
    private data class TextGraphicsState(
        val font: PDFont?,
        val fontName: COSName?,
        val fontSize: COSBase?,
        val fillColorSpace: COSName?,
        val fillColorOperator: String?,
        val fillColorOperands: List<COSBase>
    )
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
                val nativeFormat = mark.optBoolean("nativeFormat") ||
                    (mark.has("fontSizeRatio") && kotlin.math.abs(mark.optDouble("fontSizeRatio", 0.02) - 0.02) > 0.0001) ||
                    mark.optString("textColor", "#111111") != "#111111" ||
                    mark.optString("fontFamily", "sans-serif") != "sans-serif" ||
                    mark.optBoolean("bold") || mark.optBoolean("italic")
                val requestedSizeRatio = mark.optDouble("fontSizeRatio", Double.NaN).toFloat()
                    .takeIf { it.isFinite() && it in 0.001f..0.5f && kotlin.math.abs(it - 0.02f) > 0.0001f }
                val requestedColor = mark.optString("textColor", "#111111")
                    .takeIf { nativeFormat && it != "#111111" && it.matches(Regex("^#[0-9a-fA-F]{6}$")) }
                val requestedFamily = mark.optString("fontFamily", "sans-serif")
                    .takeIf { nativeFormat && it != "sans-serif" }?.also {
                        require(it in setOf("Helvetica", "Arial", "Times New Roman", "Courier New")) {
                            "Native PDF font changes support Helvetica, Arial, Times New Roman and Courier New; unsupported fonts use visual replacement."
                        }
                    }
                textEdits += TextEdit(
                    page, selected, replacement,
                    fontSizeRatio = if (nativeFormat) requestedSizeRatio else null,
                    textColor = requestedColor,
                    fontFamily = requestedFamily,
                    bold = if (nativeFormat && mark.optBoolean("bold")) true else null,
                    italic = if (nativeFormat && mark.optBoolean("italic")) true else null,
                    nativeFormat = nativeFormat
                )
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
            FileOutputStream(input).use { it.write(sourceBytes) }
            PDDocument.load(input, MemoryUsageSetting.setupTempFileOnly()).use { document ->
                val pageCount = document.numberOfPages
                (textEdits.map { it.page } + imageEdits.map { it.page }).distinct().forEach { pageIndex ->
                    require(pageIndex in 0 until pageCount) { "A selected PDF object no longer exists on its page." }
                    val page = document.getPage(pageIndex)
                    val pageText = textEdits.filter { it.page == pageIndex }.toMutableList()
                    val pageImages = imageEdits.filter { it.page == pageIndex }
                    val replacementNames = applyImageReplacements(document, page, pageImages)
                    rewriteContentStream(document, page, pageText, pageImages, replacementNames)
                    require(pageText.isEmpty()) {
                        "Some selected text could not be matched to a single native PDF text run. Select a shorter text run and try again."
                    }
                }
                FileOutputStream(output).use { document.save(it) }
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

    private fun applyImageReplacements(document: PDDocument, page: PDPage, edits: List<ImageEdit>): Map<Int, COSName> {
        if (edits.none { it.action == "replace" }) return emptyMap()
        val resources = page.resources ?: throw IllegalArgumentException("This PDF page has no image resources.")
        val names = linkedMapOf<Int, COSName>()
        edits.filter { it.action == "replace" }.forEach { edit ->
            val bytes = edit.imageBytes ?: throw IllegalArgumentException("Replacement image data is missing.")
            val image = PDImageXObject.createFromByteArray(document, bytes, "Luo Word replacement")
            names[edit.imageIndex] = resources.add(image)
        }
        return names
    }

    private fun resolveStandardFont(current: PDFont?, edit: TextEdit): PDFont {
        val currentName = current?.name.orEmpty().lowercase()
        val requestedFamily = edit.fontFamily?.lowercase()
        val isStandardFont = current is PDType1Font
        val family = when {
            requestedFamily == "times new roman" -> "times"
            requestedFamily == "courier new" -> "courier"
            requestedFamily == "helvetica" || requestedFamily == "arial" -> "helvetica"
            isStandardFont && currentName.contains("times") -> "times"
            isStandardFont && currentName.contains("courier") -> "courier"
            isStandardFont && currentName.contains("helvetica") -> "helvetica"
            else -> throw IllegalArgumentException(
                "This PDF uses an embedded/custom font. Choose its original font or use visual replacement; Luo Word will not silently substitute it."
            )
        }
        val bold = edit.bold ?: (currentName.contains("bold") || currentName.contains("demi") || currentName.contains("black"))
        val italic = edit.italic ?: (currentName.contains("italic") || currentName.contains("oblique"))
        return when (family) {
            "times" -> when {
                bold && italic -> PDType1Font.TIMES_BOLD_ITALIC
                bold -> PDType1Font.TIMES_BOLD
                italic -> PDType1Font.TIMES_ITALIC
                else -> PDType1Font.TIMES_ROMAN
            }
            "courier" -> when {
                bold && italic -> PDType1Font.COURIER_BOLD_OBLIQUE
                bold -> PDType1Font.COURIER_BOLD
                italic -> PDType1Font.COURIER_OBLIQUE
                else -> PDType1Font.COURIER
            }
            else -> when {
                bold && italic -> PDType1Font.HELVETICA_BOLD_OBLIQUE
                bold -> PDType1Font.HELVETICA_BOLD
                italic -> PDType1Font.HELVETICA_OBLIQUE
                else -> PDType1Font.HELVETICA
            }
        }
    }

    private fun rgbComponents(value: String): List<Float> {
        val hex = value.removePrefix("#")
        require(hex.matches(Regex("^[0-9a-fA-F]{6}$"))) { "PDF text color must be a six-digit RGB value." }
        return listOf(0, 2, 4).map { hex.substring(it, it + 2).toInt(16) / 255f }
    }

    private fun rewriteContentStream(
        document: PDDocument,
        page: PDPage,
        textEdits: MutableList<TextEdit>,
        imageEdits: List<ImageEdit>,
        replacementNames: Map<Int, COSName>
    ) {
        if (textEdits.isEmpty() && imageEdits.isEmpty()) return
        val resources = page.resources
        val imageTargets = imageEdits.associateBy { it.imageIndex }
        val parser = PDFStreamParser(page)
        parser.parse()
        fun countMatches(base: COSBase, selected: String): Int = when (base) {
            is COSString -> base.string.windowed(selected.length).count { it == selected }
            is COSArray -> {
                val values = (0 until base.size()).map { base.getObject(it) }
                if (values.all { it is COSString }) {
                    values.filterIsInstance<COSString>().joinToString("") { it.string }
                        .windowed(selected.length).count { it == selected }
                } else values.sumOf { item ->
                    if (item is COSString) item.string.windowed(selected.length).count { it == selected } else 0
                }
            }
            else -> 0
        }
        fun countExactMatches(base: COSBase, selected: String): Int = when (base) {
            is COSString -> if (base.string == selected) 1 else 0
            is COSArray -> {
                val values = (0 until base.size()).map { base.getObject(it) }
                if (values.all { it is COSString }) {
                    if (values.filterIsInstance<COSString>().joinToString("") { it.string } == selected) 1 else 0
                } else values.count { it is COSString && it.string == selected }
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
            if (edit.nativeFormat) {
                val exactMatches = parser.tokens.sumOf { token ->
                    if (token is COSBase) countExactMatches(token, edit.selected) else 0
                }
                require(exactMatches == 1) {
                    "Native PDF size/color formatting must target one complete text run. Select the whole run; partial selections use the visual replacement tools."
                }
            }
        }
        val outputTokens = mutableListOf<Any>()
        val operands = mutableListOf<COSBase>()
        var activeFont: PDFont? = null
        var activeFontName: COSName? = null
        var activeFontSize: COSBase? = null
        var fillColorSpace: COSName? = COSName.getPDFName("DeviceGray")
        var fillColorOperator: String? = null
        var fillColorOperands: List<COSBase> = emptyList()
        val graphicsStack = mutableListOf<TextGraphicsState>()
        var imageInvocationIndex = 0
        val appliedImages = mutableSetOf<ImageEdit>()
        var changed = false

        val appliedTextEdits = mutableListOf<TextEdit>()
        fun rewriteText(base: COSBase): COSBase {
            fun rewriteString(source: COSString): COSString {
                val value = source.string
                val editIndex = textEdits.indexOfFirst { value.contains(it.selected) }
                if (editIndex < 0) return source
                val edit = textEdits.removeAt(editIndex)
                appliedTextEdits += edit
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
                    val values = (0 until base.size()).map { base.getObject(it) }
                    if (values.all { it is COSString } && values.size > 1) {
                        val combined = values.filterIsInstance<COSString>().joinToString("") { it.string }
                        val editIndex = textEdits.indexOfFirst { combined.contains(it.selected) }
                        if (editIndex >= 0) {
                            val edit = textEdits.removeAt(editIndex)
                            val start = combined.indexOf(edit.selected)
                            val updated = combined.substring(0, start) + edit.replacement +
                                combined.substring(start + edit.selected.length)
                            val bytes = if (updated.isEmpty()) byteArrayOf() else activeFont?.encode(updated)
                                ?: throw IllegalArgumentException("Luo Word could not encode the replacement using this PDF's original font.")
                            for (removeIndex in base.size() - 1 downTo 0) base.remove(removeIndex)
                            base.add(COSString(bytes))
                            appliedTextEdits += edit
                            changed = true
                        }
                    } else {
                        for (i in 0 until base.size()) {
                            val value = base.getObject(i)
                            if (value is COSString) {
                                val next = rewriteString(value)
                                if (next !== value) { base.set(i, next); break }
                            }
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
                if (name == "q") graphicsStack += TextGraphicsState(
                    activeFont, activeFontName, activeFontSize, fillColorSpace, fillColorOperator, fillColorOperands.toList()
                )
                if (name == "Q") {
                    val restored = graphicsStack.removeLastOrNull()
                    if (restored != null) {
                        activeFont = restored.font
                        activeFontName = restored.fontName
                        activeFontSize = restored.fontSize
                        fillColorSpace = restored.fillColorSpace
                        fillColorOperator = restored.fillColorOperator
                        fillColorOperands = restored.fillColorOperands
                    }
                }
                if (name == "Tf" && operands.size >= 2) {
                    activeFontName = operands[operands.size - 2] as? COSName
                    activeFontSize = operands.lastOrNull()
                    activeFont = activeFontName?.let { resources?.getFont(it) }
                }
                when (name) {
                    "cs" -> {
                        fillColorSpace = operands.lastOrNull() as? COSName
                        fillColorOperator = null
                        fillColorOperands = emptyList()
                    }
                    "g", "rg", "k", "sc", "scn" -> {
                        fillColorOperator = name
                        fillColorOperands = operands.toList()
                        fillColorSpace = when (name) {
                            "g" -> COSName.getPDFName("DeviceGray")
                            "rg" -> COSName.getPDFName("DeviceRGB")
                            "k" -> COSName.getPDFName("DeviceCMYK")
                            else -> fillColorSpace
                        }
                    }
                }
                appliedTextEdits.clear()
                if ((name == "Tj" || name == "TJ") && operands.isNotEmpty() && textEdits.isNotEmpty()) {
                    operands[operands.lastIndex] = rewriteText(operands.last())
                }
                val nativeStyle = appliedTextEdits.lastOrNull()
                val visiblePageWidth = if (page.rotation % 180 != 0) page.cropBox.height else page.cropBox.width
                val formattedSize = nativeStyle?.fontSizeRatio?.let { ratio ->
                    (ratio * visiblePageWidth).coerceIn(1f, 300f)
                }
                val formattedColor = nativeStyle?.textColor?.let(::rgbComponents)
                val requestedFont = nativeStyle?.takeIf {
                    it.fontFamily != null || it.bold != null || it.italic != null
                }?.let { edit ->
                    val original = activeFont ?: throw IllegalArgumentException("The selected PDF text run has no editable font.")
                    val target = resolveStandardFont(original, edit)
                    val oldBytes = original.encode(edit.replacement)
                    val newBytes = target.encode(edit.replacement)
                    require(oldBytes.contentEquals(newBytes)) {
                        "The selected text cannot be safely re-encoded in this font. Use visual replacement for these characters."
                    }
                    target
                }
                if (nativeStyle != null && (formattedSize != null || formattedColor != null || requestedFont != null)) {
                    val previousFontName = activeFontName
                    val previousSize = if (formattedSize != null || requestedFont != null) {
                        activeFontSize ?: throw IllegalArgumentException("The selected PDF text run has no active font size.")
                    } else null
                    val fontName = if (formattedSize != null || requestedFont != null) {
                        if (requestedFont != null) resources?.add(requestedFont)
                            ?: throw IllegalArgumentException("The PDF page has no font resource dictionary.")
                        else activeFontName
                            ?: throw IllegalArgumentException("The selected PDF text run has no editable font resource.")
                    } else null
                    val restoreColor = if (formattedColor != null) {
                        buildList<Any> {
                            when (fillColorOperator) {
                                "g", "rg", "k" -> {
                                    addAll(fillColorOperands)
                                    add(Operator.getOperator(fillColorOperator!!))
                                }
                                "sc", "scn" -> {
                                    val colorSpace = fillColorSpace
                                        ?: throw IllegalArgumentException("The selected PDF text uses an unsupported fill color space.")
                                    add(colorSpace)
                                    add(Operator.getOperator("cs"))
                                    addAll(fillColorOperands)
                                    add(Operator.getOperator(fillColorOperator!!))
                                }
                                null -> {
                                    if (fillColorSpace != null && fillColorSpace != COSName.getPDFName("DeviceGray")) {
                                        add(fillColorSpace!!)
                                        add(Operator.getOperator("cs"))
                                    } else {
                                        add(COSFloat(0f))
                                        add(Operator.getOperator("g"))
                                    }
                                }
                                else -> throw IllegalArgumentException("The selected PDF text uses an unsupported fill color operator.")
                            }
                        }
                    } else emptyList()

                    if (fontName != null && previousSize != null) {
                        outputTokens += fontName
                        if (formattedSize != null) outputTokens += COSFloat(formattedSize) else outputTokens += previousSize
                        outputTokens += Operator.getOperator("Tf")
                    }
                    if (formattedColor != null) {
                        outputTokens += COSFloat(formattedColor[0])
                        outputTokens += COSFloat(formattedColor[1])
                        outputTokens += COSFloat(formattedColor[2])
                        outputTokens += Operator.getOperator("rg")
                    }
                    outputTokens.addAll(operands)
                    outputTokens += token
                    if (fontName != null && previousSize != null) {
                        outputTokens += previousFontName
                            ?: throw IllegalArgumentException("The original PDF font resource cannot be restored.")
                        outputTokens += previousSize
                        outputTokens += Operator.getOperator("Tf")
                    }
                    outputTokens.addAll(restoreColor)
                    // Restore text and fill-color state explicitly. q/Q cannot be inserted inside
                    // a text object in older PDF versions.
                    changed = true
                    operands.clear()
                    continue
                }
                if (name == "Do" && operands.isNotEmpty()) {
                    val objectName = operands.lastOrNull() as? COSName
                    val image = objectName?.let { name ->
                        runCatching { resources?.getXObject(name) }.getOrNull()
                    }
                    if (image is PDImageXObject) {
                        val edit = imageTargets[imageInvocationIndex]
                        val invocation = imageInvocationIndex++
                        if (edit != null) {
                            appliedImages += edit
                            when (edit.action) {
                                "replace" -> {
                                    val replacementName = replacementNames[invocation]
                                        ?: throw IllegalArgumentException("The replacement PDF image could not be prepared.")
                                    operands[operands.lastIndex] = replacementName
                                    changed = true
                                }
                                "transform" -> {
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
                                "delete" -> {
                                    changed = true
                                    operands.clear()
                                    continue
                                }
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
