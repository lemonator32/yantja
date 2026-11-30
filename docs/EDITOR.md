# The editor

The entry editor is WYSIWYG: the user sees headings, bold text, checkboxes and photos, not Markdown syntax. Underneath, the entry is Markdown and nothing else ([DATA_MODEL.md](DATA_MODEL.md#markdown-conventions)).

This is the riskiest component in the project. The design below is built around that.

## Requirements

- Edit formatted text directly; no separate preview mode.
- Typing Markdown works as a shortcut: `# ` starts a heading, `- ` a list, `[] ` a checklist, `> ` a quote, `**word**` turns bold as the closing marker is typed.
- A toolbar above the keyboard for people who don't know Markdown.
- Inline photos, videos, audio and PDFs, movable and removable.
- Checklists that can be ticked while reading, without entering edit mode.
- Undo and redo.
- Works with hardware keyboards (Ctrl+B, Ctrl+I, Ctrl+Z…), IME composition (CJK, swipe typing), TalkBack and large fonts.
- Stays responsive on a 20,000-word entry with 100 photos.

## Supported formatting

| Block | Inline |
| --- | --- |
| Paragraph | Bold |
| Headings 1–6 | Italic |
| Bulleted list, numbered list (nested) | Strikethrough |
| Checklist | Inline code |
| Block quote | Link |
| Code block | |
| Horizontal rule | |
| Attachment (photo, video, audio, PDF) | |
| Table (display only at first; edited as source) | |

Anything else that appears in an imported entry — raw HTML, footnotes, an extension Yantja doesn't know — is kept as an opaque **raw block**: shown as monospaced source, editable as text, and written back exactly as it was read.

## The non-negotiable rule: stable round trips

> Opening an entry and saving it without changes must not change its Markdown.

Imported journals contain years of text Yantja did not write. An editor that silently normalises `*` to `-`, reflows lines or drops what it doesn't understand would corrupt that history on first open. So:

- If the user makes no edit, the editor writes nothing.
- If the user edits one block, only that block's Markdown is regenerated; untouched blocks are written back from their original source text.
- Regenerated Markdown uses one canonical style: ATX headings, `-` bullets, `**bold**`, `*italic*`, fenced code blocks.

## Design

### Document model

The editor works on a list of blocks, not on one giant string.

```kotlin
sealed interface Block {
    val id: BlockId          // stable for the editing session
    val source: String?      // original Markdown; null once the block has been edited
}

data class TextBlock(…, val style: TextStyle, val text: AnnotatedString, val indent: Int) : Block
//   TextStyle: Paragraph, Heading(level), Bullet, Numbered, Check(checked), Quote
data class CodeBlock(…, val language: String?, val code: String) : Block
data class AttachmentBlock(…, val attachmentId: String, val caption: String) : Block
data object DividerBlock : Block
data class RawBlock(…, val markdown: String) : Block
```

- **Parsing:** a Markdown parser produces an AST with source positions; top-level nodes become blocks, each remembering its exact source slice. Inline nodes become `AnnotatedString` spans.
- **Serializing:** each block emits its `source` if untouched, otherwise canonical Markdown.
- **Rendering:** a `LazyColumn` of blocks. Each `TextBlock` is its own text field, so only visible blocks are composed and a long entry stays fast. Attachment blocks are ordinary composables.

### What makes the block approach hard

Budget time for these; they are where block editors go wrong.

- **Crossing block boundaries.** Backspace at the start of a block merges it into the previous one; Enter splits; arrow keys move between fields; Enter on an empty list item ends the list.
- **Selection across blocks.** Selecting and copying text that spans several blocks. A first version may limit selection to one block plus a "select all" action, but say so in the release notes.
- **IME composition.** Never replace a field's text while the IME is composing; apply Markdown shortcuts only after composition commits.
- **Focus and scrolling.** Keeping the cursor above the keyboard as blocks grow and as images load and change height.
- **Undo.** Snapshots of the block list, coalesced by typing bursts.

### Behind an interface

The entry screen depends only on this:

```kotlin
interface EditorState {
    fun load(markdown: String)
    fun toMarkdown(): String
    val isDirty: StateFlow<Boolean>
    val activeFormats: StateFlow<Set<Format>>
    fun toggle(format: Format)
    fun insertAttachment(attachmentId: String)
    fun undo(); fun redo()
}
```

That keeps the implementation replaceable, and it lets the M1 plain-text field live on as a "Markdown source" mode that users can switch to at any time.

## As built (M2)

The decision below came out as option 4: a block editor on `BasicTextField`. Compose Rich Editor was not adopted, because a whole-document model cannot write untouched blocks back from their source, which the round-trip rule requires.

| Piece | Where |
| --- | --- |
| Block model, `RichText` (inline spans, no Compose dependency) | `core/markdown/Blocks.kt`, `RichText.kt` |
| Parser: commonmark-java with source spans; top-level nodes and list items become blocks | `core/markdown/MarkdownParser.kt` |
| Serializer: untouched blocks verbatim, separators reused between original neighbours, edited blocks canonical | `core/markdown/MarkdownSerializer.kt` |
| Editing rules: split, merge, shortcuts, toggles, paste, attachments, undo | `feature/editor/BlockEditor.kt` (implements `EditorState`) |
| Rendering: one row per block in a `LazyColumn`, reading and editing | `feature/editor/BlockEditorView.kt` |

How it meets the round-trip rule:

- **A block that would not survive regeneration becomes raw.** When parsing, each block's canonical Markdown is parsed again; if the model differs, the block is kept as a `RawBlock` instead. For a list, the whole list becomes raw, because its items depend on each other's indentation. So regenerating a block never changes what it means, and anything the editor cannot represent is still editable as source.
- **List items keep their marker and indentation.** An edited item is regenerated with its original marker character (`*`, `+`, `)`…), at its original column when that still nests the same way.
- **Line endings follow the document.** A CRLF entry gets CRLF in regenerated blocks.
- **Typed text is not reinterpreted.** Characters that would read as Markdown (`*`, `#` at line start, `2024.` at line start…) are escaped when a block is regenerated.

Behaviour worth knowing:

- Each text field shows an invisible zero-width space before its text, so that the soft keyboard has something to delete when Backspace is pressed at the start of a block. The editor never stores it.
- Markdown shortcuts run only after IME composition commits. Inline shortcuts (`**bold**`) do not apply inside code, raw source or links.
- Pasting text with line breaks reads it as Markdown and splits it into blocks.
- Selection is limited to one block (see "What makes the block approach hard"). The Markdown source mode, in the entry screen's menu, is the way to copy or edit across blocks.
- Existing entries open for reading; links open, checkboxes tick, and tapping text starts editing at that block. New entries open ready to type.

## Build or adopt

Decide in the first week of M2 with a spike, not by opinion.

1. Write the round-trip test suite first (next section). It is needed whichever way the decision goes.
2. Evaluate **Compose Rich Editor** (`com.mohamedrejeb.richeditor`), the most established Compose rich-text library, which can import and export Markdown. Check it against the suite, against inline attachments, checklists, IME behaviour and long documents.
3. If it passes with acceptable workarounds, wrap it behind `EditorState` and use it. If its Markdown conversion is lossy but its editing is good, it can still serve as the per-block text field inside the block model above.
4. Otherwise build the block editor described above on `BasicTextField`.

The working assumption is option 4 with the block model, because whole-document rich-text libraries generally cannot meet the stable round-trip rule or host arbitrary composables inline. The spike exists to test that assumption cheaply.

For parsing, prefer a parser that reports source offsets for every node, since the block model depends on slicing the original text: `org.jetbrains:markdown` and commonmark-java (with source spans enabled) both do.

## Tests

`core/markdown` gets a fixture directory of Markdown files, each a small document exercising one construct or one awkward combination. Three properties are checked for every fixture:

1. **Identity:** `serialize(parse(md)) == md`.
2. **Edit locality:** editing block *n* leaves the serialized text of every other block unchanged.
3. **Canonical stability:** for regenerated blocks, `serialize(parse(canonical)) == canonical`.

Fixtures must include: nested and mixed lists, lists with blank lines between items, checklists, hard line breaks, emphasis with underscores and asterisks, escaped characters, links with titles, images mid-paragraph, fenced and indented code, tables, raw HTML, Windows line endings, trailing whitespace, emoji and right-to-left text, and several real entries taken from a Day One export after conversion.

Editing behaviour (split, merge, shortcuts, toolbar) is covered by Compose UI tests against `EditorState`.
