package com.yantja.app.core.markdown

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MarkdownParserTest {
    private fun parse(markdown: String) = MarkdownParser().parse(markdown).blocks

    private fun describe(block: Block): String = when (block) {
        is TextBlock -> when (val s = block.style) {
            BlockStyle.Paragraph -> "p"
            is BlockStyle.Heading -> "h${s.level}"
            BlockStyle.Quote -> "quote"
            is BlockStyle.Bullet -> "bullet${block.indent}"
            is BlockStyle.Check -> "check${block.indent}${if (s.checked) "x" else ""}"
            is BlockStyle.Numbered -> "num${block.indent}:${s.number}"
        }
        is CodeBlock -> "code"
        is AttachmentBlock -> "att"
        is DividerBlock -> "hr"
        is RawBlock -> "raw"
    }

    @Test
    fun blockKinds() {
        val markdown = """
            # Title

            Para **bold** *it*.

            > quote

            - a
              - b
            1. one
            - [x] done

            ```kotlin
            code
            ```

            ---

            ![](yantja://attachment/0F3C2A9E5B7D4E1A9C8B7A6D5E4F3A2B)

            | a | b |
            |---|---|
            | 1 | 2 |
        """.trimIndent()
        assertEquals(
            listOf("h1", "p", "quote", "bullet0", "bullet1", "num0:1", "check0x", "code", "hr", "att", "raw"),
            parse(markdown).map(::describe),
        )
    }

    @Test
    fun inlineSpans() {
        val block = parse("A **bold** *it* ~~s~~ `c` [l](https://x.org).").single() as TextBlock
        assertEquals("A bold it s c l.", block.text.text)
        assertEquals(
            listOf(
                Span(2, 6, InlineStyle.Bold),
                Span(7, 9, InlineStyle.Italic),
                Span(10, 11, InlineStyle.Strikethrough),
                Span(12, 13, InlineStyle.Code),
                Span(14, 15, InlineStyle.Link("https://x.org")),
            ),
            block.text.spans,
        )
    }

    @Test
    fun consecutiveAttachmentLines_becomeSeparateBlocks() {
        val blocks = parse(
            "![a](yantja://attachment/0F3C2A9E5B7D4E1A9C8B7A6D5E4F3A2B)\n" +
                "![b](yantja://attachment/1A2B3C4D5E6F708192A3B4C5D6E7F801)",
        )
        assertEquals(listOf("a", "b"), blocks.map { (it as AttachmentBlock).caption })
        assertEquals("\n", blocks[1].origin!!.gapBefore)
    }

    @Test
    fun attachmentWithTextOnItsLine_staysText() {
        val block = parse("![](yantja://attachment/0F3C2A9E5B7D4E1A9C8B7A6D5E4F3A2B) and words").single()
        assertTrue(block is TextBlock)
    }

    @Test
    fun multiParagraphListItem_makesTheWholeListRaw() {
        assertEquals(listOf("raw"), parse("- a\n- b\n\n  more of b").map(::describe))
    }

    @Test
    fun fixturesAreMostlyStructured() {
        // Guards the round-trip suite against passing because everything fell back to raw blocks.
        val kinds = listOf("emphasis.md", "lists-nested.md", "checklists.md", "dayone-style.md").flatMap { name ->
            parse(javaClass.getResource("/markdown/$name")!!.readText()).map(::describe)
        }
        assertEquals(0, kinds.count { it == "raw" })
    }
}
