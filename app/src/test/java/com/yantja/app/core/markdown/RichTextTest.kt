package com.yantja.app.core.markdown

import org.junit.Assert.assertEquals
import org.junit.Test

class RichTextTest {
    private val bold = InlineStyle.Bold

    @Test
    fun typingAtTheEndOfASpan_extendsIt() {
        val text = RichText("ab", listOf(Span(0, 2, bold))).edit("abc")
        assertEquals(listOf(Span(0, 3, bold)), text.spans)
    }

    @Test
    fun typingAtTheEndOfALink_doesNotExtendIt() {
        val link = InlineStyle.Link("https://x.org")
        val text = RichText("ab", listOf(Span(0, 2, link))).edit("abc")
        assertEquals(listOf(Span(0, 2, link)), text.spans)
    }

    @Test
    fun typingBeforeASpan_shiftsIt() {
        val text = RichText("ab", listOf(Span(0, 2, bold))).edit("xab")
        assertEquals(listOf(Span(1, 3, bold)), text.spans)
    }

    @Test
    fun deletingInsideASpan_shrinksIt_andDeletingAllOfIt_dropsIt() {
        val text = RichText("abcd", listOf(Span(1, 3, bold)))
        assertEquals(listOf(Span(1, 2, bold)), text.edit("abd").spans)
        assertEquals(emptyList<Span>(), text.edit("ad").spans)
    }

    @Test
    fun replacingASelection_keepsTheSpan() {
        val text = RichText("hello world", listOf(Span(6, 11, bold))).edit("hello there")
        assertEquals(listOf(Span(6, 11, bold)), text.spans)
    }

    @Test
    fun toggle_addsThenRemoves_andSplitsAroundAPartialRemoval() {
        val plain = RichText("abcdef")
        val on = plain.toggle(bold, 1, 5)
        assertEquals(listOf(Span(1, 5, bold)), on.spans)
        assertEquals(plain, on.toggle(bold, 1, 5))
        assertEquals(listOf(Span(1, 2, bold), Span(4, 5, bold)), on.toggle(bold, 2, 4).spans)
    }

    @Test
    fun toggle_overAPartlyFormattedRange_formatsAllOfIt() {
        val text = RichText("abcdef", listOf(Span(0, 2, bold))).toggle(bold, 1, 4)
        assertEquals(listOf(Span(0, 4, bold)), text.spans)
    }

    @Test
    fun stylesAt_caretContinuesThePreviousCharacter() {
        val text = RichText("abcd", listOf(Span(0, 2, bold)))
        assertEquals(setOf(bold), text.stylesAt(2, 2))
        assertEquals(emptySet<InlineStyle>(), text.stylesAt(0, 0))
        assertEquals(emptySet<InlineStyle>(), text.stylesAt(1, 3))
    }

    @Test
    fun substringAndPlus_areInverse() {
        val text = RichText("abcdef", listOf(Span(1, 5, bold), Span(2, 3, InlineStyle.Italic)))
        assertEquals(text, text.substring(0, 3) + text.substring(3, 6))
    }
}
