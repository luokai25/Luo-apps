package com.luo.apps

import org.junit.Assert.assertEquals
import org.junit.Test

class LuoPdfPermanentRedactorTest {
    @Test
    fun mapsRedactionPageIdentityToReorderedOutputPage() {
        val marks = LuoPdfPermanentRedactor.parseMarks(
            """[{"page":5,"left":0.8,"top":0.7,"right":0.1,"bottom":0.2}]""",
            """{"pages":[{"page":2,"rotate":0},{"page":5,"rotate":90},{"page":0,"rotate":0}]}"""
        )

        assertEquals(1, marks.single().pageIndex)
        assertEquals(0.1f, marks.single().left, 0.0001f)
        assertEquals(0.2f, marks.single().top, 0.0001f)
        assertEquals(0.8f, marks.single().right, 0.0001f)
        assertEquals(0.7f, marks.single().bottom, 0.0001f)
    }

    @Test
    fun parsesReplacementTextAndInheritedTypography() {
        val mark = LuoPdfPermanentRedactor.parseMarks(
            """[{"page":0,"left":0.1,"top":0.2,"right":0.8,"bottom":0.3,"replacementText":"Updated title","fontSizeRatio":0.03,"textColor":"rgb(20, 30, 40)","fontFamily":"Arial, sans-serif","bold":true,"italic":true}]""",
            null
        ).single()

        assertEquals("Updated title", mark.replacementText)
        assertEquals(0.03f, mark.fontSizeRatio, 0.0001f)
        assertEquals("rgb(20, 30, 40)", mark.textColor)
        assertEquals("Arial, sans-serif", mark.fontFamily)
        assertEquals(true, mark.bold)
        assertEquals(true, mark.italic)
    }

    @Test(expected = IllegalArgumentException::class)
    fun refusesRedactionOnRemovedPage() {
        LuoPdfPermanentRedactor.parseMarks(
            """[{"page":4,"left":0.1,"top":0.1,"right":0.8,"bottom":0.8}]""",
            """{"pages":[{"page":0},{"page":1}]}"""
        )
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsEmptyRedactionRectangles() {
        LuoPdfPermanentRedactor.parseMarks(
            """[{"page":0,"left":0.2,"top":0.2,"right":0.2,"bottom":0.2}]""",
            null
        )
    }
}
