package com.luo.apps

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LuoMdMarkdownTest {
    @Test
    fun preservesPageOrderAndSeparatesPages() {
        assertEquals(
            "## Page 1\n\nFirst page\n\n## Page 2\n\nSecond page",
            buildLuoMarkdown(listOf("First page", "Second page"))
        )
    }

    @Test
    fun marksPagesWithNoRecognizedText() {
        assertEquals(
            "## Page 1\n\n_No readable text detected on this page._",
            buildLuoMarkdown(listOf("  "))
        )
    }

    @Test
    fun preservesArabicAndMixedDirectionTextExactly() {
        val arabic = "مرحبا بالعالم - Hello world"
        assertEquals("## Page 1\n\n$arabic", buildLuoMarkdown(listOf(arabic)))
    }

    @Test
    fun supportsTheFullThreeHundredPageBatch() {
        val markdown = buildLuoMarkdown(List(300) { "Text ${it + 1}" })
        assertEquals(300, Regex("## Page ").findAll(markdown).count())
        assertTrue(markdown.contains("## Page 300\n\nText 300"))
    }

    @Test
    fun marksPagesWhoseOcrFailedInsteadOfSilentlyDroppingThem() {
        assertEquals(
            "## Page 1\n\nFirst page\n\n## Page 2\n\n_OCR failed on this page. Re-scan or retry this page._",
            buildLuoMarkdown(listOf("First page", null))
        )
    }
}
