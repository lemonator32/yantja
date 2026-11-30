package com.yantja.app.feature.editor

import com.yantja.app.core.markdown.AttachmentBlock
import com.yantja.app.core.markdown.Block
import com.yantja.app.core.markdown.BlockStyle
import com.yantja.app.core.markdown.CodeBlock
import com.yantja.app.core.markdown.DividerBlock
import com.yantja.app.core.markdown.InlineStyle
import com.yantja.app.core.markdown.MarkdownParser
import com.yantja.app.core.markdown.MarkdownSerializer
import com.yantja.app.core.markdown.ParsedMarkdown
import com.yantja.app.core.markdown.RawBlock
import com.yantja.app.core.markdown.RichText
import com.yantja.app.core.markdown.Span
import com.yantja.app.core.markdown.TextBlock
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * The block editor's document and every editing operation on it (docs/EDITOR.md). Plain Kotlin with no Compose
 * dependency, so the editing rules are unit-tested; [BlockEditorView] renders it and forwards input.
 *
 * Text positions are in each block's own text. [onEdit] runs after every change to the content, never after
 * [load], so opening an entry never causes a save.
 */
class BlockEditor(private val now: () -> Long = System::currentTimeMillis) : EditorState {
    private val parser = MarkdownParser()
    private var base = ParsedMarkdown.Empty

    private val _blocks = MutableStateFlow<List<Block>>(listOf(newParagraph()))
    val blocks: StateFlow<List<Block>> = _blocks.asStateFlow()

    private val _focusRequest = MutableStateFlow<FocusRequest?>(null)
    val focusRequest: StateFlow<FocusRequest?> = _focusRequest.asStateFlow()
    private var focusIds = 0L

    /** The selection the user last had, as reported by the view. */
    var caret: Caret? = null
        private set

    /**
     * Inline styles chosen with a collapsed caret (tapping Bold with nothing selected). They apply to the next
     * text typed at the caret, and are forgotten when the caret moves.
     */
    private var pending: Set<InlineStyle>? = null

    private val history = UndoHistory<Snapshot>()
    private val _isDirty = MutableStateFlow(false)
    override val isDirty: StateFlow<Boolean> = _isDirty.asStateFlow()
    private val _activeFormats = MutableStateFlow<Set<Format>>(emptySet())
    override val activeFormats: StateFlow<Set<Format>> = _activeFormats.asStateFlow()
    private val _canUndo = MutableStateFlow(false)
    override val canUndo: StateFlow<Boolean> = _canUndo.asStateFlow()
    private val _canRedo = MutableStateFlow(false)
    override val canRedo: StateFlow<Boolean> = _canRedo.asStateFlow()

    var onEdit: (() -> Unit)? = null

    private var cachedMarkdown: Pair<List<Block>, String>? = null

    private data class Snapshot(val blocks: List<Block>, val caret: Caret?)

    // --- Loading and saving ---

    override fun load(markdown: String) {
        base = parser.parse(markdown)
        _blocks.value = base.blocks.ifEmpty { listOf(newParagraph()) }
        history.clear()
        caret = null
        pending = null
        _focusRequest.value = null
        cachedMarkdown = null
        _isDirty.value = false
        refreshFlags()
    }

    override fun toMarkdown(): String {
        val blocks = _blocks.value
        cachedMarkdown?.let { (cachedBlocks, markdown) -> if (cachedBlocks === blocks) return markdown }
        val markdown = MarkdownSerializer.serialize(blocks, base)
        cachedMarkdown = blocks to markdown
        return markdown
    }

    /** Attachment IDs referenced by the document, in order. */
    fun attachmentIds(): List<String> = _blocks.value.filterIsInstance<AttachmentBlock>().map { it.attachmentId }

    // --- Input from the view ---

    /** The selection changed without the text changing. */
    fun onSelection(key: Long, start: Int, end: Int) {
        val next = Caret(key, minOf(start, end), maxOf(start, end))
        if (next == caret) return
        caret = next
        pending = null
        refreshFlags()
    }

    /** The text of block [key] became [text], with the selection after the change. */
    fun onTextChange(key: Long, text: String, selectionStart: Int, selectionEnd: Int, composing: Boolean) {
        val index = indexOf(key)
        if (index < 0) return
        when (val block = _blocks.value[index]) {
            is TextBlock -> textChanged(index, block, text, selectionStart, selectionEnd, composing)
            is CodeBlock -> {
                caret = Caret(key, selectionStart, selectionEnd)
                if (text != block.code) commit(replaced(index, block.copy(code = text)), coalesce = true)
            }
            is RawBlock -> {
                caret = Caret(key, selectionStart, selectionEnd)
                if (text != block.markdown) commit(replaced(index, block.copy(markdown = text)), coalesce = true)
            }
            is AttachmentBlock, is DividerBlock -> Unit
        }
    }

    /** Backspace with the caret at the very start of block [key]. */
    fun onBackspaceAtStart(key: Long) {
        val index = indexOf(key)
        if (index < 0) return
        val blocks = _blocks.value
        when (val block = blocks[index]) {
            is TextBlock -> when {
                block.style is BlockStyle.ListItem && block.indent > 0 ->
                    commit(replaced(index, block.copy(indent = block.indent - 1)), focus = Caret(key, 0))
                block.style != BlockStyle.Paragraph ->
                    commit(replaced(index, block.copy(style = BlockStyle.Paragraph, indent = 0)), focus = Caret(key, 0))
                index > 0 -> mergeIntoPrevious(index, block)
            }
            is CodeBlock -> if (block.code.isEmpty()) {
                commit(replaced(index, TextBlock(key, block.origin)), focus = Caret(key, 0))
            } else {
                focusPrevious(key)
            }
            is RawBlock -> if (block.markdown.isEmpty()) {
                commit(replaced(index, TextBlock(key, block.origin)), focus = Caret(key, 0))
            } else {
                focusPrevious(key)
            }
            is AttachmentBlock, is DividerBlock -> Unit
        }
    }

    private fun mergeIntoPrevious(index: Int, block: TextBlock) {
        val blocks = _blocks.value
        when (val previous = blocks[index - 1]) {
            is TextBlock -> {
                val merged = previous.copy(text = previous.text + block.text)
                val next = blocks.toMutableList().apply {
                    set(index - 1, merged)
                    removeAt(index)
                }
                commit(next, focus = Caret(previous.key, previous.text.length))
            }
            is DividerBlock -> commit(blocks.toMutableList().apply { removeAt(index - 1) }, focus = Caret(block.key, 0))
            is CodeBlock, is RawBlock -> {
                val end = Caret(previous.key, editableLength(previous))
                if (block.text.length == 0) {
                    commit(blocks.toMutableList().apply { removeAt(index) }, focus = end)
                } else {
                    requestFocus(end)
                }
            }
            // A photo is only removed with its own button; an empty line after it can go.
            is AttachmentBlock -> if (block.text.length == 0) {
                val before = blocks.subList(0, index).indexOfLast { it.isEditable() }
                val target = blocks.getOrNull(before)
                commit(
                    blocks.toMutableList().apply { removeAt(index) },
                    focus = target?.let { Caret(it.key, editableLength(it)) },
                )
            }
        }
    }

    // --- Typing ---

    private fun textChanged(
        index: Int,
        block: TextBlock,
        text: String,
        selStart: Int,
        selEnd: Int,
        composing: Boolean,
    ) {
        val old = block.text
        if (text == old.text) {
            onSelection(block.key, selStart, selEnd)
            return
        }
        val prefix = old.text.commonPrefixWith(text).length
        val maxSuffix = minOf(old.length, text.length) - prefix
        val suffix = old.text.reversed().commonPrefixWith(text.reversed()).length.coerceAtMost(maxSuffix)
        val newEnd = text.length - suffix
        val inserted = text.substring(prefix, newEnd)

        if (!composing && inserted == "\n") {
            val withoutBreak = old.edit(text.removeRange(prefix, prefix + 1))
            caret = Caret(block.key, prefix)
            split(index, block.copy(text = applyPending(withoutBreak, prefix, prefix)), prefix)
            return
        }
        if (!composing && inserted.contains('\n')) {
            paste(index, block, prefix, old.length - suffix, inserted)
            return
        }

        val edited = block.copy(text = applyPending(old.edit(text), prefix, newEnd))
        caret = Caret(block.key, selStart, selEnd)
        val shortcut = if (composing) null else shortcut(edited, inserted, selStart.takeIf { selStart == selEnd })
        commit(replaced(index, edited), coalesce = true)
        if (shortcut != null) {
            // A step of its own, so undo turns "# " back into the characters typed.
            commit(replaced(index, shortcut.block), coalesce = false, focus = Caret(block.key, shortcut.caret))
            pending = shortcut.pending
            refreshFlags()
        }
    }

    /**
     * Text with line breaks pasted over `start until end` of [block]. The pasted text is read as Markdown, the
     * format entries are written in, and becomes as many blocks as it holds. The text around it keeps its
     * formatting, and the first block keeps [block]'s key so that focus stays put.
     */
    private fun paste(index: Int, block: TextBlock, start: Int, end: Int, pasted: String) {
        val before = MarkdownSerializer.regenerate(block.copy(text = block.text.substring(0, start)))
        val after = MarkdownSerializer.inline(block.text.substring(end, block.text.length))
        val parsed = MarkdownParser().parse(before + pasted.replace("\r\n", "\n") + after).blocks
        if (parsed.isEmpty()) {
            commit(replaced(index, block.copy(text = RichText.Empty)), focus = Caret(block.key, 0))
            return
        }
        val fresh = parsed.mapIndexed { i, b -> b.rekeyed(if (i == 0) block.key else parser.newKey()) }
        val last = fresh.last()
        val tail = block.text.length - end
        val at = (editableLength(last) - tail).coerceAtLeast(0)
        commit(replaced(index, *fresh.toTypedArray()), focus = if (last.isEditable()) Caret(last.key, at) else null)
    }

    private fun Block.rekeyed(key: Long): Block = when (this) {
        is TextBlock -> copy(key = key, origin = null)
        is CodeBlock -> copy(key = key, origin = null)
        is AttachmentBlock -> copy(key = key, origin = null)
        is DividerBlock -> copy(key = key, origin = null)
        is RawBlock -> copy(key = key, origin = null)
    }

    private fun applyPending(text: RichText, start: Int, end: Int): RichText {
        val styles = pending ?: return text
        if (end <= start) return text
        pending = null
        var result = text
        for (style in toggleable) {
            result = if (style in styles) result.add(style, start, end) else result.remove(style, start, end)
        }
        return result
    }

    /** Enter at [at] in [block], whose text already has the line break removed. */
    private fun split(index: Int, block: TextBlock, at: Int) {
        val text = block.text
        val style = block.style
        if (style is BlockStyle.ListItem && text.length == 0) {
            // Enter on an empty item steps out one level, and out of the list at the top.
            val next = if (block.indent > 0) {
                block.copy(indent = block.indent - 1)
            } else {
                block.copy(style = BlockStyle.Paragraph, indent = 0)
            }
            commit(replaced(index, next), focus = Caret(block.key, 0))
            return
        }
        if (style == BlockStyle.Paragraph && at == text.length && text.spans.isEmpty()) {
            fence.matchEntire(text.text)?.let { match ->
                val code = CodeBlock(block.key, block.origin, match.groupValues[1].ifBlank { null }, "")
                commit(replaced(index, code), focus = Caret(block.key, 0))
                return
            }
            if (divider.matches(text.text)) {
                val after = newParagraph()
                commit(replaced(index, DividerBlock(block.key, block.origin), after), focus = Caret(after.key, 0))
                return
            }
        }
        val continued: BlockStyle = when (style) {
            is BlockStyle.Heading -> BlockStyle.Paragraph
            is BlockStyle.Check -> style.copy(checked = false, number = style.number?.plus(1))
            is BlockStyle.Numbered -> style.copy(number = style.number + 1)
            else -> style
        }
        val indent = if (continued is BlockStyle.ListItem) block.indent else 0
        if (at == 0 && text.length > 0) {
            // Enter at the start opens a line above and leaves this block, and its original source, alone.
            val aboveStyle = if (style is BlockStyle.Heading) BlockStyle.Paragraph else continued
            val above = TextBlock(parser.newKey(), style = aboveStyle, indent = indent)
            val next = _blocks.value.toMutableList().apply { add(index, above) }
            commit(next, focus = Caret(block.key, 0))
            return
        }
        val left = block.copy(text = text.substring(0, at))
        val right =
            TextBlock(parser.newKey(), style = continued, text = text.substring(at, text.length), indent = indent)
        commit(replaced(index, left, right), focus = Caret(right.key, 0))
    }

    private class Shortcut(val block: TextBlock, val caret: Int, val pending: Set<InlineStyle>? = null)

    /** Markdown typed as a shortcut: `# ` and friends at the start of a block, `**bold**` as it closes. */
    private fun shortcut(block: TextBlock, inserted: String, cursor: Int?): Shortcut? {
        if (inserted.length != 1 || cursor == null || cursor == 0) return null
        val text = block.text.text
        if (text[cursor - 1] != inserted[0]) return null
        return when (inserted[0]) {
            ' ' -> blockShortcut(block, cursor)
            '*', '~', '`' -> inlineShortcut(block, cursor)
            else -> null
        }
    }

    private fun blockShortcut(block: TextBlock, cursor: Int): Shortcut? {
        val lead = block.text.text.substring(0, cursor)
        if (block.text.spans.any { it.start < cursor }) return null
        val paragraph = block.style == BlockStyle.Paragraph
        val style: BlockStyle = when {
            paragraph && headingShortcut.matches(lead) -> BlockStyle.Heading(lead.length - 1)
            paragraph && lead.length == 2 && lead[0] in "-*+" -> BlockStyle.Bullet(lead[0])
            paragraph && numberedShortcut.matches(lead) ->
                BlockStyle.Numbered(lead.dropLast(2).toIntOrNull() ?: return null, lead[lead.length - 2])
            paragraph && lead == "> " -> BlockStyle.Quote
            (paragraph || block.style is BlockStyle.Bullet) && checkShortcut.matches(lead) -> {
                val marker = (block.style as? BlockStyle.Bullet)?.marker ?: '-'
                BlockStyle.Check(checked = lead.contains('x', ignoreCase = true), marker = marker)
            }
            else -> return null
        }
        val indent = if (style is BlockStyle.ListItem) block.indent else 0
        return Shortcut(
            block.copy(style = style, text = block.text.substring(cursor, block.text.length), indent = indent),
            0,
        )
    }

    private fun inlineShortcut(block: TextBlock, cursor: Int): Shortcut? {
        val text = block.text
        val before = text.text.substring(0, cursor)
        for ((pattern, style, width) in inlineShortcuts) {
            val match = pattern.find(before) ?: continue
            val start = match.range.first
            // Never reach into code, raw source or a link.
            val overlapsProtected = text.spans.any { span ->
                val protected = span.style.isAtomic || span.style is InlineStyle.Link
                protected && span.start < cursor && span.end > start
            }
            if (overlapsProtected) return null
            var result = text.substring(0, cursor - width) + text.substring(cursor, text.length)
            result = result.substring(0, start) + result.substring(start + width, result.length)
            val end = cursor - 2 * width
            result = result.add(style, start, end)
            val continuing = result.stylesAt(end, end).filterTo(mutableSetOf()) { it in toggleable } - style
            return Shortcut(block.copy(text = result), end, pending = continuing)
        }
        return null
    }

    // --- Formatting ---

    override fun toggle(format: Format) {
        val caret = caret ?: return
        val index = indexOf(caret.key)
        if (index < 0) return
        val block = _blocks.value[index]
        val inline = inlineStyleOf(format)
        if (inline != null) {
            if (block !is TextBlock) return
            if (caret.collapsed) {
                val current = pending
                    ?: block.text.stylesAt(caret.start, caret.start).filterTo(mutableSetOf()) { it in toggleable }
                pending = if (inline in current) current - inline else current + inline
                refreshFlags()
            } else {
                commit(replaced(index, block.copy(text = block.text.toggle(inline, caret.start, caret.end))))
            }
            return
        }
        val next: Block = when (format) {
            Format.CodeBlock -> when (block) {
                is TextBlock -> CodeBlock(block.key, block.origin, code = block.text.text)
                is CodeBlock -> TextBlock(block.key, block.origin, text = RichText(block.code))
                else -> return
            }
            else -> {
                if (block !is TextBlock) return
                val style = blockStyleFor(format, block, index) ?: return
                block.copy(style = style, indent = if (style is BlockStyle.ListItem) block.indent else 0)
            }
        }
        commit(replaced(index, next))
    }

    private fun blockStyleFor(format: Format, block: TextBlock, index: Int): BlockStyle? {
        val current = block.style
        return when (format) {
            is Format.Heading -> if (current == BlockStyle.Heading(format.level)) {
                BlockStyle.Paragraph
            } else {
                BlockStyle.Heading(
                    format.level,
                )
            }
            Format.Bullet -> if (current is BlockStyle.Bullet) BlockStyle.Paragraph else BlockStyle.Bullet()
            Format.Check -> if (current is BlockStyle.Check) BlockStyle.Paragraph else BlockStyle.Check()
            Format.Quote -> if (current == BlockStyle.Quote) BlockStyle.Paragraph else BlockStyle.Quote
            Format.Numbered -> if (current is BlockStyle.Numbered) {
                BlockStyle.Paragraph
            } else {
                // Continue the numbering of a numbered item just above at the same depth.
                val above = _blocks.value.getOrNull(index - 1) as? TextBlock
                val number = (above?.style as? BlockStyle.Numbered)?.takeIf { above.indent == block.indent }?.number
                BlockStyle.Numbered((number ?: 0) + 1)
            }
            else -> null
        }
    }

    /** Makes the selection a link to [url], or removes links from it when [url] is null. */
    fun setLink(url: String?) {
        val caret = caret ?: return
        val index = indexOf(caret.key)
        val block = _blocks.value.getOrNull(index) as? TextBlock ?: return
        val text = block.text
        val (start, end) = if (caret.collapsed) {
            // A caret inside a link edits that whole link.
            val link = text.linkAround(caret.start, caret.start)
            if (link == null && url != null) {
                insertLinkText(index, block, caret.start, url)
                return
            }
            (link?.start ?: return) to link.end
        } else {
            caret.start to caret.end
        }
        val next = if (url.isNullOrBlank()) {
            text.remove(InlineStyle.Link(""), start, end, matchKind = true)
        } else {
            text.add(InlineStyle.Link(url.trim()), start, end)
        }
        commit(replaced(index, block.copy(text = next)))
    }

    private fun insertLinkText(index: Int, block: TextBlock, at: Int, url: String) {
        val label = url.trim()
        val inserted = RichText(label, listOf(Span(0, label.length, InlineStyle.Link(label))))
        val text = block.text.substring(0, at) + inserted + block.text.substring(at, block.text.length)
        commit(replaced(index, block.copy(text = text)), focus = Caret(block.key, at + label.length))
    }

    /** The link destination at the caret, for prefilling the link dialog. */
    fun linkAtCaret(): String? {
        val caret = caret ?: return null
        val block = _blocks.value.getOrNull(indexOf(caret.key)) as? TextBlock ?: return null
        return block.text.spans.firstOrNull {
            it.style is InlineStyle.Link && it.start <= caret.start && caret.end <= it.end
        }?.let { (it.style as InlineStyle.Link).destination }
    }

    /** Moves the focused list item one level in ([delta] 1) or out (-1). */
    fun indent(delta: Int) {
        val caret = caret ?: return
        val index = indexOf(caret.key)
        val block = _blocks.value.getOrNull(index) as? TextBlock ?: return
        if (block.style !is BlockStyle.ListItem) return
        val above = _blocks.value.getOrNull(index - 1) as? TextBlock
        val max = if (above?.style is BlockStyle.ListItem) above.indent + 1 else 0
        val indent = (block.indent + delta).coerceIn(0, max)
        if (indent != block.indent) commit(replaced(index, block.copy(indent = indent)))
    }

    fun setChecked(key: Long, checked: Boolean) {
        val index = indexOf(key)
        val block = _blocks.value.getOrNull(index) as? TextBlock ?: return
        val style = block.style as? BlockStyle.Check ?: return
        if (style.checked != checked) commit(replaced(index, block.copy(style = style.copy(checked = checked))))
    }

    /** Inserts a divider after the focused block, with a paragraph after it to keep writing in. */
    fun insertDivider() {
        val index = caret?.let { indexOf(it.key) }?.takeIf { it >= 0 } ?: _blocks.value.lastIndex
        val after = newParagraph()
        val next = _blocks.value.toMutableList().apply {
            addAll(
                index + 1,
                listOf(DividerBlock(parser.newKey()), after),
            )
        }
        commit(next, focus = Caret(after.key, 0))
    }

    // --- Attachments ---

    override fun insertAttachment(attachmentId: String) = insertAttachments(listOf(attachmentId))

    /** Inserts attachments at the caret, splitting the paragraph there, or at the end with no caret. */
    fun insertAttachments(attachmentIds: List<String>) {
        if (attachmentIds.isEmpty()) return
        val blocks = _blocks.value.toMutableList()
        val caret = caret
        val index = caret?.let { indexOf(it.key) } ?: -1
        val insertAt = when (val block = blocks.getOrNull(index)) {
            is TextBlock -> {
                val at = caret!!.start.coerceIn(0, block.text.length)
                when {
                    block.text.length == 0 && block.style == BlockStyle.Paragraph -> index.also {
                        blocks.removeAt(
                            index,
                        )
                    }
                    at == 0 -> index
                    at >= block.text.length -> index + 1
                    else -> {
                        blocks[index] = block.copy(text = block.text.substring(0, at))
                        val rest =
                            TextBlock(
                                parser.newKey(),
                                style = block.style,
                                text = block.text.substring(at, block.text.length),
                                indent = block.indent,
                            )
                        blocks.add(index + 1, rest)
                        index + 1
                    }
                }
            }
            // No caret: at the end, replacing an empty last line rather than leaving it stranded above.
            null -> {
                val last = blocks.lastOrNull() as? TextBlock
                if (last != null && last.text.length == 0 && last.style == BlockStyle.Paragraph) {
                    blocks.removeAt(blocks.lastIndex)
                }
                blocks.size
            }
            else -> index + 1
        }
        blocks.addAll(insertAt, attachmentIds.map { AttachmentBlock(parser.newKey(), attachmentId = it) })
        val afterIndex = insertAt + attachmentIds.size
        val after = blocks.getOrNull(afterIndex) as? TextBlock ?: newParagraph().also { blocks.add(afterIndex, it) }
        commit(blocks, focus = Caret(after.key, 0))
    }

    fun removeBlock(key: Long) {
        val index = indexOf(key)
        if (index < 0) return
        val next = _blocks.value.toMutableList().apply { removeAt(index) }
        commit(next.ifEmpty { listOf(newParagraph()) })
    }

    /** Moves block [key] up ([delta] -1) or down (1) past its neighbour. */
    fun moveBlock(key: Long, delta: Int) {
        val index = indexOf(key)
        val target = index + delta
        if (index < 0 || target !in _blocks.value.indices) return
        val next = _blocks.value.toMutableList().apply { add(target, removeAt(index)) }
        commit(next)
    }

    // --- Focus ---

    fun consumeFocusRequest(id: Long) {
        if (_focusRequest.value?.id == id) _focusRequest.value = null
    }

    /** Puts the caret at the end of the document, adding a paragraph if the last block cannot hold one. */
    fun focusEnd() {
        val last = _blocks.value.lastOrNull()
        if (last != null && last.isEditable()) {
            requestFocus(Caret(last.key, editableLength(last)))
        } else {
            val paragraph = newParagraph()
            commit(_blocks.value + paragraph, focus = Caret(paragraph.key, 0))
        }
    }

    /** Moves to the end of the previous editable block. Returns false at the top. */
    fun focusPrevious(key: Long): Boolean {
        val index = indexOf(key)
        val previous = _blocks.value.subList(0, index.coerceAtLeast(0)).lastOrNull { it.isEditable() } ?: return false
        requestFocus(Caret(previous.key, editableLength(previous)))
        return true
    }

    /** Moves to the start of the next editable block. Returns false at the bottom. */
    fun focusNext(key: Long): Boolean {
        val index = indexOf(key)
        if (index < 0) return false
        val next = _blocks.value.drop(index + 1).firstOrNull { it.isEditable() } ?: return false
        requestFocus(Caret(next.key, 0))
        return true
    }

    fun focus(key: Long, at: Int? = null) {
        val block = _blocks.value.getOrNull(indexOf(key)) ?: return
        requestFocus(Caret(key, at ?: editableLength(block)))
    }

    private fun requestFocus(target: Caret) {
        caret = target
        pending = null
        _focusRequest.value = FocusRequest(++focusIds, target)
        refreshFlags()
    }

    // --- Undo ---

    override fun undo() {
        val snapshot = history.undo(Snapshot(_blocks.value, caret)) ?: return
        restore(snapshot)
    }

    override fun redo() {
        val snapshot = history.redo(Snapshot(_blocks.value, caret)) ?: return
        restore(snapshot)
    }

    private fun restore(snapshot: Snapshot) {
        _blocks.value = snapshot.blocks
        pending = null
        val target = snapshot.caret?.takeIf { indexOf(it.key) >= 0 }
        if (target != null) requestFocus(target) else caret = null
        contentChanged()
    }

    // --- Internals ---

    private fun commit(blocks: List<Block>, coalesce: Boolean = false, focus: Caret? = null) {
        val old = _blocks.value
        if (blocks != old) {
            history.record(Snapshot(old, caret), now(), coalesce)
            _blocks.value = blocks
        }
        if (focus != null) requestFocus(focus)
        if (blocks != old) contentChanged() else refreshFlags()
    }

    private fun contentChanged() {
        _isDirty.value = toMarkdown() != base.text
        refreshFlags()
        onEdit?.invoke()
    }

    private fun refreshFlags() {
        _canUndo.value = history.canUndo
        _canRedo.value = history.canRedo
        _activeFormats.value = computeActiveFormats()
    }

    private fun computeActiveFormats(): Set<Format> {
        val caret = caret ?: return emptySet()
        val block = _blocks.value.getOrNull(indexOf(caret.key)) ?: return emptySet()
        val formats = mutableSetOf<Format>()
        when (block) {
            is TextBlock -> {
                val styles = if (caret.collapsed) {
                    pending ?: block.text.stylesAt(caret.start, caret.start)
                } else {
                    block.text.stylesAt(caret.start, caret.end)
                }
                styles.mapNotNullTo(formats) { formatOf(it) }
                if (block.text.spans.any {
                        it.style is InlineStyle.Link && it.start <= caret.start && caret.end <= it.end && !it.isEmpty
                    }
                ) {
                    formats += Format.Link
                }
                when (val style = block.style) {
                    is BlockStyle.Heading -> formats += Format.Heading(style.level)
                    is BlockStyle.Bullet -> formats += Format.Bullet
                    is BlockStyle.Numbered -> formats += Format.Numbered
                    is BlockStyle.Check -> formats += Format.Check
                    BlockStyle.Quote -> formats += Format.Quote
                    BlockStyle.Paragraph -> Unit
                }
            }
            is CodeBlock -> formats += Format.CodeBlock
            else -> Unit
        }
        return formats
    }

    private fun indexOf(key: Long) = _blocks.value.indexOfFirst { it.key == key }

    private fun replaced(index: Int, vararg with: Block): List<Block> = _blocks.value.toMutableList().apply {
        removeAt(index)
        addAll(index, with.toList())
    }

    private fun newParagraph() = TextBlock(parser.newKey())

    private fun Block.isEditable() = this is TextBlock || this is CodeBlock || this is RawBlock

    private fun editableLength(block: Block) = when (block) {
        is TextBlock -> block.text.length
        is CodeBlock -> block.code.length
        is RawBlock -> block.markdown.length
        else -> 0
    }

    private companion object {
        val toggleable = listOf(InlineStyle.Bold, InlineStyle.Italic, InlineStyle.Strikethrough, InlineStyle.Code)

        fun inlineStyleOf(format: Format): InlineStyle? = when (format) {
            Format.Bold -> InlineStyle.Bold
            Format.Italic -> InlineStyle.Italic
            Format.Strikethrough -> InlineStyle.Strikethrough
            Format.Code -> InlineStyle.Code
            else -> null
        }

        fun formatOf(style: InlineStyle): Format? = when (style) {
            InlineStyle.Bold -> Format.Bold
            InlineStyle.Italic -> Format.Italic
            InlineStyle.Strikethrough -> Format.Strikethrough
            InlineStyle.Code -> Format.Code
            else -> null
        }

        val headingShortcut = Regex("""#{1,6} """)
        val numberedShortcut = Regex("""\d{1,9}[.)] """)
        val checkShortcut = Regex("""(- )?\[[ xX]?] """)
        val fence = Regex("""```([^`\s]*)""")
        val divider = Regex("""---+|\*\*\*+|___+""")

        /** Closing a delimiter pair turns its content into that style. Content may not contain the delimiter. */
        val inlineShortcuts = listOf(
            Triple(Regex("""(?<![*\\])\*\*(?=[^*\s])[^*]*?(?<=[^*\s])\*\*$"""), InlineStyle.Bold, 2),
            Triple(Regex("""(?<![~\\])~~(?=[^~\s])[^~]*?(?<=[^~\s])~~$"""), InlineStyle.Strikethrough, 2),
            Triple(Regex("""(?<![*\\\w])\*(?=[^*\s])[^*]*?(?<=[^*\s])\*$"""), InlineStyle.Italic, 1),
            Triple(Regex("""(?<![`\\])`[^`]+`$"""), InlineStyle.Code, 1),
        )
    }
}
