package com.yantja.app.core.data

import androidx.sqlite.db.SimpleSQLiteQuery
import androidx.sqlite.db.SupportSQLiteQuery
import com.yantja.app.core.database.SUMMARY_COLUMNS
import com.yantja.app.core.model.SearchFilters
import com.yantja.app.core.model.Snippet
import java.text.Normalizer
import java.util.Locale

/**
 * Turns [SearchFilters] into SQL, and search text into an FTS4 match expression and highlighted snippets.
 *
 * Text is matched by the `entry_fts` index over `entry.searchText` (docs/DATA_MODEL.md). Every other filter is a
 * plain condition on `entry` or an `EXISTS` on a join table, so they combine freely. Results are newest first,
 * like the timeline; FTS4 has no built-in relevance ranking, and for a journal, date order is what people expect.
 */
internal object SearchQuery {
    /** Words are runs of letters and digits, as the unicode61 tokenizer sees them. */
    private val separators = Regex("""[^\p{L}\p{N}]+""")
    private val combiningMarks = Regex("""\p{M}+""")

    /** Tokens shorter than this match whole words only: a prefix search for one letter matches nearly everything. */
    private const val MIN_PREFIX_LENGTH = 2

    fun build(filters: SearchFilters): SupportSQLiteQuery {
        val where = mutableListOf("e.deletedAt IS NULL", "e.isDraft = 0", "j.deletedAt IS NULL")
        val args = mutableListOf<Any>()

        matchExpression(filters.text)?.let {
            where += "e.rowid IN (SELECT docid FROM entry_fts WHERE entry_fts MATCH ?)"
            args += it
        }
        if (filters.journalIds.isNotEmpty()) {
            where += "e.journalId IN (${placeholders(filters.journalIds.size)})"
            args.addAll(filters.journalIds.sorted())
        }
        filters.tagIds.sorted().forEach {
            where += "EXISTS (SELECT 1 FROM entry_tag et WHERE et.entryId = e.id AND et.tagId = ?)"
            args += it
        }
        filters.attachmentKinds.sortedBy { it.value }.forEach {
            where += "EXISTS (SELECT 1 FROM attachment a WHERE a.entryId = e.id AND a.kind = ?)"
            args += it.value
        }
        if (filters.favoritesOnly) where += "e.isFavorite = 1"
        if (filters.hasLocation) where += "e.latitude IS NOT NULL AND e.longitude IS NOT NULL"
        filters.from?.let {
            where += "e.localDate >= ?"
            args += it.toString()
        }
        filters.to?.let {
            where += "e.localDate <= ?"
            args += it.toString()
        }

        val sql = """
            SELECT $SUMMARY_COLUMNS, e.searchText AS searchText
            FROM entry e INNER JOIN journal j ON j.id = e.journalId
            WHERE ${where.joinToString(" AND ")}
            ORDER BY e.localDate DESC, e.entryAt DESC, e.id DESC
        """.trimIndent()
        return SimpleSQLiteQuery(sql, args.toTypedArray())
    }

    /** The words of [text], folded the way the index folds them: lower case, without accents. */
    fun tokens(text: String): List<String> = fold(text).split(separators).filter { it.isNotEmpty() }.distinct()

    /**
     * An FTS4 expression that needs every word of [text], each as a prefix ("walk" finds "walked"). Each word is
     * quoted, so words such as OR and NEAR are searched for rather than read as operators. Null when [text] has
     * no words.
     */
    fun matchExpression(text: String): String? = tokens(text)
        .takeIf { it.isNotEmpty() }
        ?.joinToString(" ") { if (it.length >= MIN_PREFIX_LENGTH) "\"$it*\"" else "\"$it\"" }

    /**
     * A window of [text] around the first word that matches [tokens], at most about [length] characters, with
     * every match inside it highlighted. Without a match (a search by filters alone) it is the start of [text].
     */
    fun snippet(text: String, tokens: List<String>, length: Int = 160): Snippet {
        val matches = if (tokens.isEmpty()) emptyList() else findMatches(text, tokens)
        val first = matches.firstOrNull() ?: return Snippet(clip(text, 0, length))

        // Start a little before the first match, just after a space, so it reads as part of a sentence.
        var start = (first.first - LEAD).coerceAtLeast(0)
        if (start > 0) {
            val space = text.indexOf(' ', start)
            if (space in start until first.first) start = space + 1
        }
        // End at a space after the first match when the window cuts the text short.
        var end = (start + length).coerceAtMost(text.length)
        if (end < text.length) {
            val space = text.lastIndexOf(' ', end)
            if (space > first.last) end = space
        }

        val prefix = if (start > 0) ELLIPSIS else ""
        val suffix = if (end < text.length) ELLIPSIS else ""
        val shift = prefix.length - start
        val highlights = matches
            .filter { it.first >= start && it.last < end }
            .map { (it.first + shift)..(it.last + shift) }
        return Snippet(prefix + text.substring(start, end) + suffix, highlights)
    }

    /** Ranges of [text] where a word starts with one of [tokens] (whole words only for short tokens), merged. */
    private fun findMatches(text: String, tokens: List<String>): List<IntRange> {
        val (folded, origin) = foldWithOrigin(text)
        val ranges = mutableListOf<IntRange>()
        for (token in tokens) {
            var at = folded.indexOf(token)
            while (at >= 0) {
                val end = at + token.length
                val startsWord = at == 0 || !folded[at - 1].isLetterOrDigit()
                val endsWord = end == folded.length || !folded[end].isLetterOrDigit()
                if (startsWord && (token.length >= MIN_PREFIX_LENGTH || endsWord)) {
                    val lastOrigin = origin[end - 1]
                    ranges += origin[at] until lastOrigin + Character.charCount(text.codePointAt(lastOrigin))
                }
                at = folded.indexOf(token, at + 1)
            }
        }
        return ranges.sortedBy { it.first }.fold(mutableListOf()) { merged, range ->
            val last = merged.lastOrNull()
            if (last != null && range.first <= last.last + 1) {
                merged[merged.lastIndex] = last.first..maxOf(last.last, range.last)
            } else {
                merged += range
            }
            merged
        }
    }

    private fun fold(text: String): String =
        Normalizer.normalize(text, Normalizer.Form.NFD).replace(combiningMarks, "").lowercase(Locale.ROOT)

    /** [fold] applied one code point at a time, remembering where each folded character came from in [text]. */
    private fun foldWithOrigin(text: String): Pair<String, IntArray> {
        val folded = StringBuilder(text.length)
        val origin = IntArray(text.length * 2)
        var count = 0
        var i = 0
        while (i < text.length) {
            val codePoint = text.codePointAt(i)
            val width = Character.charCount(codePoint)
            val piece = if (codePoint < 0x80) {
                codePoint.toChar().lowercaseChar().toString()
            } else {
                fold(text.substring(i, i + width))
            }
            for (ch in piece) {
                if (count == origin.size) return folded.toString() to origin.copyOf(count)
                folded.append(ch)
                origin[count++] = i
            }
            i += width
        }
        return folded.toString() to origin.copyOf(count)
    }

    private fun clip(text: String, start: Int, length: Int): String {
        if (text.length - start <= length) return text.substring(start)
        val cut = text.lastIndexOf(' ', start + length).takeIf { it > start } ?: (start + length)
        return text.substring(start, cut).trimEnd() + ELLIPSIS
    }

    private fun placeholders(count: Int) = List(count) { "?" }.joinToString(", ")

    private const val LEAD = 40
    private const val ELLIPSIS = "…"
}
