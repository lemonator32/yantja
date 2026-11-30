package com.yantja.app.feature.importer.dayone

import com.yantja.app.core.markdown.AttachmentUri
import java.util.Locale

/**
 * Turns Day One's entry `text` into Yantja Markdown (docs/DAY_ONE_IMPORT.md, "Text conversion"). Pure: no
 * Android, no database.
 */
object DayOneTextConverter {
    data class Result(
        val markdown: String,
        /** Media identifiers the text refers to that match no media item; left in the text untouched. */
        val unresolvedPlaceholders: List<String>,
    )

    /**
     * Converts [text]. [attachmentIds] maps a Day One media identifier to the attachment ID it was given; lookups
     * are case-insensitive.
     */
    fun convert(text: String, attachmentIds: Map<String, String>): Result {
        val byUpper = attachmentIds.mapKeys { it.key.uppercase(Locale.ROOT) }
        val unresolved = mutableListOf<String>()
        val withMedia = rewritePlaceholders(text, byUpper, unresolved)
        val unescaped = removeRedundantEscapes(withMedia)
        return Result(rewriteEntryLinks(unescaped), unresolved)
    }

    // `![alt](dayone-moment:<any path>)`; the identifier is the last path segment.
    private val placeholder = Regex("""!\[([^\]\n]*)]\((dayone-moment:[^)\s]*)\)""")

    internal fun rewritePlaceholders(
        text: String,
        attachmentIds: Map<String, String>,
        unresolved: MutableList<String>,
    ): String = placeholder.replace(text) { match ->
        val identifier = match.groupValues[2].trimEnd('/').substringAfterLast('/').substringAfterLast(':')
        val id = attachmentIds[identifier.uppercase(Locale.ROOT)]
        if (id == null) {
            unresolved += identifier
            match.value
        } else {
            "![${match.groupValues[1]}](${AttachmentUri.of(id)})"
        }
    }

    // `dayone://view?entryId=<uuid>` and the older `dayone2://` form. The query may itself carry escapes.
    private val entryLink = Regex("""dayone2?://view\\?\?entryId\\?=([0-9A-Fa-f]{32})""")

    internal fun rewriteEntryLinks(text: String): String =
        entryLink.replace(text) { "yantja://entry/${it.groupValues[1].uppercase(Locale.ROOT)}" }

    /** Punctuation whose escape is removed when it is safe to; everything else keeps its backslash. */
    private const val CANDIDATES = ".!-+()#>={}\$^,;?'\"%"

    // Characters that can make up the start of a line before its content: indentation, quote and list markers.
    private const val BLOCK_PREFIX = " \t>*+-.)0123456789"

    /**
     * Removes backslashes that Day One adds before punctuation, but only where the bare character could not start
     * or continue any Markdown construct, so the rendered text stays the same. When unsure, the escape stays.
     *
     * Lines are skipped whole when they are inside or open a fenced code block, are indented code, or contain a
     * backtick (code span) or `<` (raw HTML, autolink): backslashes there are either literal or too risky.
     */
    fun removeRedundantEscapes(text: String): String {
        if ('\\' !in text) return text
        val out = StringBuilder(text.length)
        var fence: String? = null
        var start = 0
        while (start <= text.length) {
            val newline = text.indexOf('\n', start)
            val end = if (newline < 0) text.length else newline
            val line = text.substring(start, end)
            val trimmed = line.trimStart(' ')
            val indent = line.length - trimmed.length
            val fenceMarker = if (indent < 4) fenceMarkerOf(trimmed) else null
            when {
                fence != null -> {
                    if (fenceMarker != null && fenceMarker[0] == fence[0] && fenceMarker.length >= fence.length &&
                        trimmed.substring(fenceMarker.length).isBlank()
                    ) {
                        fence = null
                    }
                    out.append(line)
                }
                fenceMarker != null -> {
                    fence = fenceMarker
                    out.append(line)
                }
                indent >= 4 || line.startsWith('\t') || '`' in line || '<' in line -> out.append(line)
                else -> unescapeLine(line, out)
            }
            if (newline < 0) break
            out.append('\n')
            start = newline + 1
        }
        return out.toString()
    }

    private fun fenceMarkerOf(trimmed: String): String? {
        val c = trimmed.firstOrNull() ?: return null
        if (c != '`' && c != '~') return null
        val run = trimmed.takeWhile { it == c }
        return run.takeIf { it.length >= 3 }
    }

    private fun unescapeLine(line: String, out: StringBuilder) {
        var i = 0
        while (i < line.length) {
            val c = line[i]
            if (c != '\\' || i + 1 >= line.length) {
                out.append(c)
                i++
                continue
            }
            val next = line[i + 1]
            if (next == '\\') {
                // An escaped backslash: keep both, and do not let the second one escape what follows.
                out.append("\\\\")
                i += 2
                continue
            }
            if (next in CANDIDATES && canUnescape(line, i, next)) {
                out.append(next)
            } else {
                out.append(c).append(next)
            }
            i += 2
        }
    }

    /** Whether the escape at [index] (the backslash) before [c] can go without changing what the line means. */
    private fun canUnescape(line: String, index: Int, c: Char): Boolean {
        // Anything that comes first on the line could start a heading, list, quote, rule or setext underline.
        if (line.substring(0, index).all { it in BLOCK_PREFIX }) return false
        val before = line.getOrNull(index - 1)
        val after = line.getOrNull(index + 2)
        return when (c) {
            // `![` starts an image.
            '!' -> after != '['
            // Parentheses can be part of a link (`](…)`); on a line with brackets, keep them escaped.
            '(', ')' -> '[' !in line && ']' !in line
            // A domain or file name could become an autolink; between digits (10.30) it cannot.
            '.' -> after == null || !after.isLetterOrDigit() || (before?.isDigit() == true && after.isDigit())
            // Trailing #s on a heading line are its closing sequence.
            '#' -> {
                val closing = line.substring(index + 2).all { it == '#' || it.isWhitespace() }
                !(line.trimStart().startsWith('#') && closing)
            }
            else -> true
        }
    }
}
