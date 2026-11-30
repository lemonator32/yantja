package com.yantja.app.core.markdown

/** Inline formatting the editor understands. */
sealed interface InlineStyle {
    data object Bold : InlineStyle

    data object Italic : InlineStyle

    data object Strikethrough : InlineStyle

    /** Inline code. Atomic: nothing else is formatted inside it. */
    data object Code : InlineStyle

    data class Link(val destination: String, val title: String? = null) : InlineStyle

    /**
     * Inline Markdown the editor does not model, such as inline HTML or an image that is not an attachment.
     * Shown as its source and written back exactly as it is. Atomic, like [Code].
     */
    data object Raw : InlineStyle

    val isAtomic: Boolean get() = this == Code || this == Raw
}

/** [style] applies to the characters `start until end` of the owning text. */
data class Span(val start: Int, val end: Int, val style: InlineStyle) {
    init {
        require(start in 0..end) { "Bad span $start..$end" }
    }

    val isEmpty: Boolean get() = start == end
}

/**
 * Text with inline formatting, kept free of Compose so that `core.markdown` stays plain Kotlin. Line breaks
 * inside a block are `\n`.
 */
data class RichText(val text: String, val spans: List<Span> = emptyList()) {
    val length: Int get() = text.length

    /** The styles covering every character of `start until end`; for an empty range, those continuing at [start]. */
    fun stylesAt(start: Int, end: Int): Set<InlineStyle> {
        if (start == end) {
            // A caret continues the formatting of the character before it.
            return spans.filter { it.start < start && start <= it.end }.mapTo(mutableSetOf()) { it.style }
        }
        return spans.map { it.style }.distinct().filterTo(mutableSetOf()) { style ->
            covered(style, start, end)
        }
    }

    private fun covered(style: InlineStyle, start: Int, end: Int): Boolean {
        var pos = start
        for (span in spans.filter { it.style == style }.sortedBy { it.start }) {
            if (span.start > pos) break
            if (span.end > pos) pos = span.end
            if (pos >= end) return true
        }
        return false
    }

    /**
     * Replaces the text with [newText], moving the spans as a text field edit would: the changed region is
     * found by common prefix and suffix, spans after it shift, and text typed at the end of a span joins it
     * (except for links and atomic spans, which end where they ended).
     */
    fun edit(newText: String): RichText {
        if (newText == text) return this
        val prefix = text.commonPrefixWith(newText).length
        val maxSuffix = minOf(text.length, newText.length) - prefix
        val suffix = text.reversed().commonPrefixWith(newText.reversed()).length.coerceAtMost(maxSuffix)
        val oldEnd = text.length - suffix
        val newEnd = newText.length - suffix
        val delta = newEnd - oldEnd
        val moved = spans.mapNotNull { span ->
            fun map(pos: Int, isEnd: Boolean): Int = when {
                pos < prefix -> pos
                pos > oldEnd -> pos + delta
                pos == oldEnd && oldEnd > prefix -> pos + delta
                // From here pos is at the point of a pure insertion, or inside a replaced region.
                // Text inserted where a span starts goes before it.
                !isEnd && pos == oldEnd -> newEnd
                // Text inserted where a span ends joins it, as a text field continues the formatting before the caret.
                isEnd && span.start < prefix && pos == prefix && extendsOnTyping(span.style) -> newEnd
                else -> prefix
            }
            val start = map(span.start, isEnd = false)
            val end = map(span.end, isEnd = true).coerceAtLeast(start)
            Span(start, end, span.style).takeUnless { it.isEmpty }
        }
        return RichText(newText, moved)
    }

    private fun extendsOnTyping(style: InlineStyle) = style !is InlineStyle.Link && !style.isAtomic

    /** Adds [style] over `start until end`, or removes it there when the whole range already has it. */
    fun toggle(style: InlineStyle, start: Int, end: Int): RichText {
        if (start >= end) return this
        val has = covered(style, start, end) || (style is InlineStyle.Link && insideLink(start, end))
        return if (has) remove(style, start, end) else add(style, start, end)
    }

    /** The link span containing `start..end`, if any. */
    fun linkAround(start: Int, end: Int): Span? =
        spans.firstOrNull { it.style is InlineStyle.Link && it.start <= start && end <= it.end }

    private fun insideLink(start: Int, end: Int) = linkAround(start, end) != null

    fun add(style: InlineStyle, start: Int, end: Int): RichText {
        if (start >= end) return this
        val base = if (style is InlineStyle.Link || style.isAtomic) {
            // Links and atomic spans never overlap one of their own kind.
            remove(style, start, end, matchKind = true).spans
        } else {
            spans
        }
        return copy(spans = normalized(base + Span(start, end, style)))
    }

    fun remove(style: InlineStyle, start: Int, end: Int, matchKind: Boolean = false): RichText {
        val result = mutableListOf<Span>()
        for (span in spans) {
            val matches = if (matchKind) span.style::class == style::class else span.style == style
            if (!matches || span.end <= start || span.start >= end) {
                result += span
                continue
            }
            if (span.start < start) result += Span(span.start, start, span.style)
            if (span.end > end) result += Span(end, span.end, span.style)
        }
        return copy(spans = normalized(result))
    }

    fun substring(start: Int, end: Int): RichText = RichText(
        text.substring(start, end),
        spans.mapNotNull { span ->
            val s = span.start.coerceIn(start, end) - start
            val e = span.end.coerceIn(start, end) - start
            Span(s, e, span.style).takeUnless { it.isEmpty }
        },
    )

    operator fun plus(other: RichText): RichText = RichText(
        text + other.text,
        normalized(spans + other.spans.map { Span(it.start + length, it.end + length, it.style) }),
    )

    companion object {
        val Empty = RichText("")

        /** Drops empty spans and merges overlapping or touching spans of the same style. */
        fun normalized(spans: List<Span>): List<Span> {
            val result = mutableListOf<Span>()
            spans.filterNot { it.isEmpty }.groupBy { it.style }.forEach { (style, group) ->
                var current: Span? = null
                for (span in group.sortedBy { it.start }) {
                    val c = current
                    current = when {
                        c == null -> span
                        // Atomic spans stay separate even when they touch: `a``b` is two code spans.
                        span.start < c.end || (span.start == c.end && !style.isAtomic) ->
                            Span(c.start, maxOf(c.end, span.end), style)
                        else -> {
                            result += c
                            span
                        }
                    }
                }
                current?.let { result += it }
            }
            return result.sortedWith(compareBy({ it.start }, { -it.end }))
        }
    }
}
