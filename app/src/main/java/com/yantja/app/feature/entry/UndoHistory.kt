package com.yantja.app.feature.entry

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

    /** Call before applying an edit, with the value as it was before the edit. */
    fun record(before: T, nowMillis: Long) {
        val last = lastEditAt
        if (last == null || nowMillis - last > coalesceMillis || undoStack.isEmpty()) {
            undoStack.addLast(before)
            if (undoStack.size > limit) undoStack.removeFirst()
        }
        lastEditAt = nowMillis
        redoStack.clear()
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
