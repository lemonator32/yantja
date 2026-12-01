package com.yantja.app.core.markdown

/** Plain-text views of an entry's Markdown body. */
object MarkdownText {
    const val PREVIEW_LENGTH = 200

    private val thematicBreak = Regex("""^\s{0,3}([-*_])(\s*\1){2,}\s*$""")
    private val fence = Regex("""^\s{0,3}(```|~~~).*$""")
    private val blockPrefix = Regex("""^\s*(?:>\s?)*\s*(?:#{1,6}\s+|[-*+]\s+|\d{1,9}[.)]\s+)?(?:\[[ xX]]\s+)?""")
    private val image = Regex("""!\[[^\]]*]\([^)]*\)""")
    private val link = Regex("""\[([^\]]*)]\([^)]*\)""")
    private val strongOrStrike = Regex("""\*\*|__|~~|`""")

    // A lone * or _ only counts as emphasis at a word edge, so snake_case and "2 * 3" survive.
    private val emphasis = Regex("""(?<![\w*])[*_](?=\S)|(?<=\S)[*_](?![\w*])""")
    private val whitespace = Regex("""\s+""")

    /**
     * All of [markdown]'s text with the syntax removed, on one line. Images and their attachment URIs go entirely
     * and links keep only their text, so searching for "yantja" or "attachment" does not match every photo entry.
     */
    fun plainText(markdown: String): String = markdown.lineSequence()
        .filterNot { thematicBreak.matches(it) || fence.matches(it) }
        .map { it.replaceFirst(blockPrefix, "") }
        .joinToString("\n")
        .replace(image, "")
        .replace(link, "$1")
        .replace(strongOrStrike, "")
        .replace(emphasis, "")
        .replace(whitespace, " ")
        .trim()

    /** The first [PREVIEW_LENGTH] characters of [plainText]. */
    fun preview(markdown: String): String {
        val text = plainText(markdown)
        return if (text.length <= PREVIEW_LENGTH) text else text.take(PREVIEW_LENGTH).trimEnd() + "…"
    }
}
