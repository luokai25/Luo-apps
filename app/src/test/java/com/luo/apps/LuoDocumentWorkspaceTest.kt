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
        assertEquals(setOf("−", "+"), diff.filter { it.prefix != " " }.map { it.prefix }.toSet())
        assertTrue(diff.any { it.text == "old line" })
        assertTrue(diff.any { it.text == "new line" })
    }

    @Test
    fun documentDiffPreservesChangeOrderAndContext() {
        val diff = LuoDocumentWorkspace.compareMarkdown(
            "Header\nOld clause\nFooter",
            "Header\nNew clause\nFooter"
        )
        assertEquals(listOf(" ", "−", "+", " "), diff.map { it.prefix })
        assertEquals(listOf("Header", "Old clause", "New clause", "Footer"), diff.map { it.text })
    }

    @Test
    fun documentDiffReturnsNoChangesForIdenticalDocuments() {
        assertTrue(LuoDocumentWorkspace.compareMarkdown("same\ncontent", "same\ncontent").isEmpty())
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
            Chapter 2
            Earlier material.
            Chapter 3
            This chapter explains the core process.
            The second key point is document verification.
            Chapter 4
            Later material.
        """.trimIndent()
        val evidence = LuoDocumentWorkspace.findEvidence(markdown, "Summarize chapter three")
        assertTrue(evidence.isNotEmpty())
        assertTrue(evidence.any { it.text.contains("core process") })
        assertTrue(evidence.none { it.text.contains("Later material") })
    }


    @Test
    fun extractiveAnswerReturnsCitedPageAndMatchStrength() {
        val markdown = """
            # Page 1
            Introduction.
            # Page 2
            Payment is due by 2026-12-31. The total is EGP 1,250.
        """.trimIndent()
        val answer = LuoDocumentWorkspace.answerFromDocument(markdown, "What is the payment deadline?")
        assertTrue(answer != null)
        assertTrue(answer!!.text.contains("2026-12-31"))
        assertTrue(answer.sources.any { it.page == 2 })
        assertTrue(answer.confidence in 35..92)
        assertTrue(!answer.isSummary)
    }

    @Test
    fun chapterSummaryStaysInsideRequestedChapter() {
        val markdown = """
            # Page 1
            General introduction.
            # Chapter 3
            The report describes the project goals.
            The team completed the first milestone.
            # Chapter 4
            Later material is not part of chapter three.
        """.trimIndent()
        val answer = LuoDocumentWorkspace.answerFromDocument(markdown, "Summarize chapter three")
        assertTrue(answer != null)
        assertTrue(answer!!.isSummary)
        assertTrue(answer.text.contains("project goals"))
        assertTrue(!answer.text.contains("Later material"))
    }

    @Test
    fun unsupportedQuestionDoesNotProduceAnInventedAnswer() {
        val answer = LuoDocumentWorkspace.answerFromDocument(
            "# Page 1\\nThis report discusses a payment deadline.",
            "What is the author's phone number?"
        )
        assertTrue(answer == null)
    }
}

