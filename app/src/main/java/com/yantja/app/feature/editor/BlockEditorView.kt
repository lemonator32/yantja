package com.yantja.app.feature.editor

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material3.Checkbox
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil3.compose.AsyncImage
import com.yantja.app.R
import com.yantja.app.core.markdown.AttachmentBlock
import com.yantja.app.core.markdown.Block
import com.yantja.app.core.markdown.BlockStyle
import com.yantja.app.core.markdown.CodeBlock
import com.yantja.app.core.markdown.DividerBlock
import com.yantja.app.core.markdown.RawBlock
import com.yantja.app.core.markdown.TextBlock
import com.yantja.app.core.model.Attachment
import com.yantja.app.core.model.AttachmentKind
import com.yantja.app.core.ui.rememberMediaFile

/** What the editor needs from the screen around it. */
class BlockEditorCallbacks(
    val onOpenPhoto: (attachmentId: String) -> Unit = {},
    /** Reading mode only: the user tapped a block to start editing it. */
    val onEditAt: (key: Long) -> Unit = {},
    /** A link to another entry, `yantja://entry/<id>`. */
    val onOpenEntry: (entryId: String) -> Unit = {},
)

/**
 * The entry body as rows of a lazy list, so only visible blocks are composed (docs/EDITOR.md, "Rendering").
 * With [editable] false it renders for reading: text is static, links open, checkboxes still tick.
 */
fun LazyListScope.blockEditorItems(
    editor: BlockEditor,
    blocks: List<Block>,
    attachments: Map<String, Attachment>,
    styles: EditorStyles,
    editable: Boolean,
    callbacks: BlockEditorCallbacks,
) {
    items(blocks, key = { it.key }, contentType = { it::class }) { block ->
        val numbering = remember(block) { listMarker(block) }
        BlockRow(editor, block, numbering, blocks.size == 1, attachments, styles, editable, callbacks)
    }
}

/** Scrolls the block a focus request targets into view, so that the lazy list composes it and it can take focus. */
@Composable
fun FocusScroller(editor: BlockEditor, blocks: List<Block>, listState: LazyListState, firstBlockIndex: Int) {
    val request by editor.focusRequest.collectAsStateWithLifecycle()
    LaunchedEffect(request?.id) {
        val target = request ?: return@LaunchedEffect
        val index = blocks.indexOfFirst { it.key == target.caret.key }
        if (index < 0) return@LaunchedEffect
        val listIndex = firstBlockIndex + index
        val visible = listState.layoutInfo.visibleItemsInfo.any { it.index == listIndex }
        if (!visible) listState.animateScrollToItem(listIndex)
    }
}

@Composable
private fun BlockRow(
    editor: BlockEditor,
    block: Block,
    marker: String?,
    onlyBlock: Boolean,
    attachments: Map<String, Attachment>,
    styles: EditorStyles,
    editable: Boolean,
    callbacks: BlockEditorCallbacks,
) {
    val padding = Modifier.padding(horizontal = 16.dp, vertical = 4.dp)
    when (block) {
        is TextBlock -> TextBlockRow(editor, block, marker, onlyBlock, styles, editable, callbacks, padding)
        is CodeBlock -> Surface(
            color = styles.codeBackground,
            shape = RoundedCornerShape(8.dp),
            modifier = padding.fillMaxWidth(),
        ) {
            BlockField(
                editor = editor,
                key = block.key,
                text = AnnotatedString(block.code),
                style = styles.typography.bodyMedium.merge(monospaceStyle).copy(color = styles.text),
                editable = editable,
                onTap = { callbacks.onEditAt(block.key) },
                modifier = Modifier.padding(12.dp),
            )
        }
        is RawBlock -> BlockField(
            editor = editor,
            key = block.key,
            text = AnnotatedString(block.markdown),
            style = styles.typography.bodyMedium.merge(monospaceStyle).copy(color = styles.muted),
            editable = editable,
            onTap = { callbacks.onEditAt(block.key) },
            modifier = padding.fillMaxWidth(),
        )
        is DividerBlock -> HorizontalDivider(padding.padding(vertical = 12.dp))
        is AttachmentBlock -> AttachmentRow(
            editor,
            block,
            attachments[block.attachmentId],
            editable,
            callbacks,
            padding,
        )
    }
}

@Composable
private fun TextBlockRow(
    editor: BlockEditor,
    block: TextBlock,
    marker: String?,
    onlyBlock: Boolean,
    styles: EditorStyles,
    editable: Boolean,
    callbacks: BlockEditorCallbacks,
    modifier: Modifier,
) {
    val textStyle = styles.textStyleFor(block.style)
    val uriHandler = LocalUriHandler.current
    val openLink: (String) -> Unit = { url ->
        val entryId = url.removePrefix(ENTRY_URI).takeIf { url.startsWith(ENTRY_URI) }
        if (entryId != null) callbacks.onOpenEntry(entryId) else runCatching { uriHandler.openUri(url) }
    }
    val annotated = remember(block.text, styles, editable) {
        styles.annotate(block.text, linkHandler = if (editable) null else openLink)
    }
    val indent = (block.indent * 24).dp
    val quoteBar = styles.quoteBar
    Row(
        modifier
            .fillMaxWidth()
            .padding(start = indent)
            .then(
                if (block.style == BlockStyle.Quote) {
                    Modifier.drawBehind {
                        drawLine(quoteBar, Offset(0f, 0f), Offset(0f, size.height), strokeWidth = 3.dp.toPx())
                    }.padding(start = 12.dp)
                } else {
                    Modifier
                },
            ),
        verticalAlignment = Alignment.Top,
    ) {
        when (val style = block.style) {
            is BlockStyle.Check -> {
                val label = stringResource(if (style.checked) R.string.editor_uncheck else R.string.editor_check)
                Checkbox(
                    checked = style.checked,
                    onCheckedChange = { editor.setChecked(block.key, it) },
                    modifier = Modifier.semantics { contentDescription = label },
                )
            }
            is BlockStyle.Bullet, is BlockStyle.Numbered -> BasicText(
                text = marker.orEmpty(),
                style = textStyle.copy(color = styles.muted),
                modifier = Modifier.widthIn(min = 24.dp).padding(end = 4.dp),
            )
            else -> Unit
        }
        BlockField(
            editor = editor,
            key = block.key,
            text = annotated,
            style = textStyle,
            editable = editable,
            onTap = { callbacks.onEditAt(block.key) },
            modifier = Modifier
                .weight(1f)
                .align(Alignment.CenterVertically),
            placeholder = if (onlyBlock && block.style == BlockStyle.Paragraph) {
                stringResource(R.string.entry_body_placeholder)
            } else {
                null
            },
        )
    }
}

/**
 * One block's text field. The text is shown after an invisible [SENTINEL] so that Backspace at the start of the
 * block deletes something the editor can see; soft keyboards send nothing at all for a Backspace with nothing
 * before the caret. The sentinel never reaches the model and the caret is kept after it.
 */
@Composable
private fun BlockField(
    editor: BlockEditor,
    key: Long,
    text: AnnotatedString,
    style: TextStyle,
    editable: Boolean,
    onTap: () -> Unit,
    modifier: Modifier = Modifier,
    placeholder: String? = null,
) {
    if (!editable) {
        // Plain text for reading; a tap starts editing at this block. Links inside it handle their own taps.
        BasicText(
            text = text,
            style = style,
            modifier = modifier
                .fillMaxWidth()
                .heightIn(min = 24.dp)
                .clickable(onClick = onTap),
        )
        return
    }
    val focusRequester = remember { FocusRequester() }
    var selection by remember { mutableStateOf(TextRange(text.length)) }
    var composition by remember { mutableStateOf<TextRange?>(null) }
    val shown = remember(text) {
        buildAnnotatedString {
            append(SENTINEL)
            append(text)
        }
    }
    val value = TextFieldValue(
        annotatedString = shown,
        selection = selection.shifted(1).coerceIn(1, shown.length),
        composition = composition?.shifted(1)?.takeIf { it.max <= shown.length && it.min >= 1 },
    )

    val request by editor.focusRequest.collectAsStateWithLifecycle()
    LaunchedEffect(request?.id) {
        val target = request ?: return@LaunchedEffect
        if (target.caret.key != key) return@LaunchedEffect
        selection = TextRange(target.caret.start, target.caret.end).coerceIn(0, text.length)
        composition = null
        focusRequester.requestFocus()
        editor.consumeFocusRequest(target.id)
    }

    val label = stringResource(R.string.entry_body_label)
    BasicTextField(
        value = value,
        onValueChange = { next ->
            if (!next.text.startsWith(SENTINEL) && next.text == text.text) {
                // Only the sentinel went: Backspace at the start of the block.
                selection = TextRange(0)
                composition = null
                editor.onBackspaceAtStart(key)
                return@BasicTextField
            }
            // Select-all and paste replaces the sentinel too; then all of the new text is content.
            val offset = if (next.text.startsWith(SENTINEL)) 1 else 0
            val raw = next.text.substring(offset)
            val sel = next.selection.shifted(-offset).coerceIn(0, raw.length)
            selection = sel
            composition = next.composition?.shifted(-offset)
            editor.onTextChange(key, raw, sel.min, sel.max, composing = next.composition != null)
            // A shortcut or a split moves the caret; take it now rather than a frame later.
            editor.focusRequest.value?.takeIf { it.caret.key == key }?.let { target ->
                selection = TextRange(target.caret.start, target.caret.end)
                composition = null
                editor.consumeFocusRequest(target.id)
            }
        },
        textStyle = style,
        cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
        modifier = modifier
            .fillMaxWidth()
            .focusRequester(focusRequester)
            .onFocusChanged { if (it.isFocused) editor.onSelection(key, selection.min, selection.max) }
            .onPreviewKeyEvent { event ->
                if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                handleKey(editor, key, event.key, event.isCtrlPressed, event.isShiftPressed, selection, text.length)
            }
            .semantics { contentDescription = label },
        decorationBox = { inner ->
            Box {
                if (placeholder != null && text.isEmpty()) {
                    BasicText(placeholder, style = style.copy(color = MaterialTheme.colorScheme.onSurfaceVariant))
                }
                inner()
            }
        },
    )
}

/** Hardware keyboard shortcuts and moving between blocks. Returns true when the key was handled. */
private fun handleKey(
    editor: BlockEditor,
    key: Long,
    pressed: Key,
    ctrl: Boolean,
    shift: Boolean,
    selection: TextRange,
    length: Int,
): Boolean {
    if (ctrl) {
        when (pressed) {
            Key.B -> editor.toggle(Format.Bold)
            Key.I -> editor.toggle(Format.Italic)
            Key.Z -> if (shift) editor.redo() else editor.undo()
            Key.Y -> editor.redo()
            else -> return false
        }
        return true
    }
    return when {
        pressed == Key.Tab -> {
            editor.indent(if (shift) -1 else 1)
            true
        }
        pressed == Key.DirectionUp && selection.collapsed && selection.min == 0 -> editor.focusPrevious(key)
        pressed == Key.DirectionDown && selection.collapsed && selection.max == length -> editor.focusNext(key)
        else -> false
    }
}

@Composable
private fun AttachmentRow(
    editor: BlockEditor,
    block: AttachmentBlock,
    attachment: Attachment?,
    editable: Boolean,
    callbacks: BlockEditorCallbacks,
    modifier: Modifier,
) {
    val description = block.caption.ifBlank { stringResource(R.string.editor_photo) }
    Column(modifier.fillMaxWidth()) {
        Box {
            val media = attachment?.media
            val shape = RoundedCornerShape(8.dp)
            if (attachment != null && attachment.kind != AttachmentKind.Photo) {
                MediaAttachmentCard(attachment, block.caption)
            } else if (media != null) {
                AsyncImage(
                    model = rememberMediaFile(media),
                    contentDescription = description,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier
                        .fillMaxWidth()
                        .aspectRatio((attachment.aspectRatio ?: (4f / 3f)).coerceIn(0.5f, 2.5f))
                        .clip(shape)
                        .background(MaterialTheme.colorScheme.surfaceVariant)
                        .clickable { callbacks.onOpenPhoto(block.attachmentId) },
                )
            } else {
                // Not imported, or the row is still being written.
                Box(
                    Modifier
                        .fillMaxWidth()
                        .aspectRatio(4f / 3f)
                        .clip(shape)
                        .border(1.dp, MaterialTheme.colorScheme.outlineVariant, shape)
                        .semantics { contentDescription = description },
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        stringResource(
                            if (attachment == null) R.string.editor_photo_loading else R.string.editor_photo_missing,
                        ),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            if (editable) {
                Row(
                    Modifier
                        .align(Alignment.TopEnd)
                        .padding(4.dp),
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    OverlayButton(Icons.Filled.KeyboardArrowUp, stringResource(R.string.editor_move_up)) {
                        editor.moveBlock(block.key, -1)
                    }
                    OverlayButton(Icons.Filled.KeyboardArrowDown, stringResource(R.string.editor_move_down)) {
                        editor.moveBlock(block.key, 1)
                    }
                    OverlayButton(Icons.Filled.Close, stringResource(R.string.editor_remove_photo)) {
                        editor.removeBlock(block.key)
                    }
                }
            }
        }
        if (block.caption.isNotBlank()) {
            Text(
                block.caption,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 4.dp),
            )
        }
    }
}

@Composable
private fun OverlayButton(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    description: String,
    onClick: () -> Unit,
) {
    Surface(
        shape = RoundedCornerShape(50),
        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.85f),
    ) {
        IconButton(onClick = onClick, modifier = Modifier.size(48.dp)) {
            Icon(icon, contentDescription = description)
        }
    }
}

/** The bullet or number shown before a list item. Numbers come from the item, as written. */
private fun listMarker(block: Block): String? {
    val text = block as? TextBlock ?: return null
    return when (val style = text.style) {
        is BlockStyle.Bullet -> if (text.indent % 2 == 0) "•" else "◦"
        is BlockStyle.Numbered -> "${style.number}${style.delimiter}"
        else -> null
    }
}

private const val SENTINEL = "​"
private const val ENTRY_URI = "yantja://entry/"

private fun TextRange.shifted(by: Int) = TextRange(start + by, end + by)

private fun TextRange.coerceIn(min: Int, max: Int) = TextRange(start.coerceIn(min, max), end.coerceIn(min, max))
