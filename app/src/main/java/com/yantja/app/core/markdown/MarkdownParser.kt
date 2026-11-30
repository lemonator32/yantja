package com.yantja.app.core.markdown

import org.commonmark.ext.autolink.AutolinkExtension
import org.commonmark.ext.gfm.strikethrough.Strikethrough
import org.commonmark.ext.gfm.strikethrough.StrikethroughExtension
import org.commonmark.ext.gfm.tables.TablesExtension
import org.commonmark.ext.task.list.items.TaskListItemMarker
import org.commonmark.ext.task.list.items.TaskListItemsExtension
import org.commonmark.node.BlockQuote
import org.commonmark.node.BulletList
import org.commonmark.node.Code
import org.commonmark.node.Emphasis
import org.commonmark.node.FencedCodeBlock
import org.commonmark.node.HardLineBreak
import org.commonmark.node.Heading
import org.commonmark.node.HtmlInline
import org.commonmark.node.Image
import org.commonmark.node.IndentedCodeBlock
import org.commonmark.node.Link
import org.commonmark.node.ListBlock
import org.commonmark.node.ListItem
import org.commonmark.node.Node
import org.commonmark.node.OrderedList
import org.commonmark.node.Paragraph
import org.commonmark.node.SoftLineBreak
import org.commonmark.node.StrongEmphasis
import org.commonmark.node.Text
import org.commonmark.node.ThematicBreak
import org.commonmark.parser.IncludeSourceSpans
import org.commonmark.parser.Parser

/**
 * Splits an entry's Markdown into editor blocks. Each block remembers the exact source text it came from, so
 * that [MarkdownSerializer] can write untouched blocks back byte for byte. See docs/EDITOR.md.
 *
 * A block whose model would not survive being regenerated (its canonical Markdown parses to a different model)
 * becomes a [RawBlock], so that editing never changes what the user did not touch. For a list the whole list
 * becomes raw, because its items depend on each other's indentation.
 */
class MarkdownParser(private val checks: Boolean = true) {
    private var nextKey = 1L

    /** Keys for blocks the editor creates; they never collide with parsed ones. */
    fun newKey(): Long = nextKey++

    fun parse(markdown: String): ParsedMarkdown {
        val lines = Lines(markdown)
        val pending = mutableListOf<Pending>()
        var node = commonmark.parse(markdown).firstChild
        while (node != null) {
            if (!convertTopLevel(node, markdown, lines, pending)) return wholeAsRaw(markdown)
            node = node.next
        }
        if (pending.isEmpty()) return ParsedMarkdown(markdown, emptyList(), leading = markdown)
        // Blocks must be whole, increasing, non-overlapping line ranges for the gaps between them to be defined.
        if (pending.zipWithNext().any { (a, b) -> b.firstLine <= a.lastLine }) return wholeAsRaw(markdown)

        val blocks = mutableListOf<Block>()
        var cursor = lines.start(pending.first().firstLine)
        val leading = markdown.substring(0, cursor)
        pending.forEachIndexed { index, unit ->
            val start = lines.start(unit.firstLine)
            val end = lines.end(unit.lastLine)
            val origin = Origin(index, markdown.substring(start, end), gapBefore = markdown.substring(cursor, start))
            blocks += unit.build(newKey(), origin)
            cursor = end
        }
        return ParsedMarkdown(markdown, blocks, leading = leading, trailing = markdown.substring(cursor))
    }

    /** The fallback when the parse tree cannot be mapped onto lines: one raw block, still written back exactly. */
    private fun wholeAsRaw(markdown: String): ParsedMarkdown {
        val start = markdown.indexOfFirst { it != '\n' && it != '\r' }
        if (start < 0) return ParsedMarkdown(markdown, emptyList(), leading = markdown)
        val end = markdown.indexOfLast { it != '\n' && it != '\r' } + 1
        val source = markdown.substring(start, end)
        val block = RawBlock(newKey(), Origin(0, source, gapBefore = ""), normalizeEol(source))
        return ParsedMarkdown(markdown, listOf(block), markdown.substring(0, start), markdown.substring(end))
    }

    /** A block to be, covering lines [firstLine]..[lastLine]; [build] makes it once its origin is known. */
    private class Pending(val firstLine: Int, val lastLine: Int, val build: (Long, Origin?) -> Block)

    private fun convertTopLevel(node: Node, markdown: String, lines: Lines, out: MutableList<Pending>): Boolean {
        val spans = node.sourceSpans
        if (spans.isEmpty()) return false
        val first = spans.first().lineIndex
        val last = spans.last().lineIndex
        fun raw() {
            out += Pending(first, last) { key, origin ->
                RawBlock(key, origin, normalizeEol(origin?.source ?: sourceOf(node, markdown)))
            }
        }
        fun checked(build: (Long, Origin?) -> Block) {
            if (survivesRegeneration(build(0, null))) out += Pending(first, last, build) else raw()
        }

        when (node) {
            is Paragraph -> {
                val attachments = attachmentLines(node, lines)
                if (attachments != null) {
                    for ((line, image) in attachments) {
                        val id = AttachmentUri.idOf(image.destination)!!
                        val caption = plainText(image)
                        out += Pending(line, line) { key, origin -> AttachmentBlock(key, origin, id, caption) }
                    }
                } else {
                    val text = inlines(node, markdown)
                    checked { key, origin -> TextBlock(key, origin, BlockStyle.Paragraph, text) }
                }
            }
            is Heading -> {
                val text = inlines(node, markdown, softBreak = " ")
                checked { key, origin -> TextBlock(key, origin, BlockStyle.Heading(node.level), text) }
            }
            is BlockQuote -> {
                val child = node.firstChild
                if (child is Paragraph && child.next == null) {
                    val text = inlines(child, markdown)
                    checked { key, origin -> TextBlock(key, origin, BlockStyle.Quote, text) }
                } else {
                    raw()
                }
            }
            is FencedCodeBlock -> {
                val language = node.info?.takeIf { it.isNotBlank() }
                val code = node.literal.removeSuffix("\n")
                checked { key, origin -> CodeBlock(key, origin, language, code) }
            }
            is IndentedCodeBlock -> {
                val code = node.literal.removeSuffix("\n")
                checked { key, origin -> CodeBlock(key, origin, null, code) }
            }
            is ThematicBreak -> out += Pending(first, last) { key, origin -> DividerBlock(key, origin) }
            is ListBlock -> {
                val items = mutableListOf<Pending>()
                if (flattenList(node, 0, markdown, lines, items)) out += items else raw()
            }
            else -> raw()
        }
        return true
    }

    /**
     * Turns a list into one block per item, nested items one level deeper. Returns false when an item holds
     * anything an item block cannot represent (several paragraphs, code, headings…) or would not survive
     * regeneration.
     */
    private fun flattenList(
        list: ListBlock,
        depth: Int,
        markdown: String,
        lines: Lines,
        out: MutableList<Pending>,
    ): Boolean {
        var item = list.firstChild
        while (item != null) {
            if (item !is ListItem || item.sourceSpans.isEmpty()) return false
            var child = item.firstChild
            var checked: Boolean? = null
            if (child is TaskListItemMarker) {
                checked = child.isChecked
                child = child.next
            }
            val paragraph = child as? Paragraph
            if (paragraph != null) {
                (paragraph.firstChild as? TaskListItemMarker)?.let { checked = it.isChecked }
                child = paragraph.next
            }
            val nested = mutableListOf<ListBlock>()
            while (child != null) {
                if (child !is ListBlock) return false
                nested += child
                child = child.next
            }
            val firstLine = item.sourceSpans.first().lineIndex
            val lastLine = paragraph?.sourceSpans?.lastOrNull()?.lineIndex ?: firstLine
            val layout = ListLayout.of(lines.text(firstLine)) ?: return false
            val text = paragraph?.let { inlines(it, markdown) } ?: RichText.Empty
            val markerChar = layout.marker.last()
            val isChecked = checked
            val style: BlockStyle = when {
                isChecked != null -> BlockStyle.Check(isChecked, markerChar, layout.number)
                list is OrderedList -> BlockStyle.Numbered(layout.number ?: return false, markerChar)
                list is BulletList -> BlockStyle.Bullet(markerChar)
                else -> return false
            }
            val build = { key: Long, origin: Origin? -> TextBlock(key, origin, style, text, depth) }
            if (!survivesRegeneration(build(0, null))) return false
            out += Pending(firstLine, lastLine, build)
            for (sub in nested) if (!flattenList(sub, depth + 1, markdown, lines, out)) return false
            item = item.next
        }
        return true
    }

    /** The lines of a paragraph made only of attachment images, one per line; null for any other paragraph. */
    private fun attachmentLines(paragraph: Paragraph, lines: Lines): List<Pair<Int, Image>>? {
        val result = mutableListOf<Pair<Int, Image>>()
        var node = paragraph.firstChild
        var expectImage = true
        while (node != null) {
            if (expectImage) {
                if (node !is Image || AttachmentUri.idOf(node.destination) == null) return null
                val span = node.sourceSpans.singleOrNull() ?: return null
                // The image must be alone on its line.
                if (lines.text(span.lineIndex).trim() != lines.slice(span.inputIndex, span.length).trim()) return null
                result += span.lineIndex to node
            } else if (node !is SoftLineBreak) {
                return null
            }
            expectImage = !expectImage
            node = node.next
        }
        return result.takeIf { it.isNotEmpty() && !expectImage }
    }

    private fun survivesRegeneration(block: Block): Boolean {
        if (!checks) return true
        val again = MarkdownParser(checks = false).parse(MarkdownSerializer.regenerate(block)).blocks
        return again.size == 1 && sameModel(again.single(), block)
    }

    private fun sameModel(a: Block, b: Block): Boolean = when {
        a is TextBlock && b is TextBlock -> a.style == b.style && a.text == b.text
        a is CodeBlock && b is CodeBlock -> a.language == b.language && a.code == b.code
        a is AttachmentBlock && b is AttachmentBlock -> a.attachmentId == b.attachmentId && a.caption == b.caption
        a is DividerBlock && b is DividerBlock -> true
        else -> false
    }

    // --- Inline content ---

    private fun inlines(parent: Node, markdown: String, softBreak: String = "\n"): RichText {
        val builder = StringBuilder()
        val spans = mutableListOf<Span>()
        fun walk(node: Node) {
            var child = node.firstChild
            while (child != null) {
                val start = builder.length
                when (child) {
                    is Text -> builder.append(child.literal)
                    is TaskListItemMarker -> {}
                    is SoftLineBreak -> builder.append(softBreak)
                    is HardLineBreak -> builder.append('\n')
                    is Code -> {
                        builder.append(child.literal)
                        spans += Span(start, builder.length, InlineStyle.Code)
                    }
                    is Emphasis -> {
                        walk(child)
                        spans += Span(start, builder.length, InlineStyle.Italic)
                    }
                    is StrongEmphasis -> {
                        walk(child)
                        spans += Span(start, builder.length, InlineStyle.Bold)
                    }
                    is Strikethrough -> {
                        walk(child)
                        spans += Span(start, builder.length, InlineStyle.Strikethrough)
                    }
                    is Link -> {
                        walk(child)
                        spans += Span(start, builder.length, InlineStyle.Link(child.destination, child.title))
                    }
                    is HtmlInline -> {
                        builder.append(child.literal)
                        spans += Span(start, builder.length, InlineStyle.Raw)
                    }
                    else -> {
                        // Images inside text, and anything an extension adds, are kept as their source.
                        builder.append(sourceOf(child, markdown))
                        spans += Span(start, builder.length, InlineStyle.Raw)
                    }
                }
                child = child.next
            }
        }
        walk(parent)
        return RichText(builder.toString(), RichText.normalized(spans))
    }

    private fun sourceOf(node: Node, markdown: String): String {
        val spans = node.sourceSpans
        if (spans.isEmpty()) return ""
        val start = spans.first().inputIndex
        val end = spans.last().let { it.inputIndex + it.length }
        return normalizeEol(markdown.substring(start, end))
    }

    private fun plainText(node: Node): String {
        val builder = StringBuilder()
        fun walk(n: Node) {
            var child = n.firstChild
            while (child != null) {
                when (child) {
                    is Text -> builder.append(child.literal)
                    is Code -> builder.append(child.literal)
                    is SoftLineBreak, is HardLineBreak -> builder.append(' ')
                    else -> walk(child)
                }
                child = child.next
            }
        }
        walk(node)
        return builder.toString()
    }

    private companion object {
        val commonmark: Parser = Parser.builder()
            .extensions(
                listOf(
                    AutolinkExtension.create(),
                    StrikethroughExtension.create(),
                    TablesExtension.create(),
                    TaskListItemsExtension.create(),
                ),
            )
            .includeSourceSpans(IncludeSourceSpans.BLOCKS_AND_INLINES)
            .build()

        fun normalizeEol(text: String) = text.replace("\r\n", "\n").replace('\r', '\n')
    }
}

/** Line boundaries of a text, splitting on `\n`, `\r\n` and `\r` as CommonMark does. */
internal class Lines(private val text: String) {
    private val starts = mutableListOf(0)
    private val ends = mutableListOf<Int>()

    init {
        var i = 0
        while (i < text.length) {
            val c = text[i]
            if (c == '\n' || c == '\r') {
                ends += i
                i += if (c == '\r' && i + 1 < text.length && text[i + 1] == '\n') 2 else 1
                starts += i
            } else {
                i++
            }
        }
        ends += text.length
    }

    fun start(line: Int): Int = starts[line]

    fun end(line: Int): Int = ends[line]

    fun text(line: Int): String = text.substring(starts[line], ends[line])

    fun slice(start: Int, length: Int): String = text.substring(start, start + length)
}

/** Where a list item's marker and content sit on its first line, in columns with tabs expanded. */
internal data class ListLayout(
    val markerColumn: Int,
    /** `-`, `*`, `+`, or a number followed by `.` or `)`. */
    val marker: String,
    val contentColumn: Int,
) {
    val number: Int? get() = if (marker.length > 1) marker.dropLast(1).toIntOrNull() else null

    /** Columns between the marker and the content. */
    val spacing: Int get() = contentColumn - markerColumn - marker.length

    companion object {
        private val pattern = Regex("""^([ \t]*)([-*+]|\d{1,9}[.)])([ \t]*)""")

        fun of(line: String): ListLayout? {
            val match = pattern.find(line) ?: return null
            val (indent, marker, spacing) = match.destructured
            val markerColumn = columns(indent, 0)
            val afterMarker = markerColumn + marker.length
            val spaced = columns(spacing, afterMarker) - afterMarker
            val hasContent = match.range.last + 1 < line.length
            // Five or more spaces, or nothing after the marker, puts the content one column after it.
            val contentColumn = if (spaced in 1..4 && hasContent) afterMarker + spaced else afterMarker + 1
            return ListLayout(markerColumn, marker, contentColumn)
        }

        private fun columns(whitespace: String, startColumn: Int): Int {
            var column = startColumn
            for (c in whitespace) column = if (c == '\t') column + 4 - column % 4 else column + 1
            return column
        }
    }
}
