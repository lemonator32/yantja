package com.yantja.app.feature.editor

import com.yantja.app.core.markdown.AttachmentBlock
import com.yantja.app.core.markdown.BlockStyle
import com.yantja.app.core.markdown.CodeBlock
import com.yantja.app.core.markdown.DividerBlock
import com.yantja.app.core.markdown.InlineStyle
import com.yantja.app.core.markdown.TextBlock
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BlockEditorTest {
    private var clock = 0L
    private val editor = BlockEditor(now = { clock })
    private var edits = 0

    init {
        editor.onEdit = { edits++ }
    }

    private fun text(index: Int) = editor.blocks.value[index] as TextBlock

    /** Simulates typing [typed] at the end of block [index], one character at a time, as an IME commits it. */
    private fun type(index: Int, typed: String) {
        for (c in typed) {
            val block = editor.blocks.value[index]
            val current = when (block) {
                is TextBlock -> block.text.text
                is CodeBlock -> block.code
                else -> error("not editable")
            }
            val next = current + c
            editor.onTextChange(block.key, next, next.length, next.length, composing = false)
            clock += 100
        }
    }

    private fun typeAt(index: Int, at: Int, typed: String) {
        val block = text(index)
        val next = block.text.text.substring(0, at) + typed + block.text.text.substring(at)
        editor.onTextChange(block.key, next, at + typed.length, at + typed.length, composing = false)
    }

    @Test
    fun loadingAndSerializingWithoutEdits_changesNothing_andNeverFiresOnEdit() {
        val markdown = "* one\n*  two\n\nSome _text_ here  \n"
        editor.load(markdown)
        assertEquals(markdown, editor.toMarkdown())
        assertFalse(editor.isDirty.value)
        assertEquals(0, edits)
    }

    @Test
    fun editingOneParagraph_keepsTheOthersVerbatim() {
        editor.load("First  *para*.\n\nSecond.\n\n__Third__\n")
        type(1, " More")
        assertEquals("First  *para*.\n\nSecond. More\n\n__Third__\n", editor.toMarkdown())
        assertTrue(editor.isDirty.value)
    }

    @Test
    fun enter_splitsAParagraph_atTheCaret() {
        editor.load("Hello world")
        typeAt(0, 5, "\n")
        assertEquals(listOf("Hello", " world"), editor.blocks.value.map { (it as TextBlock).text.text })
        assertEquals(editor.blocks.value[1].key, editor.focusRequest.value!!.caret.key)
    }

    @Test
    fun enter_inAListItem_continuesTheList_andOnAnEmptyItem_endsIt() {
        editor.load("- eggs")
        type(0, "\n")
        assertEquals(BlockStyle.Bullet('-'), text(1).style)
        type(1, "\n")
        assertEquals(2, editor.blocks.value.size)
        assertEquals(BlockStyle.Paragraph, text(1).style)
        assertEquals("- eggs\n\n", editor.toMarkdown())
    }

    @Test
    fun enter_inANumberedItem_countsOn_andInACheckItem_startsUnchecked() {
        editor.load("3. three\n\n- [x] done")
        type(0, "\n")
        assertEquals(BlockStyle.Numbered(4, '.'), text(1).style)
        type(2, "\n")
        assertEquals(BlockStyle.Check(checked = false, marker = '-'), text(3).style)
    }

    @Test
    fun enter_atTheStartOfABlock_opensALineAbove_andLeavesItsSourceAlone() {
        editor.load("_kept_ exactly")
        typeAt(0, 0, "\n")
        assertEquals("", text(0).text.text)
        assertEquals("\n\n_kept_ exactly", editor.toMarkdown())
    }

    @Test
    fun backspaceAtStart_mergesIntoThePreviousParagraph() {
        editor.load("One\n\nTwo")
        editor.onBackspaceAtStart(editor.blocks.value[1].key)
        assertEquals("OneTwo", text(0).text.text)
        assertEquals(1, editor.blocks.value.size)
        assertEquals(Caret(text(0).key, 3), editor.focusRequest.value!!.caret)
    }

    @Test
    fun backspaceAtStart_ofANestedItem_outdents_thenClearsTheStyle_thenMerges() {
        editor.load("- a\n  - b")
        val key = editor.blocks.value[1].key
        editor.onBackspaceAtStart(key)
        assertEquals(0, text(1).indent)
        editor.onBackspaceAtStart(key)
        assertEquals(BlockStyle.Paragraph, text(1).style)
        editor.onBackspaceAtStart(key)
        assertEquals("ab", text(0).text.text)
    }

    @Test
    fun backspaceAtStart_afterADivider_removesTheDivider() {
        editor.load("a\n\n---\n\nb")
        editor.onBackspaceAtStart(editor.blocks.value[2].key)
        assertEquals(listOf("a", "b"), editor.blocks.value.map { (it as TextBlock).text.text })
    }

    @Test
    fun blockShortcuts_turnTypedMarkdownIntoStyles() {
        val cases = mapOf(
            "# " to BlockStyle.Heading(1),
            "### " to BlockStyle.Heading(3),
            "- " to BlockStyle.Bullet('-'),
            "* " to BlockStyle.Bullet('*'),
            "1. " to BlockStyle.Numbered(1, '.'),
            "[] " to BlockStyle.Check(false),
            "[x] " to BlockStyle.Check(true),
            "> " to BlockStyle.Quote,
        )
        for ((typed, style) in cases) {
            editor.load("")
            type(0, typed)
            assertEquals(typed, style, text(0).style)
            assertEquals(typed, "", text(0).text.text)
        }
    }

    @Test
    fun blockShortcut_canBeUndone_backToTheTypedCharacters() {
        editor.load("")
        type(0, "# ")
        editor.undo()
        assertEquals(BlockStyle.Paragraph, text(0).style)
        assertEquals("# ", text(0).text.text)
    }

    @Test
    fun fenceAndDivider_onEnter() {
        editor.load("")
        type(0, "```kotlin\n")
        assertEquals(CodeBlock::class, editor.blocks.value[0]::class)
        assertEquals("kotlin", (editor.blocks.value[0] as CodeBlock).language)

        editor.load("")
        type(0, "---\n")
        assertTrue(editor.blocks.value[0] is DividerBlock)
        assertTrue(editor.blocks.value[1] is TextBlock)
    }

    @Test
    fun inlineShortcuts_formatAsTheClosingMarkerIsTyped() {
        editor.load("")
        type(0, "a **bold** and *it* and ~~gone~~ and `x`")
        val block = text(0)
        assertEquals("a bold and it and gone and x", block.text.text)
        assertEquals(setOf(InlineStyle.Bold), block.text.stylesAt(2, 6))
        assertEquals(setOf(InlineStyle.Italic), block.text.stylesAt(11, 13))
        assertEquals(setOf(InlineStyle.Strikethrough), block.text.stylesAt(18, 22))
        assertEquals(setOf(InlineStyle.Code), block.text.stylesAt(27, 28))
        // Text typed after a shortcut is not formatted.
        assertEquals(emptySet<InlineStyle>(), block.text.stylesAt(6, 10))
        assertEquals("a **bold** and *it* and ~~gone~~ and `x`", editor.toMarkdown())
    }

    @Test
    fun inlineShortcuts_leaveArithmeticAndSnakeCaseAlone() {
        editor.load("")
        type(0, "2 * 3 * 4 and snake*case*")
        assertEquals("2 * 3 * 4 and snake*case*", text(0).text.text)
        assertTrue(text(0).text.spans.isEmpty())
    }

    @Test
    fun toggleBold_overASelection_andAtACollapsedCaret() {
        editor.load("hello world")
        val key = text(0).key
        editor.onSelection(key, 0, 5)
        editor.toggle(Format.Bold)
        assertEquals("**hello** world", editor.toMarkdown())
        assertTrue(Format.Bold in editor.activeFormats.value)

        editor.onSelection(key, 11, 11)
        editor.toggle(Format.Italic)
        assertTrue(Format.Italic in editor.activeFormats.value)
        type(0, "!")
        assertEquals("**hello** world*!*", editor.toMarkdown())
    }

    @Test
    fun toggleHeadingAndList_onTheFocusedBlock() {
        editor.load("Title")
        val key = text(0).key
        editor.onSelection(key, 0, 0)
        editor.toggle(Format.Heading(1))
        assertEquals("# Title", editor.toMarkdown())
        editor.toggle(Format.Heading(1))
        assertEquals("Title", editor.toMarkdown())
        editor.toggle(Format.Check)
        assertEquals("- [ ] Title", editor.toMarkdown())
    }

    @Test
    fun setChecked_ticksAnItem_andOnlyThatLineChanges() {
        editor.load("* [ ] eggs\n* [ ] milk")
        editor.setChecked(editor.blocks.value[1].key, true)
        assertEquals("* [ ] eggs\n* [x] milk", editor.toMarkdown())
        assertEquals(1, edits)
    }

    @Test
    fun indent_isLimitedToOneLevelBelowTheItemAbove() {
        editor.load("- a\n- b")
        val key = text(1).key
        editor.onSelection(key, 0, 0)
        editor.indent(1)
        editor.indent(1)
        assertEquals(1, text(1).indent)
        assertEquals("- a\n  - b", editor.toMarkdown())
    }

    @Test
    fun setLink_overASelection() {
        editor.load("see this")
        editor.onSelection(text(0).key, 4, 8)
        editor.setLink("https://example.com")
        assertEquals("see [this](https://example.com)", editor.toMarkdown())
        assertEquals("https://example.com", editor.linkAtCaret())
        editor.setLink(null)
        assertEquals("see this", editor.toMarkdown())
    }

    @Test
    fun insertAttachments_splitsAtTheCaret_andLeavesALineToTypeOn() {
        editor.load("before after")
        editor.onSelection(text(0).key, 7, 7)
        editor.insertAttachments(listOf("AAA", "BBB"))
        val kinds = editor.blocks.value.map { it::class.simpleName }
        assertEquals(listOf("TextBlock", "AttachmentBlock", "AttachmentBlock", "TextBlock"), kinds)
        assertEquals(listOf("AAA", "BBB"), editor.attachmentIds())
        assertEquals(
            "before \n\n![](yantja://attachment/AAA)\n\n![](yantja://attachment/BBB)\n\nafter",
            editor.toMarkdown(),
        )
    }

    @Test
    fun insertAttachment_intoAnEmptyDocument_addsAParagraphAfter() {
        editor.load("")
        editor.insertAttachment("AAA")
        assertTrue(editor.blocks.value[0] is AttachmentBlock)
        assertTrue(editor.blocks.value[1] is TextBlock)
        assertEquals(editor.blocks.value[1].key, editor.focusRequest.value!!.caret.key)
    }

    @Test
    fun moveAndRemoveBlocks() {
        editor.load("![](yantja://attachment/AAA)\n\ntext")
        val photo = editor.blocks.value[0].key
        editor.moveBlock(photo, 1)
        assertEquals("text\n\n![](yantja://attachment/AAA)", editor.toMarkdown())
        editor.removeBlock(photo)
        assertEquals("text", editor.toMarkdown())
    }

    @Test
    fun pastingSeveralLines_becomesBlocks_andKeepsTheTextAround() {
        editor.load("**start** end")
        val key = text(0).key
        // "A\n\nB" pasted over the word "end".
        editor.onTextChange(key, "start A\n\nB", 10, 10, composing = false)
        assertEquals("**start** A\n\nB", editor.toMarkdown())
        assertEquals(2, editor.blocks.value.size)
    }

    @Test
    fun pastingMarkdownIntoAnEmptyEntry() {
        editor.load("")
        val key = text(0).key
        editor.onTextChange(key, "# Hello\n\nFirst entry", 20, 20, composing = false)
        assertEquals(BlockStyle.Heading(1), text(0).style)
        assertEquals(key, text(0).key)
        assertEquals("# Hello\n\nFirst entry", editor.toMarkdown())
        assertEquals(Caret(text(1).key, 11), editor.focusRequest.value!!.caret)
    }

    @Test
    fun undoAndRedo_coalesceTypingBursts() {
        editor.load("")
        type(0, "abc")
        clock += 5_000
        type(0, "def")
        editor.undo()
        assertEquals("abc", text(0).text.text)
        editor.undo()
        assertEquals("", text(0).text.text)
        editor.redo()
        assertEquals("abc", text(0).text.text)
    }

    @Test
    fun composingText_isNotTurnedIntoShortcuts() {
        editor.load("")
        val key = text(0).key
        editor.onTextChange(key, "#", 1, 1, composing = true)
        editor.onTextChange(key, "# ", 2, 2, composing = true)
        assertEquals(BlockStyle.Paragraph, text(0).style)
    }

    @Test
    fun undoToTheLoadedState_isNotDirty() {
        editor.load("x")
        type(0, "y")
        editor.undo()
        assertFalse(editor.isDirty.value)
        assertEquals("x", editor.toMarkdown())
    }
}
