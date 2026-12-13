package com.luo.apps

import androidx.compose.ui.text.AnnotatedString
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LuoCodeEditorTest {
    @Test fun boundsUndoHistoryBySnapshotSize() {
        val history = (1..50).map { "x".repeat(1024) + it }
        assertEquals(40, boundedCodeHistory(history, "small").size)
        assertTrue(boundedCodeHistory(history, "x".repeat(600 * 1024)).isEmpty())
        assertEquals(2, boundedCodeHistory(history, "x".repeat(200 * 1024)).size)
    }

    @Test fun recognizesClaudeSlashCommandAndOptionalPrompt() {
        assertEquals("", parseClaudeCommand(" /claude "))
        assertEquals("build a notes app", parseClaudeCommand("/claude build a notes app"))
        assertEquals(null, parseClaudeCommand("/claudex"))
        assertEquals(null, parseClaudeCommand("/unknown"))
        assertEquals(null, parseClaudeCommand("just text"))
    }

    @Test fun findsAllNonOverlappingMatches() {
        assertEquals(listOf(0, 9), findCodeMatches("Luo code Luo code", "Luo"))
    }

    @Test fun emptySearchHasNoMatches() {
        assertTrue(findCodeMatches("source", "").isEmpty())
    }

    @Test fun highlightsKotlinKeywordsAndStringsWithoutChangingText() {
        val source = AnnotatedString("fun main() = \"Luo\"")
        val result = codeHighlight(source, "Main.kt")
        assertEquals(source.text, result.text)
        assertTrue(result.spanStyles.isNotEmpty())
    }

    @Test fun highlightsPythonKeywords() {
        val result = codeHighlight(AnnotatedString("def hello():\n    return True"), "main.py")
        assertTrue(result.spanStyles.isNotEmpty())
    }

    @Test fun runsJavaScriptAndCapturesPrintOutput() {
        val result = LuoCodeRuntime.runJavaScript("print('hello'); 2 + 2")
        assertTrue(result.contains("hello"))
        assertTrue(result.contains("4"))
    }

    @Test fun blocksJavaClassAccess() {
        val result = LuoCodeRuntime.runJavaScript("java.lang.System")
        assertTrue(result.startsWith("Execution error:"))
    }

    @Test fun stopsRunawayLoops() {
        val result = LuoCodeRuntime.runJavaScript("while (true) {}")
        assertTrue(result.contains("instruction budget exceeded"))
    }

    @Test fun rejectsOversizedSource() {
        val result = LuoCodeRuntime.runJavaScript(" ".repeat(128_001))
        assertTrue(result.contains("exceeds 128 KB"))
    }
}
