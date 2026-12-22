package com.luo.apps

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LuoDocumentWorkspaceTest {
    @Test
    fun askDocumentsReturnsLiteralPageReferencedEvidence() {
        val markdown = """
            # Report
            ## Page 1
            General introduction.
            ## Page 2
            Payment deadline: 30 December 2026. Please pay the invoice before this date.
            ## Page 3
            Contact details.
        """.trimIndent()

        val evidence = LuoDocumentWorkspace.findEvidence(markdown, "What is the payment deadline?")
        assertTrue(evidence.isNotEmpty())
        assertEquals(2, evidence.first().page)
        assertTrue(evidence.first().text.contains("30 December 2026"))
    }

    @Test
    fun documentDiffShowsAddedAndRemovedLines() {
        val diff = LuoDocumentWorkspace.compareMarkdown("alpha\nold line", "alpha\nnew line")
        assertEquals(setOf("−", "+"), diff.map { it.prefix }.toSet())
        assertTrue(diff.any { it.text == "old line" })
        assertTrue(diff.any { it.text == "new line" })
    }

    @Test
    fun scannerInsightsRecognizeInvoiceAmountsAndDates() {
        val result = LuoScannerInsights.analyze("INVOICE\nInvoice No 123\nAmount Due: EGP 1,250.00\nDue date: 2026-12-30")
        assertEquals("Invoice", result.documentType)
        assertTrue(result.amounts.any { it.contains("EGP 1,250.00") })
        assertTrue(result.dates.contains("2026-12-30"))
    }
    @Test
    fun chapterThreeQuestionReturnsChapterThreeSourceLines() {
        val markdown = """
            ## Chapter 2
            Earlier material.
            ## Chapter 3
            This chapter explains the core process.
            The second key point is document verification.
            ## Chapter 4
            Later material.
        """.trimIndent()
        val evidence = LuoDocumentWorkspace.findEvidence(markdown, "Summarize chapter three")
        assertTrue(evidence.isNotEmpty())
        assertTrue(evidence.any { it.text.contains("core process") })
        assertTrue(evidence.none { it.text.contains("Later material") })
    }

}

