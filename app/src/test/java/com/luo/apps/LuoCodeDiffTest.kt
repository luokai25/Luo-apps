package com.luo.apps

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LuoCodeDiffTest {
    @Test
    fun marksAddedAndRemovedLines() {
        val result = LuoCodeDiff.preview("alpha\nbeta\n", "alpha\ngamma\n")
        assertTrue(result.contains("- beta"))
        assertTrue(result.contains("+ gamma"))
    }

    @Test
    fun normalizesWindowsLineEndings() {
        assertEquals("  one\n  two", LuoCodeDiff.preview("one\r\ntwo", "one\ntwo"))
    }

    @Test
    fun handlesNewAndDeletedFiles() {
        assertTrue(LuoCodeDiff.preview(null, "hello").contains("+ hello"))
        assertTrue(LuoCodeDiff.preview("hello", null).contains("- hello"))
    }

    @Test
    fun refusesExcessiveDiffWork() {
        val oldText = (1..700).joinToString("\n") { "old-$it" }
        val newText = (1..700).joinToString("\n") { "new-$it" }
        assertTrue(LuoCodeDiff.preview(oldText, newText).contains("too large"))
    }
}
