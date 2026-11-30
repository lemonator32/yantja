package com.yantja.app.core.markdown

/**
 * Writes editor blocks back to Markdown. Untouched blocks are written from their original source, edited blocks
 * in canonical style: ATX headings, `**bold**`, `*italic*`, `~~strike~~`, fenced code, `---` dividers. List
 * items keep their marker character and indentation where they still fit. See docs/EDITOR.md.
 */
object MarkdownSerializer {
    /** Serializes [blocks], which started life as [base]. With no change at all, returns [base]'s text exactly. */
    fun serialize(blocks: List<Block>, base: ParsedMarkdown = ParsedMarkdown.Empty): String {
        if (blocks == base.blocks) return base.text
        if (blocks.isEmpty()) return ""
        val eol = base.eol
        val out = StringBuilder(base.leading)
        val stack = mutableListOf<ListLayout>()
        var previous: Block? = null
        var previousKept = true

        for (block in blocks) {
            val original = base.originalOf(block)
            val prev = previous
            val prevOriginal = prev?.let { base.originalOf(it) }
            // Neighbours that were neighbours in the original, each still the same kind of block.
            val adjacent = prev != null && original != null && prevOriginal != null &&
                prevOriginal.origin!!.index == original.origin!!.index - 1 &&
                kind(prev) == kind(prevOriginal) && kind(block) == kind(original)
            if (prev != null) out.append(if (adjacent) block.origin!!.gapBefore else gap(prev, block, eol))

            val untouched = original != null && original == block
            val source = block.origin?.source
            val depth = (block as? TextBlock)?.takeIf { it.style is BlockStyle.ListItem }?.indent
            if (depth != null) {
                val sourceLayout = source?.let { ListLayout.of(it.lineSequence().first()) }
                if (untouched && sourceLayout != null && fits(sourceLayout, depth, stack)) {
                    out.append(source)
                    push(stack, depth, sourceLayout)
                    previousKept = true
                } else {
                    val layout = layoutFor(block as TextBlock, sourceLayout, stack)
                    out.append(listItem(block, layout, eol))
                    push(stack, minOf(depth, stack.size), layout)
                    previousKept = sourceLayout != null && sourceLayout == layout
                }
            } else {
                // An indented block right after a regenerated list could be read as part of that list.
                val indented = source?.firstOrNull()?.isWhitespace() == true
                val safeHere = (adjacent && previousKept) || !indented || stack.isEmpty()
                when {
                    block is RawBlock -> out.append(if (untouched) source else block.markdown.replace("\n", eol))
                    untouched && safeHere -> out.append(source)
                    else -> out.append(regenerate(block).replace("\n", eol))
                }
                stack.clear()
                previousKept = true
            }
            previous = block
        }
        out.append(base.trailing)
        return out.toString()
    }

    /** A block's canonical Markdown on its own, with `\n` line endings and list items at the left margin. */
    fun regenerate(block: Block): String = when (block) {
        is TextBlock -> when (val style = block.style) {
            BlockStyle.Paragraph -> inline(block.text)
            is BlockStyle.Heading -> "#".repeat(style.level) + " " + heading(block.text)
            BlockStyle.Quote -> inline(block.text).lines().joinToString("\n") { if (it.isEmpty()) ">" else "> $it" }
            is BlockStyle.ListItem -> listItem(block, layoutFor(block, null, emptyList()), "\n")
        }
        is CodeBlock -> {
            val longestRun = Regex("`+").findAll(block.code).maxOfOrNull { it.value.length } ?: 0
            val fence = "`".repeat(maxOf(3, longestRun + 1))
            val info = block.language.orEmpty()
            // A backtick in the info string would end a backtick fence early.
            if (info.contains('`')) {
                val tildes = "~".repeat(
                    maxOf(3, (Regex("~+").findAll(block.code).maxOfOrNull { it.value.length } ?: 0) + 1),
                )
                "$tildes$info\n${block.code}${if (block.code.isEmpty()) "" else "\n"}$tildes"
            } else {
                "$fence$info\n${block.code}${if (block.code.isEmpty()) "" else "\n"}$fence"
            }
        }
        is AttachmentBlock -> "![${escape(block.caption, lineStart = false)}](${AttachmentUri.of(block.attachmentId)})"
        is DividerBlock -> "---"
        is RawBlock -> block.markdown
    }

    // --- Blocks ---

    private enum class Kind { Paragraph, Heading, Quote, ListItem, Code, Attachment, Divider, Raw }

    private fun kind(block: Block): Kind = when (block) {
        is TextBlock -> when (block.style) {
            BlockStyle.Paragraph -> Kind.Paragraph
            is BlockStyle.Heading -> Kind.Heading
            BlockStyle.Quote -> Kind.Quote
            is BlockStyle.ListItem -> Kind.ListItem
        }
        is CodeBlock -> Kind.Code
        is AttachmentBlock -> Kind.Attachment
        is DividerBlock -> Kind.Divider
        is RawBlock -> Kind.Raw
    }

    /** The separator between two blocks that were not neighbours before: list items stay tight. */
    private fun gap(previous: Block, next: Block, eol: String): String =
        if (kind(previous) == Kind.ListItem && kind(next) == Kind.ListItem) eol else eol + eol

    /** Whether an item laid out as [layout] is still at [depth] after the items already in [stack]. */
    private fun fits(layout: ListLayout, depth: Int, stack: List<ListLayout>): Boolean {
        if (depth > stack.size) return false
        val lower = if (depth == 0) 0 else stack[depth - 1].contentColumn
        val sibling = stack.getOrNull(depth)?.contentColumn ?: Int.MAX_VALUE
        return layout.markerColumn in lower..minOf(lower + 3, sibling - 1)
    }

    private fun push(stack: MutableList<ListLayout>, depth: Int, layout: ListLayout) {
        while (stack.size > depth) stack.removeAt(stack.lastIndex)
        while (stack.size < depth) stack += layout
        stack += layout
    }

    /** Where a regenerated item goes: its original place if that still fits, otherwise under its parent. */
    private fun layoutFor(block: TextBlock, original: ListLayout?, stack: List<ListLayout>): ListLayout {
        val depth = minOf(block.indent, stack.size)
        val marker = when (val style = block.style) {
            is BlockStyle.Bullet -> style.marker.toString()
            is BlockStyle.Check -> style.number?.let { "$it${style.marker}" } ?: style.marker.toString()
            is BlockStyle.Numbered -> "${style.number}${style.delimiter}"
            else -> "-"
        }
        val spacing = original?.spacing?.takeIf { it in 1..4 } ?: 1
        val canonicalColumn = if (depth == 0) 0 else stack[depth - 1].contentColumn
        val column = original?.markerColumn?.takeIf {
            fits(ListLayout(it, marker, it + marker.length + spacing), depth, stack)
        } ?: canonicalColumn
        return ListLayout(column, marker, column + marker.length + spacing)
    }

    private fun listItem(block: TextBlock, layout: ListLayout, eol: String): String {
        val box = when (val style = block.style) {
            is BlockStyle.Check -> if (style.checked) "[x] " else "[ ] "
            else -> ""
        }
        val lines = inline(block.text).lines()
        val first = " ".repeat(layout.markerColumn) + layout.marker + " ".repeat(layout.spacing) + box + lines.first()
        val continuation = " ".repeat(layout.contentColumn)
        return (listOf(first.trimEnd()) + lines.drop(1).map { continuation + it }).joinToString(eol)
    }

    private fun heading(text: RichText): String {
        val content = inline(RichText(text.text.replace('\n', ' '), text.spans), lineStartEscapes = false)
        // A trailing run of # after a space (or alone) would be read as the heading's closing sequence.
        val closing = closingHashes.find(content) ?: return content
        val hashAt = closing.range.first + closing.groupValues[1].length
        return content.substring(0, hashAt) + "\\" + content.substring(hashAt)
    }

    private val closingHashes = Regex("""(^|\s)#+\s*$""")

    // --- Inline content ---

    private fun delimiter(style: InlineStyle) = when (style) {
        InlineStyle.Bold -> "**"
        InlineStyle.Italic -> "*"
        InlineStyle.Strikethrough -> "~~"
        else -> ""
    }

    /**
     * Canonical Markdown for [text]. Formatting spans are trimmed of edge whitespace (a delimiter next to a space
     * would not count), then emitted as properly nested delimiter pairs, splitting where spans overlap.
     */
    fun inline(text: RichText, lineStartEscapes: Boolean = true): String {
        val s = text.text
        val links = text.spans.filter { it.style is InlineStyle.Link }.sortedBy { it.start }
            .fold(
                mutableListOf<Span>(),
            ) { acc, span -> acc.apply { if (isEmpty() || span.start >= last().end) add(span) } }
        val atomic = text.spans.filter { it.style.isAtomic }.sortedBy { it.start }
            .fold(
                mutableListOf<Span>(),
            ) { acc, span -> acc.apply { if (isEmpty() || span.start >= last().end) add(span) } }
        val emphasis = text.spans.filter { delimiter(it.style).isNotEmpty() }.mapNotNull { trimmed(it, s) }

        val out = StringBuilder()
        var pos = 0
        fun region(start: Int, end: Int) = emphasized(s, start, end, emphasis, atomic, out, lineStartEscapes)
        for (link in links) {
            region(pos, link.start)
            val style = link.style as InlineStyle.Link
            val label = s.substring(link.start, link.end)
            if (isBareAutolink(style, label)) {
                // Autolinks stay bare, the way they were typed.
                out.append(label)
            } else {
                out.append('[')
                region(link.start, link.end)
                out.append("](").append(destination(style.destination))
                style.title?.let { title ->
                    out.append(" \"").append(title.replace("\\", "\\\\").replace("\"", "\\\"")).append('"')
                }
                out.append(')')
            }
            pos = link.end
        }
        region(pos, s.length)
        return out.toString()
    }

    private val bareUrl = Regex("""https?://[^\s<>()\[\]*_~`]+""")
    private val bareEmail = Regex("""[A-Za-z0-9.+-]+@[A-Za-z0-9-]+(\.[A-Za-z0-9-]+)+""")

    private fun isBareAutolink(link: InlineStyle.Link, label: String): Boolean {
        if (link.title != null) return false
        if (label == link.destination && bareUrl.matches(label)) return true
        return link.destination == "mailto:$label" && bareEmail.matches(label)
    }

    private fun destination(url: String): String =
        if (url.isEmpty() || url.any { it in NEEDS_ANGLE_BRACKETS || it.isISOControl() }) {
            "<" + url.replace("\\", "\\\\").replace("<", "\\<").replace(">", "\\>") + ">"
        } else {
            url
        }

    private const val NEEDS_ANGLE_BRACKETS = " ()<>"

    private fun trimmed(span: Span, s: String): Span? {
        var start = span.start
        var end = span.end
        while (start < end && s[start].isWhitespace()) start++
        while (end > start && s[end - 1].isWhitespace()) end--
        return if (start < end) Span(start, end, span.style) else null
    }

    private fun emphasized(
        s: String,
        from: Int,
        to: Int,
        emphasis: List<Span>,
        atomic: List<Span>,
        out: StringBuilder,
        lineStartEscapes: Boolean,
    ) {
        if (from >= to) return
        val spans = emphasis.mapNotNull { span ->
            val start = maxOf(span.start, from)
            val end = minOf(span.end, to)
            if (start < end) Span(start, end, span.style) else null
        }
        val cuts = sortedSetOf(from, to)
        spans.forEach {
            cuts += it.start
            cuts += it.end
        }
        for (span in atomic) {
            if (span.start in from until to) cuts += span.start
            if (span.end in from + 1..to) cuts += span.end
        }
        val open = ArrayDeque<Span>()
        val points = cuts.toList()
        // Whitespace ending a segment waits until after any closers, and whitespace starting one goes before any
        // openers: a delimiter touching whitespace on its inner side is not read as emphasis.
        var pendingSpace = ""
        for (i in 0 until points.size - 1) {
            var a = points[i]
            var b = points[i + 1]
            val wanted = spans.filter { it.start <= a && b <= it.end }
            // Close from the innermost out until everything left open is still wanted.
            val keep = open.indexOfFirst { o -> wanted.none { it == o } }.let { if (it < 0) open.size else it }
            while (open.size > keep) out.append(delimiter(open.removeLast().style))
            out.append(pendingSpace)
            pendingSpace = ""
            val code = atomic.firstOrNull { it.start == a && it.end <= b }
            if (code == null) {
                while (a < b && s[a].isWhitespace()) out.append(s[a++])
                val end = b
                while (b > a && s[b - 1].isWhitespace()) b--
                pendingSpace = s.substring(b, end)
            }
            wanted.filter { it !in open }
                .sortedWith(compareByDescending<Span> { it.end }.thenBy { it.style.toString() })
                .forEach {
                    out.append(delimiter(it.style))
                    open.addLast(it)
                }
            when {
                code == null -> out.append(escape(s, a, b, lineStartEscapes && atLineStart(out)))
                code.style == InlineStyle.Code -> out.append(codeSpan(s.substring(a, b)))
                else -> out.append(s, a, b)
            }
        }
        while (open.isNotEmpty()) out.append(delimiter(open.removeLast().style))
        out.append(pendingSpace)
    }

    private fun atLineStart(out: StringBuilder) = out.isEmpty() || out.last() == '\n'

    private fun codeSpan(code: String): String {
        val longestRun = Regex("`+").findAll(code).maxOfOrNull { it.value.length } ?: 0
        val fence = "`".repeat(longestRun + 1)
        val pad = code.startsWith('`') || code.endsWith('`') ||
            (code.startsWith(' ') && code.endsWith(' ') && code.isNotBlank())
        return if (pad) "$fence $code $fence" else "$fence$code$fence"
    }

    private fun escape(text: String, lineStart: Boolean): String = escape(text, 0, text.length, lineStart)

    /** Escapes plain text so that nothing in it is read as Markdown syntax. */
    private fun escape(s: String, from: Int, to: Int, lineStart: Boolean): String {
        val out = StringBuilder()
        var startOfLine = lineStart
        var i = from
        while (i < to) {
            val c = s[i]
            if (startOfLine) {
                startOfLine = false
                val lineEnd = s.indexOf('\n', i).let { if (it < 0 || it > to) to else it }
                val line = s.substring(i, lineEnd)
                val ordered = orderedMarker.find(line)
                if (ordered != null) {
                    // "2024. was a year" would start a numbered list; escape the delimiter instead.
                    val digits = ordered.groupValues[1]
                    out.append(digits).append('\\').append(ordered.groupValues[2])
                    i += digits.length + 1
                    continue
                }
                if (c == '#' || c == '>' || c == '-' || c == '+' || c == '=' ||
                    ((c == '|' || c == ':') && delimiterRow.matches(line))
                ) {
                    out.append('\\')
                }
            }
            startOfLine = c == '\n'
            when {
                c == '\\' || c == '`' || c == '*' || c == '[' || c == ']' || c == '<' || c == '~' -> out.append(
                    '\\',
                ).append(c)
                c == '_' && !(i > 0 && s[i - 1].isLetterOrDigit() && i + 1 < s.length && s[i + 1].isLetterOrDigit()) ->
                    out.append("\\_")
                c == '&' && entity.matchesAt(s, i) -> out.append("\\&")
                c == '!' && i + 1 < to && s[i + 1] == '[' -> out.append("\\!")
                else -> out.append(c)
            }
            i++
        }
        return out.toString()
    }

    private val delimiterRow = Regex("""^[|:\- \t]*-[|:\- \t]*$""")
    private val orderedMarker = Regex("""^(\d{1,9})([.)])""")
    private val entity = Regex("""&(#[0-9]{1,7}|#[xX][0-9a-fA-F]{1,6}|[A-Za-z][A-Za-z0-9]{1,31});""")
}
