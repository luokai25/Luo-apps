package com.luo.apps

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.LinkedHashMap
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream
import javax.xml.XMLConstants
import javax.xml.parsers.DocumentBuilderFactory
import javax.xml.transform.OutputKeys
import javax.xml.transform.TransformerFactory
import javax.xml.transform.dom.DOMSource
import javax.xml.transform.stream.StreamResult
import org.w3c.dom.Document
import org.w3c.dom.Element
import org.w3c.dom.Node
import kotlin.math.roundToInt

internal data class LuoWordLayoutSettings(
    val marginTopMm: Double? = null,
    val marginRightMm: Double? = null,
    val marginBottomMm: Double? = null,
    val marginLeftMm: Double? = null,
    val paragraphBeforePt: Double? = null,
    val paragraphAfterPt: Double? = null,
    val lineSpacing: Double? = null,
    val headerText: String = "",
    val footerText: String = "",
    val pageNumbers: Boolean = false,
    val trackChanges: Boolean = false,
    val revisionAuthor: String = "Luo Word",
    val clearHeader: Boolean = false,
    val clearFooter: Boolean = false,
    val sectionIndex: Int? = null,
    val paragraphIndex: Int? = null,
    val pageWidthMm: Double? = null,
    val pageHeightMm: Double? = null,
    val pageOrientation: String? = null,
    val paragraphAlignment: String? = null,
    val indentLeftPt: Double? = null,
    val indentRightPt: Double? = null,
    val firstLineIndentPt: Double? = null,
    val keepWithNext: Boolean? = null,
    val pageBreakBefore: Boolean? = null,
    val widowControl: Boolean? = null
) {
    fun validate() {
        listOf(marginTopMm, marginRightMm, marginBottomMm, marginLeftMm).filterNotNull().forEach {
            require(it in 5.0..50.0) { "Page margins must be between 5 and 50 mm." }
        }
        listOf(paragraphBeforePt, paragraphAfterPt).filterNotNull().forEach {
            require(it in 0.0..100.0) { "Paragraph spacing must be between 0 and 100 pt." }
        }
        lineSpacing?.let {
            require(it in 0.8..3.0) { "Line spacing must be between 0.8 and 3.0." }
        }
        listOf(pageWidthMm, pageHeightMm).filterNotNull().forEach {
            require(it in 50.0..500.0) { "Page dimensions must be between 50 and 500 mm." }
        }
        require((pageWidthMm == null) == (pageHeightMm == null)) {
            "Enter both page width and page height together."
        }
        require(pageOrientation == null || pageOrientation in setOf("portrait", "landscape")) {
            "Page orientation must be portrait or landscape."
        }
        require(paragraphAlignment == null || paragraphAlignment in setOf("left", "center", "right", "both", "justify", "distribute")) {
            "Choose left, center, right, justify or distribute alignment."
        }
        listOf(indentLeftPt, indentRightPt, firstLineIndentPt).filterNotNull().forEach {
            require(it in -100.0..200.0) { "Paragraph indents must be between -100 and 200 pt." }
        }
        require(sectionIndex == null || sectionIndex in 1..100) { "Section number must be between 1 and 100." }
        require(paragraphIndex == null || paragraphIndex in 1..50_000) { "Paragraph number must be between 1 and 50000." }
        require(revisionAuthor.isNotBlank() && revisionAuthor.length <= 80) { "Track Changes author must be 1–80 characters." }
        require(!clearHeader || headerText.isEmpty()) { "Enter header text or choose to remove the header, not both." }
        require(!clearFooter || (footerText.isEmpty() && !pageNumbers)) {
            "Enter footer text/page numbering or choose to remove the footer, not both."
        }
        require(sectionIndex == null || (headerText.isEmpty() && footerText.isEmpty() && !pageNumbers && !clearHeader && !clearFooter)) {
            "Header/footer text, removal and page numbering are document-wide. Clear the section number to change them."
        }
        require(headerText.length <= 300 && footerText.length <= 300) {
            "Header and footer text must be 300 characters or fewer."
        }
        require((headerText + footerText).none { it == '\u0000' || (Character.isISOControl(it) && it != '\n' && it != '\t') }) {
            "Header and footer text contain unsupported control characters."
        }
    }
}

/**
 * Applies global page and paragraph layout changes to a DOCX package after the document
 * engine has replayed its native edit operations. Unspecified numeric values remain untouched.
 * Luo-managed header/footer paragraphs are replaced idempotently; user-authored content is kept.
 */
internal object LuoWordDocxLayoutEditor {
    private const val W = "http://schemas.openxmlformats.org/wordprocessingml/2006/main"
    private const val R = "http://schemas.openxmlformats.org/officeDocument/2006/relationships"
    private const val REL = "http://schemas.openxmlformats.org/package/2006/relationships"
    private const val CT = "http://schemas.openxmlformats.org/package/2006/content-types"
    private const val HEADER_TYPE = "http://schemas.openxmlformats.org/officeDocument/2006/relationships/header"
    private const val FOOTER_TYPE = "http://schemas.openxmlformats.org/officeDocument/2006/relationships/footer"

    fun apply(packageBytes: ByteArray, settings: LuoWordLayoutSettings): ByteArray {
        settings.validate()
        val entries = readPackage(packageBytes)
        val documentBytes = entries["word/document.xml"]
            ?: throw IllegalArgumentException("This DOCX package has no Word document part.")
        val document = parse(documentBytes)
        val sections = elements(document, W, "sectPr").toMutableList()
        if (sections.isEmpty()) {
            val body = elements(document, W, "body").firstOrNull()
                ?: throw IllegalArgumentException("This DOCX package has no document body.")
            val section = document.createElementNS(W, "w:sectPr")
            body.appendChild(section)
            sections += section
        }

        require(settings.sectionIndex == null || settings.sectionIndex <= sections.size) {
            "The selected DOCX section does not exist."
        }
        val targetSections = settings.sectionIndex?.let { listOf(sections[it - 1]) } ?: sections
        targetSections.forEach { section ->
            if (settings.marginTopMm != null || settings.marginRightMm != null ||
                settings.marginBottomMm != null || settings.marginLeftMm != null
            ) {
                val pageMargins = directChild(section, W, "pgMar")
                    ?: document.createElementNS(W, "w:pgMar").also { insertSectionProperty(section, it) }
                setMm(pageMargins, "top", settings.marginTopMm)
                setMm(pageMargins, "right", settings.marginRightMm)
                setMm(pageMargins, "bottom", settings.marginBottomMm)
                setMm(pageMargins, "left", settings.marginLeftMm)
            }
            if (settings.pageWidthMm != null || settings.pageHeightMm != null || settings.pageOrientation != null) {
                val size = directChild(section, W, "pgSz")
                    ?: document.createElementNS(W, "w:pgSz").also { insertSectionProperty(section, it) }
                settings.pageWidthMm?.let { size.setAttributeNS(W, "w:w", millimetersToTwips(it).toString()) }
                settings.pageHeightMm?.let { size.setAttributeNS(W, "w:h", millimetersToTwips(it).toString()) }
                settings.pageOrientation?.let { orientation ->
                    val width = size.getAttributeNS(W, "w").toIntOrNull()
                    val height = size.getAttributeNS(W, "h").toIntOrNull()
                    if (width != null && height != null) {
                        val needsSwap = (orientation == "landscape" && width < height) ||
                            (orientation == "portrait" && width > height)
                        if (needsSwap) {
                            size.setAttributeNS(W, "w:w", height.toString())
                            size.setAttributeNS(W, "w:h", width.toString())
                        }
                    }
                    size.setAttributeNS(W, "w:orient", orientation)
                }
            }
        }

        val allParagraphs = elements(document, W, "p")
        require(settings.paragraphIndex == null || settings.paragraphIndex <= allParagraphs.size) {
            "The selected DOCX paragraph does not exist."
        }
        val targetParagraphs = settings.paragraphIndex?.let { listOf(allParagraphs[it - 1]) } ?: allParagraphs
        if (settings.paragraphBeforePt != null || settings.paragraphAfterPt != null || settings.lineSpacing != null ||
            settings.paragraphAlignment != null || settings.indentLeftPt != null || settings.indentRightPt != null ||
            settings.firstLineIndentPt != null || settings.keepWithNext != null || settings.pageBreakBefore != null ||
            settings.widowControl != null
        ) {
            targetParagraphs.forEach { paragraph ->
                val pPr = directChild(paragraph, W, "pPr")
                    ?: document.createElementNS(W, "w:pPr").also { paragraph.insertBefore(it, paragraph.firstChild) }
                if (settings.paragraphBeforePt != null || settings.paragraphAfterPt != null || settings.lineSpacing != null) {
                    val spacing = directChild(pPr, W, "spacing")
                        ?: document.createElementNS(W, "w:spacing").also { insertParagraphProperty(pPr, it) }
                    settings.paragraphBeforePt?.let { spacing.setAttributeNS(W, "w:before", pointsToTwips(it).toString()) }
                    settings.paragraphAfterPt?.let { spacing.setAttributeNS(W, "w:after", pointsToTwips(it).toString()) }
                    settings.lineSpacing?.let {
                        spacing.setAttributeNS(W, "w:line", (it * 240.0).toInt().toString())
                        spacing.setAttributeNS(W, "w:lineRule", "auto")
                    }
                }
                settings.paragraphAlignment?.let { alignment ->
                    val jc = directChild(pPr, W, "jc")
                        ?: document.createElementNS(W, "w:jc").also { insertParagraphProperty(pPr, it) }
                    jc.setAttributeNS(W, "w:val", if (alignment == "justify") "both" else alignment)
                }
                if (settings.indentLeftPt != null || settings.indentRightPt != null || settings.firstLineIndentPt != null) {
                    val indent = directChild(pPr, W, "ind")
                        ?: document.createElementNS(W, "w:ind").also { insertParagraphProperty(pPr, it) }
                    settings.indentLeftPt?.let { indent.setAttributeNS(W, "w:left", pointsToTwips(it).toString()) }
                    settings.indentRightPt?.let { indent.setAttributeNS(W, "w:right", pointsToTwips(it).toString()) }
                    settings.firstLineIndentPt?.let { indent.setAttributeNS(W, "w:firstLine", pointsToTwips(it).toString()) }
                }
                settings.keepWithNext?.let { enabled ->
                    val keep = directChild(pPr, W, "keepNext")
                        ?: document.createElementNS(W, "w:keepNext").also { insertParagraphProperty(pPr, it) }
                    keep.setAttributeNS(W, "w:val", if (enabled) "true" else "false")
                }
                settings.pageBreakBefore?.let { enabled ->
                    val pageBreak = directChild(pPr, W, "pageBreakBefore")
                        ?: document.createElementNS(W, "w:pageBreakBefore").also { insertParagraphProperty(pPr, it) }
                    pageBreak.setAttributeNS(W, "w:val", if (enabled) "true" else "false")
                }
                settings.widowControl?.let { enabled ->
                    val widow = directChild(pPr, W, "widowControl")
                        ?: document.createElementNS(W, "w:widowControl").also { insertParagraphProperty(pPr, it) }
                    widow.setAttributeNS(W, "w:val", if (enabled) "true" else "false")
                }
            }
        }

        val relsPath = "word/_rels/document.xml.rels"
        val rels = entries[relsPath]?.let(::parse) ?: newRelationshipsDocument()
        var contentTypes = entries["[Content_Types].xml"]?.let(::parse)
            ?: throw IllegalArgumentException("This DOCX package has no content-types manifest.")

        val headerNeeded = settings.headerText.isNotEmpty()
        val footerNeeded = settings.footerText.isNotEmpty() || settings.pageNumbers
        val headerPart = if (headerNeeded) ensurePart(entries, rels, contentTypes, "header", HEADER_TYPE) else null
        val footerPart = if (footerNeeded) ensurePart(entries, rels, contentTypes, "footer", FOOTER_TYPE) else null

        if (headerPart != null) {
            val header = entries[headerPart.path]?.let(::parse) ?: newWordPart("hdr")
            replaceManagedParagraph(header, "LuoWordHeader", settings.headerText, false)
            entries[headerPart.path] = serialize(header)
            targetSections.forEach { setSectionReference(document, it, "headerReference", headerPart.relationshipId) }
        } else if (settings.clearHeader && settings.sectionIndex == null) {
            removeManagedContent(entries, rels, HEADER_TYPE, "LuoWordHeader")
        }

        if (footerPart != null) {
            val footer = entries[footerPart.path]?.let(::parse) ?: newWordPart("ftr")
            replaceManagedParagraph(footer, "LuoWordFooter", settings.footerText, settings.pageNumbers)
            entries[footerPart.path] = serialize(footer)
            targetSections.forEach { setSectionReference(document, it, "footerReference", footerPart.relationshipId) }
        } else if (settings.clearFooter && settings.sectionIndex == null) {
            removeManagedContent(entries, rels, FOOTER_TYPE, "LuoWordFooter")
        }

        entries["word/document.xml"] = serialize(document)
        entries[relsPath] = serialize(rels)
        entries["[Content_Types].xml"] = serialize(contentTypes)
        if (settings.pageNumbers) {
            entries["word/settings.xml"]?.let { bytes ->
                val settingsDoc = parse(bytes)
                val root = settingsDoc.documentElement
                val updateFields = directChild(root, W, "updateFields")
                    ?: settingsDoc.createElementNS(W, "w:updateFields").also(root::appendChild)
                updateFields.setAttributeNS(W, "w:val", "true")
                entries["word/settings.xml"] = serialize(settingsDoc)
            }
        }
        return writePackage(entries)
    }

    private data class PartRef(val path: String, val relationshipId: String)

    private fun ensurePart(
        entries: MutableMap<String, ByteArray>,
        relationships: Document,
        contentTypes: Document,
        kind: String,
        relationshipType: String
    ): PartRef {
        val existing = elements(relationships, REL, "Relationship").firstOrNull {
            it.getAttribute("Type") == relationshipType
        }
        if (existing != null) {
            val target = existing.getAttribute("Target")
            val path = if (target.startsWith("/")) target.removePrefix("/")
                else if (target.startsWith("word/")) target else "word/$target"
            if (entries.containsKey(path)) return PartRef(path, existing.getAttribute("Id"))
        }
        var index = 1
        var path = "word/$kind$index.xml"
        while (entries.containsKey(path)) {
            index++
            path = "word/$kind$index.xml"
        }
        val usedIds = elements(relationships, REL, "Relationship").map { it.getAttribute("Id") }.toSet()
        var relationshipId = "rId1"
        var id = 1
        while (relationshipId in usedIds) relationshipId = "rId" + (++id)
        val relationship = relationships.createElementNS(REL, "Relationship")
        relationship.setAttribute("Id", relationshipId)
        relationship.setAttribute("Type", relationshipType)
        relationship.setAttribute("Target", "$kind$index.xml")
        relationships.documentElement.appendChild(relationship)

        val partName = "/$path"
        val alreadyDeclared = elements(contentTypes, CT, "Override").any { it.getAttribute("PartName") == partName }
        if (!alreadyDeclared) {
            val override = contentTypes.createElementNS(CT, "Override")
            override.setAttribute("PartName", partName)
            override.setAttribute(
                "ContentType",
                if (kind == "header") "application/vnd.openxmlformats-officedocument.wordprocessingml.header+xml"
                else "application/vnd.openxmlformats-officedocument.wordprocessingml.footer+xml"
            )
            contentTypes.documentElement.appendChild(override)
        }
        entries[path] = serialize(newWordPart(if (kind == "header") "hdr" else "ftr"))
        return PartRef(path, relationshipId)
    }

    private fun replaceManagedParagraph(part: Document, bookmarkName: String, text: String, pageNumber: Boolean) {
        val paragraphs = elements(part, W, "p")
        paragraphs.forEach { paragraph ->
            val markers = elements(paragraph, W, "bookmarkStart")
            if (markers.any { it.getAttributeNS(W, "name") == bookmarkName || it.getAttribute("w:name") == bookmarkName }) {
                paragraph.parentNode?.removeChild(paragraph)
            }
        }
        if (text.isEmpty() && !pageNumber) return
        val paragraph = part.createElementNS(W, "w:p")
        val id = if (bookmarkName == "LuoWordHeader") "91001" else "91002"
        val start = part.createElementNS(W, "w:bookmarkStart")
        start.setAttributeNS(W, "w:id", id)
        start.setAttributeNS(W, "w:name", bookmarkName)
        paragraph.appendChild(start)
        if (text.isNotEmpty()) {
            val run = part.createElementNS(W, "w:r")
            val value = part.createElementNS(W, "w:t")
            value.setAttributeNS(XMLConstants.XML_NS_URI, "xml:space", "preserve")
            value.textContent = text
            run.appendChild(value)
            paragraph.appendChild(run)
        }
        if (pageNumber) appendPageField(part, paragraph)
        val end = part.createElementNS(W, "w:bookmarkEnd")
        end.setAttributeNS(W, "w:id", id)
        paragraph.appendChild(end)
        part.documentElement.appendChild(paragraph)
    }

    private fun appendPageField(document: Document, paragraph: Element) {
        fun runWith(localName: String, value: String): Element {
            val run = document.createElementNS(W, "w:r")
            val node = document.createElementNS(W, "w:$localName")
            if (localName == "instrText") node.setAttributeNS(XMLConstants.XML_NS_URI, "xml:space", "preserve")
            if (localName == "fldChar") node.setAttributeNS(W, "w:fldCharType", value)
            else node.textContent = value
            run.appendChild(node)
            return run
        }
        paragraph.appendChild(runWith("fldChar", "begin"))
        paragraph.appendChild(runWith("instrText", " PAGE "))
        paragraph.appendChild(runWith("fldChar", "separate"))
        paragraph.appendChild(runWith("t", "1"))
        paragraph.appendChild(runWith("fldChar", "end"))
    }

    private fun setSectionReference(document: Document, section: Element, localName: String, relationshipId: String) {
        val refs = directChildren(section, W, localName)
        val default = refs.firstOrNull {
            val type = it.getAttributeNS(W, "type").ifBlank { it.getAttribute("w:type") }
            type.isBlank() || type == "default"
        }
        val reference = default ?: document.createElementNS(W, "w:$localName").also {
            val firstNonReference = directChildren(section).firstOrNull {
                it.localName !in setOf("headerReference", "footerReference")
            }
            if (firstNonReference == null) section.appendChild(it) else section.insertBefore(it, firstNonReference)
        }
        reference.setAttributeNS(W, "w:type", "default")
        reference.setAttributeNS(R, "r:id", relationshipId)
    }

    private fun removeManagedContent(
        entries: MutableMap<String, ByteArray>,
        relationships: Document,
        relationshipType: String,
        bookmarkName: String
    ) {
        val relation = elements(relationships, REL, "Relationship").firstOrNull { it.getAttribute("Type") == relationshipType }
            ?: return
        val target = relation.getAttribute("Target")
        val path = if (target.startsWith("/")) target.removePrefix("/") else if (target.startsWith("word/")) target else "word/$target"
        val partBytes = entries[path] ?: return
        val part = parse(partBytes)
        val managed = elements(part, W, "p").filter { paragraph ->
            elements(paragraph, W, "bookmarkStart").any {
                it.getAttributeNS(W, "name") == bookmarkName || it.getAttribute("w:name") == bookmarkName
            }
        }
        managed.forEach { it.parentNode?.removeChild(it) }
        entries[path] = serialize(part)
        // Keep the section reference and relationship so unrelated header/footer content remains visible.
    }

    private fun insertSectionProperty(section: Element, property: Element) {
        val pageSize = directChild(section, W, "pgSz")
        if (pageSize != null) {
            val next = pageSize.nextSibling
            if (next == null) section.appendChild(property) else section.insertBefore(property, next)
            return
        }
        val later = directChildren(section).firstOrNull {
            it.localName in setOf("paperSrc", "pgBorders", "lnNumType", "pgNumType", "cols", "formProt", "vAlign", "noEndnote", "titlePg", "textDirection", "bidi", "rtlGutter", "docGrid", "printerSettings", "sectPrChange")
        }
        if (later == null) section.appendChild(property) else section.insertBefore(property, later)
    }

    private fun insertParagraphProperty(pPr: Element, property: Element) {
        val schemaOrder = listOf(
            "keepNext", "keepLines", "pageBreakBefore", "framePr", "widowControl", "numPr",
            "suppressLineNumbers", "pBdr", "shd", "tabs", "suppressAutoHyphens", "kinsoku",
            "wordWrap", "overflowPunct", "topLinePunct", "autoSpaceDE", "autoSpaceDN", "bidi",
            "adjustRightInd", "snapToGrid", "spacing", "ind", "contextualSpacing", "mirrorIndents",
            "suppressOverlap", "jc", "textDirection", "textAlignment", "outlineLvl", "divId",
            "cnfStyle", "rPr", "sectPr", "pPrChange"
        )
        val propertyOrder = schemaOrder.indexOf(property.localName).let { if (it < 0) Int.MAX_VALUE else it }
        val later = directChildren(pPr).firstOrNull { child ->
            val childOrder = schemaOrder.indexOf(child.localName).let { if (it < 0) Int.MAX_VALUE else it }
            childOrder > propertyOrder
        }
        if (later == null) pPr.appendChild(property) else pPr.insertBefore(property, later)
    }

    private fun setMm(element: Element, name: String, value: Double?) {
        if (value == null) return
        val twips = (value * 1440.0 / 25.4).toInt()
        element.setAttributeNS(W, "w:$name", twips.toString())
    }

    private fun pointsToTwips(value: Double): Int = (value * 20.0).toInt()

    private fun millimetersToTwips(value: Double): Int = (value * 1440.0 / 25.4).roundToInt()

    private fun newRelationshipsDocument(): Document {
        val doc = newDocument()
        doc.appendChild(doc.createElementNS(REL, "Relationships"))
        return doc
    }

    private fun newWordPart(rootName: String): Document {
        val doc = newDocument()
        doc.appendChild(doc.createElementNS(W, "w:$rootName"))
        return doc
    }

    private fun newDocument(): Document = secureFactory().newDocumentBuilder().newDocument()

    private fun parse(bytes: ByteArray): Document =
        secureFactory().newDocumentBuilder().parse(ByteArrayInputStream(bytes))

    private fun secureFactory(): DocumentBuilderFactory = DocumentBuilderFactory.newInstance().apply {
        isNamespaceAware = true
        isXIncludeAware = false
        setExpandEntityReferences(false)
        setFeature("http://apache.org/xml/features/disallow-doctype-decl", true)
        setFeature("http://xml.org/sax/features/external-general-entities", false)
        setFeature("http://xml.org/sax/features/external-parameter-entities", false)
        runCatching { setAttribute("http://javax.xml.XMLConstants/property/accessExternalDTD", "") }
        runCatching { setAttribute("http://javax.xml.XMLConstants/property/accessExternalSchema", "") }
    }

    private fun serialize(document: Document): ByteArray {
        val transformer = TransformerFactory.newInstance().apply {
            setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true)
            runCatching { setAttribute("http://javax.xml.XMLConstants/property/accessExternalDTD", "") }
            runCatching { setAttribute("http://javax.xml.XMLConstants/property/accessExternalStylesheet", "") }
        }.newTransformer().apply {
            setOutputProperty(OutputKeys.ENCODING, "UTF-8")
            setOutputProperty(OutputKeys.OMIT_XML_DECLARATION, "no")
        }
        return ByteArrayOutputStream().use { output ->
            transformer.transform(DOMSource(document), StreamResult(output))
            output.toByteArray()
        }
    }

    private fun readPackage(bytes: ByteArray): LinkedHashMap<String, ByteArray> {
        val entries = LinkedHashMap<String, ByteArray>()
        ZipInputStream(ByteArrayInputStream(bytes)).use { input ->
            while (true) {
                val entry = input.nextEntry ?: break
                if (!entry.isDirectory) entries[entry.name] = input.readBytes()
                input.closeEntry()
            }
        }
        require(entries.size <= 20_000) { "This DOCX archive contains too many package entries." }
        return entries
    }

    private fun writePackage(entries: Map<String, ByteArray>): ByteArray =
        ByteArrayOutputStream().use { output ->
            ZipOutputStream(output).use { zip ->
                entries.forEach { (name, bytes) ->
                    zip.putNextEntry(ZipEntry(name))
                    zip.write(bytes)
                    zip.closeEntry()
                }
            }
            output.toByteArray()
        }

    private fun elements(node: Node, namespace: String, localName: String): List<Element> {
        val list = (node as? org.w3c.dom.Document)?.getElementsByTagNameNS(namespace, localName)
            ?: (node as? Element)?.getElementsByTagNameNS(namespace, localName)
            ?: return emptyList()
        return (0 until list.length).mapNotNull { list.item(it) as? Element }
    }

    private fun directChild(parent: Element, namespace: String, localName: String): Element? =
        directChildren(parent, namespace, localName).firstOrNull()

    private fun directChildren(parent: Element, namespace: String, localName: String): List<Element> =
        directChildren(parent).filter { it.namespaceURI == namespace && it.localName == localName }

    private fun directChildren(parent: Element): List<Element> {
        val result = mutableListOf<Element>()
        var child = parent.firstChild
        while (child != null) {
            if (child is Element) result += child
            child = child.nextSibling
        }
        return result
    }
}
