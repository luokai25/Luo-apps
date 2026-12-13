package com.luo.apps

import org.xml.sax.Attributes
import org.xml.sax.SAXException
import org.xml.sax.helpers.DefaultHandler
import java.io.StringReader
import javax.xml.parsers.SAXParserFactory
import org.xml.sax.InputSource

/**
 * Extracts readable Office text from one bounded OOXML part.
 * DTDs and all external entities are disabled; malformed XML fails closed.
 */
internal fun extractLuoOfficeXmlText(xml: String, extension: String): String {
    require(xml.length <= 2 * 1024 * 1024) { "Office XML part exceeds the 2 MB safety limit." }
    require(!Regex("<!\\\\s*(DOCTYPE|ENTITY)\\\\b", RegexOption.IGNORE_CASE).containsMatchIn(xml)) { "Office XML declarations are not allowed." }\n    val format = extension.lowercase()
    require(format in setOf("docx", "pptx", "xlsx")) { "Unsupported Office document format." }

    val factory = SAXParserFactory.newInstance().apply {
        isNamespaceAware = true
        isXIncludeAware = false
        setFeature("http://apache.org/xml/features/disallow-doctype-decl", true)
        setFeature("http://xml.org/sax/features/external-general-entities", false)
        setFeature("http://xml.org/sax/features/external-parameter-entities", false)
        setFeature("http://apache.org/xml/features/nonvalidating/load-external-dtd", false)
    }
    val reader = factory.newSAXParser().xmlReader.apply {
        setFeature("http://xml.org/sax/features/external-general-entities", false)
        setFeature("http://xml.org/sax/features/external-parameter-entities", false)
        setFeature("http://apache.org/xml/features/nonvalidating/load-external-dtd", false)
    }
    val output = StringBuilder()
    var captureDepth = 0
    val handler = object : DefaultHandler() {
        override fun startElement(uri: String?, localName: String?, qName: String?, attributes: Attributes?) {
            val tag = localName?.takeIf { it.isNotBlank() } ?: qName.orEmpty().substringAfter(':')
            if (tag in setOf("t", "v")) captureDepth++
        }

        override fun characters(ch: CharArray, start: Int, length: Int) {
            if (captureDepth > 0 && output.length < 100_000) {
                output.append(ch, start, minOf(length, 100_000 - output.length))
            }
            if (output.length >= 100_000) throw SAXException("Office text preview reached its 100 KB limit.")
        }

        override fun endElement(uri: String?, localName: String?, qName: String?) {
            val tag = localName?.takeIf { it.isNotBlank() } ?: qName.orEmpty().substringAfter(':')
            if (tag in setOf("t", "v") && captureDepth > 0) captureDepth--
            if (format == "xlsx" && tag == "c") output.append(" | ")
            if ((format == "docx" && tag == "p") || (format == "pptx" && tag == "p") || (format == "xlsx" && tag == "row")) {
                output.append('\n')
            }
        }
    }
    reader.entityResolver = org.xml.sax.EntityResolver { _, _ -> InputSource(StringReader("")) }\n    reader.contentHandler = handler
    reader.parse(InputSource(StringReader(xml)))
    return output.toString().trim()
}
