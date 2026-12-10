package com.luo.apps

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NoteUndoHistoryTest {
    @Test fun coalescesRapidTypingIntoOneUndoCheckpoint() {
        val history = NoteUndoHistory<String>()
        history.record("", 1_000L)
        history.record("a", 1_200L)
        history.record("ab", 1_500L)
        assertEquals("", history.undo("abc"))
        assertEquals("abc", history.redo(""))
    }

    @Test fun separatesEditsAfterTheCoalescingWindow() {
        val history = NoteUndoHistory<String>()
        history.record("first", 1_000L)
        history.record("second", 1_800L)
        assertEquals("second", history.undo("third"))
        assertEquals("first", history.undo("second"))
    }

    @Test fun newEditAfterUndoInvalidatesRedo() {
        val history = NoteUndoHistory<String>()
        history.record("A", 1_000L)
        assertEquals("A", history.undo("B"))
        assertTrue(history.canRedo)
        history.record("A", 2_000L)
        assertFalse(history.canRedo)
    }

    @Test fun historyIsBoundedAndCanBeCleared() {
        val history = NoteUndoHistory<Int>(capacity = 2, coalesceWindowMs = 0)
        history.record(0, 1)
        history.record(1, 2)
        history.record(2, 3)
        assertEquals(2, history.undo(3))
        assertEquals(1, history.undo(2))
        assertFalse(history.canUndo)
        history.clear()
        assertFalse(history.canUndo)
        assertFalse(history.canRedo)
    }
}
