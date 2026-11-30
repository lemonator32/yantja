package com.yantja.app.feature.editor

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test

class UndoHistoryTest {
    @Test
    fun burstOfTyping_undoesAsOneStep() {
        val history = UndoHistory<String>(coalesceMillis = 1_000)
        history.record("", nowMillis = 0)
        history.record("H", nowMillis = 100)
        history.record("He", nowMillis = 200)

        assertEquals("", history.undo(current = "Hey"))
        assertFalse(history.canUndo)
    }

    @Test
    fun pausesSplitSteps_andRedoReappliesThem() {
        val history = UndoHistory<String>(coalesceMillis = 1_000)
        history.record("", nowMillis = 0)
        history.record("One", nowMillis = 5_000)

        assertEquals("One", history.undo(current = "One two"))
        assertEquals("", history.undo(current = "One"))
        assertNull(history.undo(current = ""))

        assertEquals("One", history.redo(current = ""))
        assertEquals("One two", history.redo(current = "One"))
        assertNull(history.redo(current = "One two"))
    }

    @Test
    fun newEdit_clearsRedo() {
        val history = UndoHistory<String>()
        history.record("a", nowMillis = 0)
        history.undo(current = "ab")
        history.record("a", nowMillis = 10_000)

        assertFalse(history.canRedo)
    }
}
