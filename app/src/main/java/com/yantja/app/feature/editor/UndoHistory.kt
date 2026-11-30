package com.yantja.app.feature.editor

/**
 * Undo and redo for one editing session. Edits closer together than [coalesceMillis] form a single step,
 * so undo takes back a burst of typing rather than one character.
 */
class UndoHistory<T>(private val limit: Int = 200, private val coalesceMillis: Long = 1_000) {
    private val undoStack = ArrayDeque<T>()
    private val redoStack = ArrayDeque<T>()
    private var lastEditAt: Long? = null

    val canUndo: Boolean get() = undoStack.isNotEmpty()
    val canRedo: Boolean get() = redoStack.isNotEmpty()

    /**
     * Call before applying an edit, with the value as it was before the edit. An edit with [coalesce] false
     * (splitting a paragraph, toggling bold) is always its own step, and so is the edit after it.
     */
    fun record(before: T, nowMillis: Long, coalesce: Boolean = true) {
        val last = lastEditAt
        if (!coalesce || last == null || nowMillis - last > coalesceMillis || undoStack.isEmpty()) {
            undoStack.addLast(before)
            if (undoStack.size > limit) undoStack.removeFirst()
        }
        lastEditAt = if (coalesce) nowMillis else null
        redoStack.clear()
    }

    fun clear() {
        undoStack.clear()
        redoStack.clear()
        lastEditAt = null
    }

    /** Returns the value to show, or null when there is nothing to undo. */
    fun undo(current: T): T? {
        val previous = undoStack.removeLastOrNull() ?: return null
        redoStack.addLast(current)
        lastEditAt = null
        return previous
    }

    fun redo(current: T): T? {
        val next = redoStack.removeLastOrNull() ?: return null
        undoStack.addLast(current)
        lastEditAt = null
        return next
    }
}
