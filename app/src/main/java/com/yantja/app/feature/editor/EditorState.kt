package com.yantja.app.feature.editor

import kotlinx.coroutines.flow.StateFlow

/** What the formatting toolbar can apply, and what it shows as active at the caret. */
sealed interface Format {
    data object Bold : Format

    data object Italic : Format

    data object Strikethrough : Format

    data object Code : Format

    /** Reported as active inside a link; links are set with [BlockEditor.setLink], not toggled. */
    data object Link : Format

    data class Heading(val level: Int) : Format

    data object Bullet : Format

    data object Numbered : Format

    data object Check : Format

    data object Quote : Format

    data object CodeBlock : Format
}

/**
 * The editor as the entry screen sees it (docs/EDITOR.md, "Behind an interface"). Keeping the screen to this
 * surface keeps the implementation replaceable.
 */
interface EditorState {
    fun load(markdown: String)

    fun toMarkdown(): String

    val isDirty: StateFlow<Boolean>
    val activeFormats: StateFlow<Set<Format>>
    val canUndo: StateFlow<Boolean>
    val canRedo: StateFlow<Boolean>

    fun toggle(format: Format)

    fun insertAttachment(attachmentId: String)

    fun undo()

    fun redo()
}

/** A selection inside one block, in the block's own text coordinates. */
data class Caret(val key: Long, val start: Int, val end: Int = start) {
    val collapsed: Boolean get() = start == end
}

/** Asks the block [caret] names to take focus and select that range. [id] tells repeated requests apart. */
data class FocusRequest(val id: Long, val caret: Caret)
