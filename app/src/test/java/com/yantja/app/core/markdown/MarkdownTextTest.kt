package com.yantja.app.core.markdown

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MarkdownTextTest {
    @Test
    fun plainText_isUnchanged() {
        assertEquals("Just a sentence.", MarkdownText.preview("Just a sentence."))
    }

    @Test
    fun headingsAndParagraphs_joinOnOneLine() {
        assertEquals("A day out We went to the beach.", MarkdownText.preview("# A day out\n\nWe went to the beach."))
    }

    @Test
    fun inlineFormatting_isRemoved() {
        assertEquals(
            "Bold, italic, struck and code.",
            MarkdownText.preview("**Bold**, *italic*, ~~struck~~ and `code`."),
        )
    }

    @Test
    fun linksKeepTheirText_andImagesDisappear() {
        assertEquals(
            "See that day in Hahndorf .",
            MarkdownText.preview(
                "See [that day in Hahndorf](yantja://entry/8A7B6C5D4E3F2A1B0C9D8E7F6A5B4C3D) " +
                    "![](yantja://attachment/0F3C2A9E5B7D4E1A9C8B7A6D5E4F3A2B).",
            ),
        )
    }

    @Test
    fun listMarkersQuotesAndTaskBoxes_areRemoved() {
        assertEquals(
            "eggs milk done quoted",
            MarkdownText.preview("- eggs\n* milk\n- [x] done\n> quoted"),
        )
        assertEquals("first second", MarkdownText.preview("1. first\n2) second"))
    }

    @Test
    fun underscoresAndAsterisksInsideWords_survive() {
        assertEquals("snake_case and 2 * 3", MarkdownText.preview("snake_case and 2 * 3"))
    }

    @Test
    fun fencesAndThematicBreaks_areDropped() {
        assertEquals("before code after", MarkdownText.preview("before\n```kotlin\ncode\n```\n---\nafter"))
    }

    @Test
    fun longText_isTruncatedWithEllipsis() {
        val preview = MarkdownText.preview("word ".repeat(100))
        assertTrue(preview.endsWith("…"))
        assertTrue(preview.length <= MarkdownText.PREVIEW_LENGTH + 1)
    }

    @Test
    fun blankBody_givesEmptyPreview() {
        assertEquals("", MarkdownText.preview("  \n\n "))
    }
}
