package com.luo.apps

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LuoWordCodeEditorTest {
    @Test
    fun preservesValidJsonSourceExactly() {
        val source = "{\n  \"name\": \"Luo\",\n  \"enabled\": true\n}"
        val output = LuoWordCodeEditor.export("json", source).toString(Charsets.UTF_8)
        assertEquals(source, output)
    }

    @Test(expected = Exception::class)
    fun rejectsMalformedJson() {
        LuoWordCodeEditor.export("json", """{"name": }""")
    }

    @Test
    fun supportsMarkdownSourceEditingWithoutRewritingFormatting() {
        val source = "# Luo Word\n\n**Bold** and *italic* text.\n- First\n- Second"
        assertTrue(LuoWordCodeEditor.supportedExtensions.contains("md"))
        assertTrue(LuoWordCodeEditor.supportedExtensions.contains("markdown"))
        assertEquals(source, LuoWordCodeEditor.export("md", source).toString(Charsets.UTF_8))
    }

    @Test
    fun acceptsWellFormedXml() {
        val source = "<?xml version=\"1.0\"?><root><item id=\"1\"/></root>"
        assertEquals(source, LuoWordCodeEditor.export("xml", source).toString(Charsets.UTF_8))
    }

    @Test(expected = Exception::class)
    fun rejectsXmlExternalEntityDeclarations() {
        LuoWordCodeEditor.export(
            "xml",
            """<!DOCTYPE root [<!ENTITY x SYSTEM "file:///etc/passwd">]><root>&x;</root>"""
        )
    }

    @Test
    fun acceptsRtfWithHeader() {
        val source = """{\rtf1\ansi Luo Word}"""
        assertEquals(source, LuoWordCodeEditor.export("rtf", source).toString(Charsets.UTF_8))
    }
}
