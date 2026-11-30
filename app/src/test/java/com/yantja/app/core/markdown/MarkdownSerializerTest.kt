package com.yantja.app.core.markdown

import org.junit.Assert.assertEquals
import org.junit.Test

class MarkdownSerializerTest {
    private fun paragraph(text: RichText) = MarkdownSerializer.regenerate(TextBlock(1, text = text))

    @Test
    fun overlappingSpans_nestProperly() {
        // Bold covers "bold both", italic "both italic": the italic run is split around the bold closer, and the
        // space after "both" moves outside the reopened italic.
        val text = RichText("bold both italic", listOf(Span(0, 9, InlineStyle.Bold), Span(5, 16, InlineStyle.Italic)))
        val markdown = paragraph(text)
        assertEquals("**bold *both*** *italic*", markdown)
        val reparsed = (MarkdownParser().parse(markdown).blocks.single() as TextBlock).text
        assertEquals(setOf(InlineStyle.Bold), reparsed.stylesAt(0, 4))
        assertEquals(setOf(InlineStyle.Bold, InlineStyle.Italic), reparsed.stylesAt(5, 9))
        assertEquals(setOf(InlineStyle.Italic), reparsed.stylesAt(10, 16))
    }

    @Test
    fun spanEdgesWithSpaces_areTrimmedOutsideTheDelimiters() {
        val text = RichText("a bold b", listOf(Span(1, 7, InlineStyle.Bold)))
        assertEquals("a **bold** b", paragraph(text))
    }

    @Test
    fun plainTextThatLooksLikeMarkdown_isEscaped() {
        val cases = listOf(
            "# not a heading",
            "- not a list",
            "2024. was a year",
            "*stars* and _underscores_ and `ticks`",
            "[brackets](not a link)",
            "<b>not html</b>",
            "&amp; stays literal",
            "a ~ tilde",
            "===",
        )
        for (case in cases) {
            val markdown = paragraph(RichText(case))
            val reparsed = MarkdownParser().parse(markdown).blocks.single() as TextBlock
            assertEquals(markdown, RichText(case), reparsed.text)
        }
    }

    @Test
    fun headingEndingInHashes_keepsThem() {
        val heading = TextBlock(1, style = BlockStyle.Heading(2), text = RichText("Learning C#"))
        val reparsed = MarkdownParser().parse(MarkdownSerializer.regenerate(heading)).blocks.single() as TextBlock
        assertEquals("Learning C#", reparsed.text.text)
    }

    @Test
    fun codeSpanContainingBackticks_usesALongerFence() {
        val text = RichText("use `x` here", listOf(Span(0, 12, InlineStyle.Code)))
        assertEquals("``use `x` here``", paragraph(text))
        val reparsed = MarkdownParser().parse(paragraph(text)).blocks.single() as TextBlock
        assertEquals(text, reparsed.text)
    }

    @Test
    fun newBlocks_areSeparatedByBlankLines_listItemsByNewlines() {
        val blocks = listOf(
            TextBlock(1, style = BlockStyle.Heading(1), text = RichText("Title")),
            TextBlock(2, text = RichText("Body")),
            TextBlock(3, style = BlockStyle.Bullet(), text = RichText("one")),
            TextBlock(4, style = BlockStyle.Bullet(), text = RichText("two"), indent = 1),
            TextBlock(5, style = BlockStyle.Check(true), text = RichText("done")),
            DividerBlock(6),
        )
        assertEquals("# Title\n\nBody\n\n- one\n  - two\n- [x] done\n\n---", MarkdownSerializer.serialize(blocks))
    }

    @Test
    fun editedBlock_usesTheDocumentsLineEndings() {
        val base = MarkdownParser().parse("one\r\n\r\ntwo")
        val edited = base.blocks.mapIndexed { i, b ->
            if (i == 1) (b as TextBlock).copy(text = RichText("two\nlines")) else b
        }
        assertEquals("one\r\n\r\ntwo\r\nlines", MarkdownSerializer.serialize(edited, base))
    }

    @Test
    fun deletingABlock_keepsTheNeighboursIntact() {
        val base = MarkdownParser().parse("* a\n* b\n* c")
        val output = MarkdownSerializer.serialize(base.blocks.filterIndexed { i, _ -> i != 1 }, base)
        assertEquals("* a\n* c", output)
    }

    @Test
    fun nestedItemAfterItsParentIsReformatted_staysNested() {
        // "1." becomes "10.": the child's three-space indent no longer reaches the parent's content column.
        val base = MarkdownParser().parse("1. parent\n   - child")
        val parent = base.blocks[0] as TextBlock
        val edited = listOf(parent.copy(style = BlockStyle.Numbered(10)), base.blocks[1])
        val output = MarkdownSerializer.serialize(edited, base)
        val reparsed = MarkdownParser().parse(output).blocks
        assertEquals(output, 1, (reparsed[1] as TextBlock).indent)
    }
}
