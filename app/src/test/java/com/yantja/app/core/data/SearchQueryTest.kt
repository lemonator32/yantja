package com.yantja.app.core.data

import com.yantja.app.core.model.Snippet
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SearchQueryTest {
    @Test
    fun matchExpression_quotesEveryWord_andMakesLongerOnesPrefixes() {
        assertEquals("\"walk*\" \"by*\" \"the*\" \"sea*\"", SearchQuery.matchExpression("Walk by the SEA"))
        assertEquals("\"a\" \"cafe*\"", SearchQuery.matchExpression("a café"))
    }

    @Test
    fun matchExpression_neutralisesOperatorsAndPunctuation() {
        // OR, NEAR and the minus sign would otherwise be FTS syntax; quotes would break the expression.
        assertEquals("\"cats*\" \"or*\" \"dogs*\"", SearchQuery.matchExpression("cats OR dogs"))
        assertEquals("\"near*\" \"x\"", SearchQuery.matchExpression("NEAR -x \"\""))
        assertNull(SearchQuery.matchExpression("  ?! - "))
    }

    @Test
    fun snippet_highlightsEveryMatchIgnoringCaseAndAccents() {
        val snippet = SearchQuery.snippet("Coffee at Café Central, then more coffee.", SearchQuery.tokens("cafe COFFEE"))

        assertEquals("Coffee at Café Central, then more coffee.", snippet.text)
        assertEquals(listOf("Coffee", "Café", "coffee"), snippet.highlighted())
    }

    @Test
    fun snippet_matchesWordStartsOnly_andShortTokensAsWholeWords() {
        val text = "Walked to a bar, then walking home. Sidewalks were wet."

        assertEquals(listOf("Walk", "walk"), SearchQuery.snippet(text, listOf("walk")).highlighted())
        assertEquals(listOf("a"), SearchQuery.snippet(text, listOf("a")).highlighted())
    }

    @Test
    fun snippet_windowsLongTextAroundTheFirstMatch() {
        val text = "word ".repeat(100) + "needle " + "word ".repeat(100)

        val snippet = SearchQuery.snippet(text.trim(), listOf("needle"), length = 80)

        assertTrue(snippet.text.startsWith("…"))
        assertTrue(snippet.text.endsWith("…"))
        assertTrue(snippet.text.length <= 82)
        assertEquals(listOf("needle"), snippet.highlighted())
    }

    @Test
    fun snippet_withoutTokens_isTheStartOfTheText() {
        val snippet = SearchQuery.snippet("Just some words", emptyList())

        assertEquals(Snippet("Just some words"), snippet)
    }

    private fun Snippet.highlighted() = highlights.map { text.substring(it) }
}
