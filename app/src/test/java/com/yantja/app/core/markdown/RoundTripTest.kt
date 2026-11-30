package com.yantja.app.core.markdown

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The round-trip properties from docs/EDITOR.md, checked against every fixture in `resources/markdown`, each in
 * its original form and with Windows line endings.
 */
class RoundTripTest {
    private val fixtures: List<Pair<String, String>> by lazy {
        val dir = File(requireNotNull(javaClass.getResource("/markdown")) { "fixtures missing" }.toURI())
        dir.listFiles { f -> f.extension == "md" }!!.sortedBy { it.name }.flatMap { file ->
            val text = file.readText()
            check('\r' !in text) { "${file.name}: write fixtures with LF; the CRLF variant is generated" }
            listOf(file.name to text, "${file.name} (CRLF)" to text.replace("\n", "\r\n"))
        }.also { assertTrue("expected fixtures", it.size >= 20) }
    }

    @Test
    fun identity_unchangedDocumentSerializesToItsInput() {
        for ((name, markdown) in fixtures) {
            val parsed = MarkdownParser().parse(markdown)
            assertEquals(name, markdown, MarkdownSerializer.serialize(parsed.blocks, parsed))
            // The same blocks as fresh copies, not the same list instance, take the per-block path.
            assertEquals(name, markdown, MarkdownSerializer.serialize(parsed.blocks.map { it.copied() }, parsed))
        }
    }

    @Test
    fun editLocality_editingOneBlockLeavesEveryOtherBlockUnchanged() {
        for ((name, markdown) in fixtures) {
            val parsed = MarkdownParser().parse(markdown)
            parsed.blocks.forEachIndexed { n, block ->
                val edited = edit(block) ?: return@forEachIndexed
                val blocks = parsed.blocks.toMutableList().also { it[n] = edited }
                val output = MarkdownSerializer.serialize(blocks, parsed)
                val reparsed = MarkdownParser().parse(output)
                val where = "$name, editing block $n"
                assertEquals("$where\n$output", parsed.blocks.size, reparsed.blocks.size)
                parsed.blocks.indices.filter { it != n }.forEach { i ->
                    assertEquals(
                        "$where: block $i\n$output",
                        parsed.blocks[i].origin!!.source,
                        reparsed.blocks[i].origin!!.source,
                    )
                }
                assertEquals("$where\n$output", model(edited), model(reparsed.blocks[n]))
            }
        }
    }

    @Test
    fun canonicalStability_regeneratingEveryBlockKeepsTheModel() {
        for ((name, markdown) in fixtures) {
            val parsed = MarkdownParser().parse(markdown)
            // With origins removed every block counts as new and is written in canonical form.
            val fresh = parsed.blocks.map { it.withoutOrigin() }
            val canonical = MarkdownSerializer.serialize(fresh, parsed)
            val reparsed = MarkdownParser().parse(canonical)
            assertEquals("$name\n$canonical", parsed.blocks.map(::model), reparsed.blocks.map(::model))
            // And the canonical text is a fixed point.
            val again = MarkdownSerializer.serialize(reparsed.blocks.map { it.withoutOrigin() }, reparsed)
            assertEquals(name, canonical, again)
        }
    }

    @Test
    fun noEdit_writesNothing_evenForAnEmptyDocument() {
        for (markdown in listOf("", "\n", "  \n\n", "x")) {
            val parsed = MarkdownParser().parse(markdown)
            assertEquals(markdown, MarkdownSerializer.serialize(parsed.blocks, parsed))
        }
    }

    /** A typical edit for each kind of block, or null for blocks the test does not edit. */
    private fun edit(block: Block): Block? = when (block) {
        is TextBlock -> block.copy(text = block.text.edit(block.text.text + " edited"))
        is CodeBlock -> block.copy(code = block.code + "\nedited")
        is AttachmentBlock -> block.copy(caption = block.caption + " edited")
        is DividerBlock, is RawBlock -> null
    }

    private fun Block.copied(): Block = when (this) {
        is TextBlock -> copy()
        is CodeBlock -> copy()
        is AttachmentBlock -> copy()
        is DividerBlock -> copy()
        is RawBlock -> copy()
    }

    private fun Block.withoutOrigin(): Block = when (this) {
        is TextBlock -> copy(origin = null)
        is CodeBlock -> copy(origin = null)
        is AttachmentBlock -> copy(origin = null)
        is DividerBlock -> copy(origin = null)
        is RawBlock -> copy(origin = null)
    }

    /** A block with its session identity removed, for comparing what it means. */
    private fun model(block: Block): Block = when (block) {
        is TextBlock -> block.copy(key = 0, origin = null)
        is CodeBlock -> block.copy(key = 0, origin = null)
        is AttachmentBlock -> block.copy(key = 0, origin = null)
        is DividerBlock -> block.copy(key = 0, origin = null)
        is RawBlock -> block.copy(key = 0, origin = null)
    }
}
