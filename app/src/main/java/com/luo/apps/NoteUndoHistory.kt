package com.luo.apps

import java.util.ArrayDeque

/** Bounded in-memory edit history. Consecutive edits within the coalescing window share one checkpoint. */
internal class NoteUndoHistory<T>(
    private val capacity: Int = 50,
    private val coalesceWindowMs: Long = 700L
) {
    private val undoStack = ArrayDeque<T>()
    private val redoStack = ArrayDeque<T>()
    private var lastEditAt = Long.MIN_VALUE

    init {
        require(capacity > 0)
        require(coalesceWindowMs >= 0L)
    }

    val canUndo: Boolean get() = undoStack.isNotEmpty()
    val canRedo: Boolean get() = redoStack.isNotEmpty()

    fun record(before: T, timestampMs: Long) {
        val startsNewGroup = lastEditAt == Long.MIN_VALUE || timestampMs < lastEditAt || timestampMs - lastEditAt > coalesceWindowMs
        if (startsNewGroup) {
            undoStack.addLast(before)
            while (undoStack.size > capacity) undoStack.removeFirst()
        }
        redoStack.clear()
        lastEditAt = timestampMs
    }

    fun undo(current: T): T? {
        if (undoStack.isEmpty()) return null
        redoStack.addLast(current)
        lastEditAt = Long.MIN_VALUE
        return undoStack.removeLast()
    }

    fun redo(current: T): T? {
        if (redoStack.isEmpty()) return null
        undoStack.addLast(current)
        while (undoStack.size > capacity) undoStack.removeFirst()
        lastEditAt = Long.MIN_VALUE
        return redoStack.removeLast()
    }

    fun clear() {
        undoStack.clear()
        redoStack.clear()
        lastEditAt = Long.MIN_VALUE
    }
}
