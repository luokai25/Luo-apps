package com.luo.apps

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LuoWordReviewParserTest {
    @Test
    fun summarizesAdditionsRemovalsAndFormattingRevisions() {
        val changes = LuoWordReviewParser.parse(
            """{"version":3,"ops":[{"op":"insertText","text":"New paragraph"},{"op":"deleteText","text":"Old paragraph"},{"op":"format","text":"bold"}]}""",
            null
        )

        assertEquals(3, changes.size)
        assertEquals("Addition", changes[0].title)
        assertEquals("New paragraph", changes[0].detail)
        assertEquals("Removal", changes[1].title)
        assertEquals("Old paragraph", changes[1].detail)
        assertEquals("Revision", changes[2].title)
    }

    @Test
    fun includesPdfAnnotationMarksInReview() {
        val changes = LuoWordReviewParser.parse(
            null,
            """{"version":1,"annotations":[{"type":"highlight","page":2}]}"""
        )

        assertEquals(1, changes.size)
        assertEquals("PDF annotation", changes.single().title)
        assertTrue(changes.single().detail.contains("page 3"))
    }

    @Test
    fun distinguishesPdfTextReplacementAndTypographyRevision() {
        val changes = LuoWordReviewParser.parse(
            null,
            null,
            """[
              {"page":0,"selectedText":"Old title","replacementText":"New title"},
              {"page":1,"selectedText":"Bold heading","replacementText":"Bold heading","fontFamily":"Arial","fontSizeRatio":0.03,"pageWidth":400}
            ]"""
        )

        assertEquals(2, changes.size)
        assertEquals("PDF text replacement", changes[0].title)
        assertTrue(changes[0].detail.contains("Old title"))
        assertTrue(changes[0].detail.contains("New title"))
        assertEquals("PDF typography revision", changes[1].title)
        assertTrue(changes[1].detail.contains("Arial"))
        assertTrue(changes[1].detail.contains("pt"))
    }

    @Test
    fun includesPendingPermanentRedactionsInReview() {
        val changes = LuoWordReviewParser.parse(
            null,
            null,
            """[{"page":1,"left":0.1,"top":0.2,"right":0.5,"bottom":0.4}]"""
        )

        assertEquals(1, changes.size)
        assertEquals("Pending permanent redaction", changes.single().title)
        assertEquals("Blackout area on page 2", changes.single().detail)
    }
}
