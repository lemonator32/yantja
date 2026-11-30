package com.yantja.app.core.markdown

/**
 * Where a block came from in the Markdown it was parsed from. A block keeps its origin while it is edited, so
 * the serializer can tell an untouched block (written back as [source]) from an edited one (regenerated), and
 * can reuse the original separator [gapBefore].
 */
data class Origin(val index: Int, val source: String, val gapBefore: String)

/** One top-level unit of an entry. See docs/EDITOR.md. */
sealed interface Block {
    /** Stable for the editing session; also the key of the block's row in the editor. */
    val key: Long

    /** Null for blocks created in this session. */
    val origin: Origin?
}

sealed interface BlockStyle {
    data object Paragraph : BlockStyle

    data class Heading(val level: Int) : BlockStyle {
        init {
            require(level in 1..6)
        }
    }

    data object Quote : BlockStyle

    sealed interface ListItem : BlockStyle

    /** [marker] is `-`, `*` or `+`; kept so that an edited item stays in the list it came from. */
    data class Bullet(val marker: Char = '-') : ListItem

    /** A task item. [number] is set for a task in a numbered list, whose [marker] is then its delimiter. */
    data class Check(val checked: Boolean = false, val marker: Char = '-', val number: Int? = null) : ListItem

    /** [delimiter] is `.` or `)`. */
    data class Numbered(val number: Int = 1, val delimiter: Char = '.') : ListItem
}

data class TextBlock(
    override val key: Long,
    override val origin: Origin? = null,
    val style: BlockStyle = BlockStyle.Paragraph,
    val text: RichText = RichText.Empty,
    /** Nesting depth of a list item; 0 for everything else. */
    val indent: Int = 0,
) : Block

data class CodeBlock(
    override val key: Long,
    override val origin: Origin? = null,
    val language: String? = null,
    val code: String = "",
) : Block

data class AttachmentBlock(
    override val key: Long,
    override val origin: Origin? = null,
    val attachmentId: String,
    val caption: String = "",
) : Block

data class DividerBlock(override val key: Long, override val origin: Origin? = null) : Block

/** Markdown the editor does not model, shown and edited as source and written back exactly as it is. */
data class RawBlock(override val key: Long, override val origin: Origin? = null, val markdown: String) : Block

/**
 * The result of parsing [text]: its blocks, plus the whitespace before the first and after the last. The
 * serializer compares edited blocks against [blocks] to decide which ones to write back verbatim.
 */
data class ParsedMarkdown(
    val text: String,
    val blocks: List<Block>,
    val leading: String = "",
    val trailing: String = "",
) {
    /** The document's line ending, used for regenerated blocks so that a CRLF entry stays CRLF. */
    val eol: String get() = if (text.contains("\r\n")) "\r\n" else "\n"

    /** The original block an edited block came from, or null for a block created in this session. */
    fun originalOf(block: Block): Block? = block.origin?.let { blocks.getOrNull(it.index) }
        ?.takeIf { it.origin == block.origin }

    fun isUntouched(block: Block): Boolean = originalOf(block) == block

    companion object {
        val Empty = ParsedMarkdown("", emptyList())
    }
}

/** The custom URI scheme attachments are referenced by (docs/DATA_MODEL.md). */
object AttachmentUri {
    const val PREFIX = "yantja://attachment/"

    fun of(attachmentId: String) = PREFIX + attachmentId

    fun idOf(destination: String): String? = destination.takeIf { it.startsWith(PREFIX) }
        ?.removePrefix(PREFIX)
        ?.takeIf { id -> id.isNotEmpty() && id.all { it.isLetterOrDigit() } }
}
