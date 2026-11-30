package com.yantja.app.feature.importer.dayone

import org.commonmark.ext.autolink.AutolinkExtension
import org.commonmark.ext.gfm.strikethrough.StrikethroughExtension
import org.commonmark.ext.gfm.tables.TablesExtension
import org.commonmark.ext.task.list.items.TaskListItemsExtension
import org.commonmark.parser.Parser
import org.commonmark.renderer.html.HtmlRenderer
import org.junit.Assert.assertEquals
import org.junit.Test

class DayOneTextConverterTest {
    private fun unescape(text: String) = DayOneTextConverter.removeRedundantEscapes(text)

    // Media placeholders

    @Test
    fun photoPlaceholder_isRewritten() {
        val result = DayOneTextConverter.convert("![](dayone-moment://ABC123)", mapOf("ABC123" to "ABC123"))
        assertEquals("![](yantja://attachment/ABC123)", result.markdown)
        assertEquals(emptyList<String>(), result.unresolvedPlaceholders)
    }

    @Test
    fun everyKindOfPlaceholder_isRewritten() {
        val ids = mapOf("V1" to "V1", "A1" to "A1", "P1" to "P1")
        val text = "![](dayone-moment:/video/V1)\n\n![](dayone-moment:/audio/A1)\n\n" +
            "![](dayone-moment:/pdfAttachment/P1)"
        assertEquals(
            "![](yantja://attachment/V1)\n\n![](yantja://attachment/A1)\n\n![](yantja://attachment/P1)",
            DayOneTextConverter.convert(text, ids).markdown,
        )
    }

    @Test
    fun placeholderVariant_withUnknownPath_stillResolves() {
        val result = DayOneTextConverter.convert("![](dayone-moment:/sketch/x/ABC)", mapOf("abc" to "NEWID"))
        assertEquals("![](yantja://attachment/NEWID)", result.markdown)
    }

    @Test
    fun placeholderCaption_isKept() {
        val result = DayOneTextConverter.convert("![Market](dayone-moment://ABC)", mapOf("ABC" to "ABC"))
        assertEquals("![Market](yantja://attachment/ABC)", result.markdown)
    }

    @Test
    fun unknownPlaceholder_isLeftAlone_andReported() {
        val result = DayOneTextConverter.convert("Before ![](dayone-moment://NOPE) after", emptyMap())
        assertEquals("Before ![](dayone-moment://NOPE) after", result.markdown)
        assertEquals(listOf("NOPE"), result.unresolvedPlaceholders)
    }

    // Entry links

    @Test
    fun entryLinks_inBothForms_areRewritten() {
        val id = "8a7b6c5d4e3f2a1b0c9d8e7f6a5b4c3d"
        val text = "[then](dayone://view?entryId=$id) and [also](dayone2://view?entryId=${id.uppercase()})"
        assertEquals(
            "[then](yantja://entry/${id.uppercase()}) and [also](yantja://entry/${id.uppercase()})",
            DayOneTextConverter.convert(text, emptyMap()).markdown,
        )
    }

    @Test
    fun entryLink_withEscapedQuery_isRewritten() {
        val id = "8A7B6C5D4E3F2A1B0C9D8E7F6A5B4C3D"
        assertEquals(
            "[x](yantja://entry/$id)",
            DayOneTextConverter.convert("[x](dayone://view\\?entryId\\=$id)", emptyMap()).markdown,
        )
    }

    // Escapes: removed where they cannot matter

    @Test
    fun midLinePunctuation_isUnescaped() {
        assertEquals("At 10.30am - coffee!", unescape("At 10\\.30am \\- coffee\\!"))
    }

    @Test
    fun numberThenPeriod_atLineStart_keepsEscape() {
        // `10.` at the start of a line could be an ordered list marker; unsure, so the escape stays.
        assertEquals("10\\.30am - coffee!", unescape("10\\.30am \\- coffee\\!"))
    }

    @Test
    fun sentenceEndPeriod_isUnescaped() {
        assertEquals("Bought far too many apples.", unescape("Bought far too many apples\\."))
    }

    @Test
    fun parenthesesAndPlus_inProse_areUnescaped() {
        assertEquals("one (two) + three = four", unescape("one \\(two\\) \\+ three \\= four"))
    }

    @Test
    fun textWithoutBackslashes_isUnchanged() {
        val text = "# Title\n\nPlain *text* with [a link](https://example.com)."
        assertEquals(text, unescape(text))
    }

    // Escapes: kept where they matter

    @Test
    fun lineStart_markers_keepTheirEscapes() {
        for (text in listOf(
            "\\# not a heading",
            "\\- not a list",
            "\\+ not a list",
            "\\> not a quote",
            "1\\. not a list",
        )) {
            assertEquals(text, unescape(text))
        }
        // Only the first needs to stay: after it the line can no longer be a setext underline or a rule.
        assertEquals("\\===", unescape("\\=\\=\\="))
    }

    @Test
    fun markerAfterListMarker_keepsEscape() {
        assertEquals("1. \\- not nested", unescape("1. \\- not nested"))
    }

    @Test
    fun markerAfterIndentOrQuote_keepsEscape() {
        assertEquals("> \\- quoted dash", unescape("> \\- quoted dash"))
        assertEquals("   \\# indented", unescape("   \\# indented"))
    }

    @Test
    fun emphasisAndLinkCharacters_keepEscapes() {
        val text = "\\*not bold\\* \\_nor this\\_ \\[not a link\\] a\\|b \\~\\~x\\~\\~ \\`y\\`"
        assertEquals(text, unescape(text))
    }

    @Test
    fun bangBeforeBracket_keepsEscape() {
        assertEquals("Wow\\![not image]", unescape("Wow\\![not image]"))
    }

    @Test
    fun parentheses_onLineWithBrackets_keepEscapes() {
        assertEquals("\\[a\\]\\(b\\)", unescape("\\[a\\]\\(b\\)"))
        assertEquals("[a](b) and c\\)", unescape("[a](b) and c\\)"))
    }

    @Test
    fun periodThatCouldFormADomain_keepsEscape() {
        assertEquals("example\\.com", unescape("example\\.com"))
        assertEquals("version 1.2", unescape("version 1\\.2"))
    }

    @Test
    fun headingClosingHashes_keepEscape() {
        assertEquals("# C\\#", unescape("# C\\#"))
        // Not at the end, so not a closing sequence.
        assertEquals("# Title # more", unescape("# Title \\# more"))
    }

    @Test
    fun escapedBackslash_isKept_andDoesNotEscapeNext() {
        assertEquals("a \\\\* b", unescape("a \\\\* b"))
        assertEquals("path C:\\\\dir.", unescape("path C:\\\\dir\\."))
    }

    @Test
    fun trailingBackslash_hardBreak_isKept() {
        assertEquals("line one\\\nline two", unescape("line one\\\nline two"))
    }

    @Test
    fun codeAndHtml_lines_areLeftAlone() {
        val fenced = "```\nx \\. y\n```\nafter\\."
        assertEquals("```\nx \\. y\n```\nafter.", unescape(fenced))
        assertEquals("    indented \\.", unescape("    indented \\."))
        assertEquals("`code \\.` and \\.", unescape("`code \\.` and \\."))
        assertEquals("<b>x</b> \\.", unescape("<b>x</b> \\."))
    }

    @Test
    fun tildeFence_isRespected() {
        assertEquals("~~~~\n\\.\n~~~\n\\.\n~~~~\nok.", unescape("~~~~\n\\.\n~~~\n\\.\n~~~~\nok\\."))
    }

    @Test
    fun crlfLineEndings_arePreserved() {
        assertEquals("a.\r\nb!", unescape("a\\.\r\nb\\!"))
    }

    /**
     * The guarantee that matters: whatever the unescaper changes, the rendered entry is the same. Checked with the
     * parser and extensions the app uses, over a corpus of escape-heavy text.
     */
    @Test
    fun unescaping_neverChangesRenderedOutput() {
        val parser = Parser.builder().extensions(
            listOf(
                AutolinkExtension.create(),
                StrikethroughExtension.create(),
                TablesExtension.create(),
                TaskListItemsExtension.create(),
            ),
        ).build()
        val renderer = HtmlRenderer.builder().extensions(
            listOf(TablesExtension.create(), StrikethroughExtension.create()),
        ).build()
        fun html(text: String) = renderer.render(parser.parse(text))

        val punctuation = ".!-+()#>={}\$^,;?'\"%"
        val contexts = listOf("", "a", "1", " ", "# ", "- ", "1. ", "> ", "   ", "[x](y) ", "www", "x\n", "x\n\n")
        val corpus = buildList {
            for (c in punctuation) {
                for (before in contexts) {
                    for (after in listOf("", " ", "a", "1", "[b]", "(c)", "\\$c", "$c$c", ".com")) {
                        add("$before\\$c$after")
                        add("$before\\$c\\$c\\$c$after")
                    }
                }
            }
            add("10\\.30am \\- coffee\\! \\(with friends\\) \\+ cake \\= happy\\.")
            add("Title\n\\=\\=\\=")
            add("Title\n\\-\\-\\-")
            add("# Heading \\#")
            add("# Heading \\#\\#")
            add("- item \\- with dash\n- item two\\.")
            add("1\\. not a list\n2\\) neither")
            add("Visit example\\.com or www\\.example\\.org\\.")
            add("Prices: \\$5 \\+ \\$3 \\= \\$8\\!")
            add("| a | b |\n| - | - |\n| 1\\. | 2\\! |")
        }
        for (text in corpus) {
            assertEquals("Rendering changed for: $text", html(text), html(unescape(text)))
        }
    }

    @Test
    fun everyEscapeCharacter_fixture() {
        // Day One escapes all of these. Only the ones that cannot start or continue Markdown here lose the escape.
        val text = "Mid \\\\ \\` \\* \\_ \\{ \\} \\[ \\] \\( \\) \\# \\+ " +
            "\\- \\. \\! \\| \\~ \\< \\> \\= \\$ \\^ \\% end"
        // The line has a `<`, so it is left exactly as is.
        assertEquals(text, unescape(text))
        val withoutRisky = "Mid \\{ \\} \\( \\) \\# \\+ \\- \\. \\! \\= \\$ \\^ \\% \\, \\; \\? \\' \\\" end"
        assertEquals("Mid { } ( ) # + - . ! = $ ^ % , ; ? ' \" end", unescape(withoutRisky))
    }
}
