package com.luo.apps

import org.xml.sax.SAXException
import org.xml.sax.helpers.DefaultHandler
import java.io.StringReader
import javax.xml.parsers.SAXParserFactory
import javax.xml.XMLConstants
import org.xml.sax.InputSource

/**
 * Extracts readable Office text from one bounded OOXML part.
 * DTD declarations are rejected and external entity resolution is disabled.
 */
internal fun extractLuoOfficeXmlText(xml: String, extension: String): String {
    require(xml.length <= 2 * 1024 * 1024) { "Office XML part exceeds the 2 MB safety limit." }
    val upperXml = xml.uppercase()
    require(!upperXml.contains("<!DOCTYPE") && !upperXml.contains("<!ENTITY")) {
        "Office XML declarations are not allowed."
    }
    val format = extension.lowercase()
    require(format in setOf("docx", "pptx", "xlsx")) { "Unsupported Office document format." }

    val factory = SAXParserFactory.newInstance().apply {
        isNamespaceAware = true
        runCatching { isXIncludeAware = false }
        runCatching { setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true) }
        setFeature("http://xml.org/sax/features/external-general-entities", false)
        setFeature("http://xml.org/sax/features/external-parameter-entities", false)
        runCatching { setFeature("http://apache.org/xml/features/nonvalidating/load-external-dtd", false) }
        runCatching { setAttribute(XMLConstants.ACCESS_EXTERNAL_DTD, "") }
        runCatching { setAttribute(XMLConstants.ACCESS_EXTERNAL_SCHEMA, "") }
    }
    val reader = factory.newSAXParser().xmlReader.apply {
        setFeature("http://xml.org/sax/features/external-general-entities", false)
        setFeature("http://xml.org/sax/features/external-parameter-entities", false)
        runCatching { setFeature("http://apache.org/xml/features/nonvalidating/load-external-dtd", false) }
        runCatching { setProperty(XMLConstants.ACCESS_EXTERNAL_DTD, "") }
        runCatching { setProperty(XMLConstants.ACCESS_EXTERNAL_SCHEMA, "") }
    }
    val output = StringBuilder()
    var captureDepth = 0
    var tableCellDepth = 0
    var tableCellCount = 0
    val handler = object : DefaultHandler() {
        override fun startElement(uri: String?, localName: String?, qName: String?, attributes: org.xml.sax.Attributes?) {
            val tag = localName?.takeIf { it.isNotBlank() } ?: qName.orEmpty().substringAfter(':')
            if (format == "docx" && tag == "tr") tableCellCount = 0
            if (format == "docx" && tag == "tc") {
                if (tableCellCount > 0) output.append(" | ")
                tableCellCount++
                tableCellDepth++
            }
            if (tag == "t" || tag == "v") captureDepth++
            // Preserve structural separators that are otherwise lost by plain text extraction.
            if (format == "docx" && tag == "tab") output.append('\t')
            if ((format == "docx" || format == "pptx") && (tag == "br" || tag == "cr")) output.append('\n')
        }

        override fun characters(ch: CharArray, start: Int, length: Int) {
            if (captureDepth > 0 && output.length < 100_000) {
                output.append(ch, start, minOf(length, 100_000 - output.length))
            }
            if (output.length >= 100_000) throw SAXException("Office text preview reached its 100 KB limit.")
        }

        override fun endElement(uri: String?, localName: String?, qName: String?) {
            val tag = localName?.takeIf { it.isNotBlank() } ?: qName.orEmpty().substringAfter(':')
            if ((tag == "t" || tag == "v") && captureDepth > 0) captureDepth--
            if (format == "xlsx" && tag == "c") output.append(" | ")
            if (format == "docx" && tag == "tc" && tableCellDepth > 0) {
                if (output.isNotEmpty() && output.last() == '\n') output.setLength(output.length - 1)
                tableCellDepth--
            }
            if ((format == "docx" && (tag == "tr" || tag == "p")) ||
                (format == "pptx" && tag == "p") ||
                (format == "xlsx" && tag == "row")) {
                output.append('\n')
            }
        }
    }
    reader.entityResolver = org.xml.sax.EntityResolver { _, _ -> InputSource(StringReader("")) }
    reader.contentHandler = handler
    reader.parse(InputSource(StringReader(xml)))
    return output.toString().trim()
}
