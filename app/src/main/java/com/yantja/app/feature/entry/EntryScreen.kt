package com.yantja.app.feature.entry

import android.content.ActivityNotFoundException
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Place
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.InputChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.yantja.app.R
import com.yantja.app.core.markdown.Block
import com.yantja.app.core.markdown.TextBlock
import com.yantja.app.core.model.AttachmentKind
import com.yantja.app.core.model.Location
import com.yantja.app.core.model.Tag
import com.yantja.app.core.ui.CenteredMessage
import com.yantja.app.core.ui.Formatting
import com.yantja.app.core.ui.JournalColorDot
import com.yantja.app.core.ui.currentLocale
import com.yantja.app.feature.editor.BlockEditor
import com.yantja.app.feature.editor.BlockEditorCallbacks
import com.yantja.app.feature.editor.FocusScroller
import com.yantja.app.feature.editor.FormattingToolbar
import com.yantja.app.feature.editor.blockEditorItems
import com.yantja.app.feature.editor.rememberEditorStyles
import java.io.File
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.util.UUID

@Composable
fun EntryRoute(
    onBack: () -> Unit,
    onOpenEntry: (String) -> Unit = {},
    onExportEntry: (String) -> Unit = {},
    onShareEntry: (String) -> Unit = {},
    viewModel: EntryViewModel = hiltViewModel(),
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    // Leaving the app (home, a phone call, the recents screen) writes what is pending straight away.
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { viewModel.flush() }
    val state = uiState
    if (state is EntryUiState.Editing && state.trashed) {
        LaunchedEffect(Unit) { onBack() }
    }

    val context = LocalContext.current
    val pickPhotos = rememberLauncherForActivityResult(ActivityResultContracts.PickMultipleVisualMedia()) { uris ->
        viewModel.addPhotos(uris)
    }
    var cameraFile by rememberSaveable { mutableStateOf<String?>(null) }
    val takePhoto = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { saved ->
        val file = cameraFile?.let(::File)
        cameraFile = null
        if (file == null) return@rememberLauncherForActivityResult
        if (saved && file.length() > 0) {
            viewModel.addPhotos(listOf(Uri.fromFile(file))) { file.delete() }
        } else {
            file.delete()
        }
    }

    EntryScreen(
        uiState = state,
        editor = viewModel.editor,
        actions = EntryActions(
            onBack = onBack,
            onBodyChange = viewModel::onBodyChange,
            onUndo = viewModel::undo,
            onRedo = viewModel::redo,
            onSetMode = viewModel::setMode,
            onToggleFavorite = viewModel::toggleFavorite,
            onMoveToTrash = viewModel::moveToTrash,
            onSetDate = viewModel::setDate,
            onSetTime = viewModel::setTime,
            onSetTimeZone = viewModel::setTimeZone,
            onSetAllDay = viewModel::setAllDay,
            onSetJournal = viewModel::setJournal,
            onAddTag = viewModel::addTag,
            onRemoveTag = viewModel::removeTag,
            onSetLocation = viewModel::setLocation,
            onAcceptPhotoSuggestion = viewModel::acceptPhotoSuggestion,
            onDismissPhotoSuggestion = viewModel::dismissPhotoSuggestion,
            onAddPhotos = {
                pickPhotos.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
            },
            onTakePhoto = {
                val dir = File(context.cacheDir, "camera").apply { mkdirs() }
                val file = File(dir, "${UUID.randomUUID()}.jpg")
                cameraFile = file.path
                val uri = FileProvider.getUriForFile(context, "${context.packageName}.files", file)
                try {
                    takePhoto.launch(uri)
                } catch (_: ActivityNotFoundException) {
                    cameraFile = null
                    viewModel.showMessage(EntryMessage.CameraUnavailable)
                }
            },
            onMessageShown = viewModel::messageShown,
            onOpenEntry = onOpenEntry,
            onExport = {
                // Pending text is written first, so the export has the latest version.
                viewModel.flush()
                (state as? EntryUiState.Editing)?.entry?.id?.let(onExportEntry)
            },
            onShare = {
                viewModel.flush()
                (state as? EntryUiState.Editing)?.entry?.id?.let(onShareEntry)
            },
        ),
    )
}

/** Everything the entry screen can ask for, bundled to keep the composable signatures readable. */
data class EntryActions(
    val onBack: () -> Unit = {},
    val onBodyChange: (String) -> Unit = {},
    val onUndo: () -> Unit = {},
    val onRedo: () -> Unit = {},
    val onSetMode: (EditorMode) -> Unit = {},
    val onToggleFavorite: () -> Unit = {},
    val onMoveToTrash: () -> Unit = {},
    val onSetDate: (LocalDate) -> Unit = {},
    val onSetTime: (LocalTime) -> Unit = {},
    val onSetTimeZone: (ZoneId) -> Unit = {},
    val onSetAllDay: (Boolean) -> Unit = {},
    val onSetJournal: (String) -> Unit = {},
    val onAddTag: (String) -> Unit = {},
    val onRemoveTag: (Tag) -> Unit = {},
    val onSetLocation: (Location?) -> Unit = {},
    val onAcceptPhotoSuggestion: () -> Unit = {},
    val onDismissPhotoSuggestion: () -> Unit = {},
    val onAddPhotos: () -> Unit = {},
    val onTakePhoto: () -> Unit = {},
    val onMessageShown: () -> Unit = {},
    val onOpenEntry: (String) -> Unit = {},
    val onExport: () -> Unit = {},
    val onShare: () -> Unit = {},
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun EntryScreen(uiState: EntryUiState, editor: BlockEditor, actions: EntryActions, modifier: Modifier = Modifier) {
    val editing = uiState as? EntryUiState.Editing
    val snackbar = remember { SnackbarHostState() }
    val messageText = editing?.message?.let {
        stringResource(
            when (it) {
                EntryMessage.PhotoFailed -> R.string.entry_photo_failed
                EntryMessage.CameraUnavailable -> R.string.entry_camera_unavailable
            },
        )
    }
    LaunchedEffect(editing?.message) {
        if (messageText != null) {
            snackbar.showSnackbar(messageText)
            actions.onMessageShown()
        }
    }
    Scaffold(
        modifier = modifier,
        snackbarHost = { SnackbarHost(snackbar) },
        topBar = {
            TopAppBar(
                title = {},
                navigationIcon = {
                    IconButton(onClick = actions.onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.action_back))
                    }
                },
                actions = { if (editing != null) EntryTopBarActions(editing, actions) },
            )
        },
    ) { padding ->
        when (uiState) {
            EntryUiState.Loading -> Box(Modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.Center) {
                CircularProgressIndicator()
            }
            EntryUiState.NotFound -> CenteredMessage(
                body = stringResource(R.string.entry_not_found),
                modifier = Modifier.padding(padding),
            )
            is EntryUiState.Editing -> EntryEditor(uiState, editor, actions, Modifier.padding(padding))
        }
    }
}

@Composable
private fun EntryTopBarActions(state: EntryUiState.Editing, actions: EntryActions) {
    if (state.mode == EditorMode.Read) {
        TextButton(onClick = { actions.onSetMode(EditorMode.Rich) }) { Text(stringResource(R.string.entry_edit)) }
    } else {
        TextButton(onClick = actions.onUndo, enabled = state.canUndo) { Text(stringResource(R.string.entry_undo)) }
        TextButton(onClick = actions.onRedo, enabled = state.canRedo) { Text(stringResource(R.string.entry_redo)) }
    }
    IconButton(onClick = actions.onToggleFavorite) {
        // The core icon set has no outlined star, so the state shows through tint and the description.
        val favorite = state.entry.isFavorite
        Icon(
            Icons.Filled.Star,
            stringResource(if (favorite) R.string.entry_favorite_remove else R.string.entry_favorite_add),
            tint = if (favorite) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant,
        )
    }
    var menuOpen by remember { mutableStateOf(false) }
    IconButton(onClick = { menuOpen = true }) { Icon(Icons.Filled.MoreVert, stringResource(R.string.entry_more)) }
    DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
        if (state.mode != EditorMode.Read) {
            DropdownMenuItem(
                text = { Text(stringResource(R.string.entry_done)) },
                onClick = {
                    menuOpen = false
                    actions.onSetMode(EditorMode.Read)
                },
            )
        }
        val source = state.mode == EditorMode.Source
        DropdownMenuItem(
            text = { Text(stringResource(if (source) R.string.entry_rich_mode else R.string.entry_source_mode)) },
            onClick = {
                menuOpen = false
                actions.onSetMode(if (source) EditorMode.Rich else EditorMode.Source)
            },
        )
        if (!state.entry.isDraft) {
            DropdownMenuItem(
                text = { Text(stringResource(R.string.share_entry)) },
                onClick = {
                    menuOpen = false
                    actions.onShare()
                },
            )
            DropdownMenuItem(
                text = { Text(stringResource(R.string.export_entry)) },
                onClick = {
                    menuOpen = false
                    actions.onExport()
                },
            )
        }
        DropdownMenuItem(
            text = { Text(stringResource(R.string.entry_delete)) },
            onClick = {
                menuOpen = false
                actions.onMoveToTrash()
            },
        )
    }
}

private enum class MetadataDialog { Date, Time, TimeZone, Journal, Tag, Link, Location }

@Composable
private fun EntryEditor(state: EntryUiState.Editing, editor: BlockEditor, actions: EntryActions, modifier: Modifier) {
    val entry = state.entry
    var dialog by rememberSaveable { mutableStateOf<MetadataDialog?>(null) }
    var viewerStart by rememberSaveable { mutableStateOf<String?>(null) }
    val blocks by editor.blocks.collectAsStateWithLifecycle()
    val active by editor.activeFormats.collectAsStateWithLifecycle()
    val styles = rememberEditorStyles()
    val listState = rememberLazyListState()
    val editable = state.mode == EditorMode.Rich
    // Rows before the first block: metadata, the photo suggestion, the divider, and the progress bar slot.
    val headerRows = 4

    Column(modifier.fillMaxSize().imePadding()) {
        if (state.mode == EditorMode.Source) {
            SourceEditor(state, actions, Modifier.weight(1f)) { dialog = it }
        } else {
            FocusScroller(editor, blocks, listState, headerRows)
            LazyColumn(state = listState, modifier = Modifier.weight(1f).fillMaxWidth()) {
                item(key = "metadata", contentType = "metadata") { EntryMetadata(state, actions) { dialog = it } }
                item(key = "suggestion", contentType = "suggestion") { PhotoSuggestionCard(state, actions) }
                item(key = "divider", contentType = "divider") { HorizontalDivider(Modifier.padding(top = 8.dp)) }
                item(key = "progress", contentType = "progress") {
                    if (state.addingPhotos) {
                        LinearProgressIndicator(
                            Modifier
                                .fillMaxWidth()
                                .semantics { contentDescription = "" },
                        )
                    }
                }
                if (isEmptyDocument(blocks) && !editable) {
                    item(key = "placeholder") {
                        Text(
                            stringResource(R.string.entry_body_placeholder),
                            style = MaterialTheme.typography.bodyLarge,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { actions.onSetMode(EditorMode.Rich) }
                                .padding(16.dp),
                        )
                    }
                }
                blockEditorItems(
                    editor = editor,
                    blocks = blocks,
                    attachments = state.attachments,
                    styles = styles,
                    editable = editable,
                    callbacks = BlockEditorCallbacks(
                        onOpenPhoto = { viewerStart = it },
                        onEditAt = { key ->
                            actions.onSetMode(EditorMode.Rich)
                            editor.focus(key)
                        },
                        onOpenEntry = actions.onOpenEntry,
                    ),
                )
                // Space below the last block; tapping it continues writing at the end.
                item(key = "tail", contentType = "tail") {
                    Spacer(
                        Modifier
                            .fillMaxWidth()
                            .heightIn(min = 160.dp)
                            .clickable(enabled = editable || isEmptyDocument(blocks)) {
                                actions.onSetMode(EditorMode.Rich)
                                editor.focusEnd()
                            },
                    )
                }
            }
            if (editable) {
                FormattingToolbar(
                    active = active,
                    onToggle = editor::toggle,
                    onLink = { dialog = MetadataDialog.Link },
                    onDivider = editor::insertDivider,
                    onIndent = editor::indent,
                    onAddPhoto = actions.onAddPhotos,
                    onTakePhoto = actions.onTakePhoto,
                )
            }
            // A new entry opens with the keyboard up.
            LaunchedEffect(Unit) { if (editable && isEmptyDocument(blocks)) editor.focusEnd() }
        }
    }

    viewerStart?.let { start ->
        val photos = remember(blocks, state.attachments) {
            editor.attachmentIds().mapNotNull { state.attachments[it] }
                .filter { it.kind == AttachmentKind.Photo && !it.isMissing }
        }
        PhotoViewer(photos = photos, startId = start, onDismiss = { viewerStart = null })
    }

    MetadataDialogs(dialog, state, actions, editor) { dialog = null }
}

/** Offers what an added photo says about where and when it was taken. */
@Composable
private fun PhotoSuggestionCard(state: EntryUiState.Editing, actions: EntryActions) {
    val suggestion = state.photoSuggestion ?: return
    val locale = currentLocale()
    val text = when {
        suggestion.location != null && suggestion.date != null -> stringResource(
            R.string.photo_suggest_both,
            Formatting.longDate(suggestion.date, locale),
        )
        suggestion.date != null -> stringResource(
            R.string.photo_suggest_date,
            Formatting.longDate(suggestion.date, locale),
        )
        else -> stringResource(R.string.photo_suggest_location)
    }
    OutlinedCard(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
        Column(Modifier.padding(start = 16.dp, end = 8.dp, top = 12.dp)) {
            Text(text, style = MaterialTheme.typography.bodyMedium)
            Row(Modifier.align(Alignment.End)) {
                TextButton(
                    onClick = actions.onDismissPhotoSuggestion,
                ) { Text(stringResource(R.string.photo_suggest_dismiss)) }
                TextButton(
                    onClick = actions.onAcceptPhotoSuggestion,
                ) { Text(stringResource(R.string.photo_suggest_accept)) }
            }
        }
    }
}

private fun isEmptyDocument(blocks: List<Block>) = blocks.size == 1 && (blocks[0] as? TextBlock)?.text?.length == 0

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun EntryMetadata(state: EntryUiState.Editing, actions: EntryActions, openDialog: (MetadataDialog) -> Unit) {
    val entry = state.entry
    val locale = currentLocale()
    Column {
        FlowRow(
            modifier = Modifier.padding(horizontal = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            AssistChip(
                onClick = { openDialog(MetadataDialog.Date) },
                label = { Text(Formatting.longDate(entry.localDate, locale)) },
            )
            if (!entry.isAllDay) {
                AssistChip(
                    onClick = { openDialog(MetadataDialog.Time) },
                    label = { Text(Formatting.shortTime(entry.entryAt, entry.timeZone, locale)) },
                )
            }
            FilterChip(
                selected = entry.isAllDay,
                onClick = { actions.onSetAllDay(!entry.isAllDay) },
                label = { Text(stringResource(R.string.entry_all_day)) },
            )
            AssistChip(
                onClick = { openDialog(MetadataDialog.TimeZone) },
                label = { Text(Formatting.timeZone(entry.timeZone, entry.entryAt, locale)) },
            )
            AssistChip(
                onClick = { openDialog(MetadataDialog.Journal) },
                label = { Text(state.journal?.name.orEmpty()) },
                leadingIcon = { state.journal?.let { JournalColorDot(it.color) } },
            )
            val place = entry.location?.let { Formatting.place(it, locale) }
            AssistChip(
                onClick = { openDialog(MetadataDialog.Location) },
                label = { Text(place ?: stringResource(R.string.location_add)) },
                leadingIcon = { Icon(Icons.Filled.Place, contentDescription = null) },
            )
        }
        FlowRow(
            modifier = Modifier.padding(horizontal = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            entry.tags.forEach { tag ->
                InputChip(
                    selected = false,
                    onClick = { actions.onRemoveTag(tag) },
                    label = { Text("#${tag.name}") },
                    trailingIcon = {
                        Icon(Icons.Filled.Close, stringResource(R.string.entry_remove_tag, tag.name))
                    },
                )
            }
            AssistChip(
                onClick = { openDialog(MetadataDialog.Tag) },
                label = { Text(stringResource(R.string.entry_add_tag)) },
                leadingIcon = { Icon(Icons.Filled.Add, contentDescription = null) },
            )
        }
    }
}

/** The M1 plain-text field, kept as a "Markdown source" mode (docs/EDITOR.md, "Behind an interface"). */
@Composable
private fun SourceEditor(
    state: EntryUiState.Editing,
    actions: EntryActions,
    modifier: Modifier,
    openDialog: (MetadataDialog) -> Unit,
) {
    val entry = state.entry
    LazyColumn(modifier.fillMaxWidth()) {
        item { EntryMetadata(state, actions, openDialog) }
        item { PhotoSuggestionCard(state, actions) }
        item { HorizontalDivider(Modifier.padding(top = 8.dp)) }
        item {
            val placeholder = stringResource(R.string.entry_body_placeholder)
            val bodyLabel = stringResource(R.string.entry_body_label)
            BasicTextField(
                value = entry.body,
                onValueChange = actions.onBodyChange,
                textStyle = MaterialTheme.typography.bodyLarge.copy(
                    color = MaterialTheme.colorScheme.onSurface,
                    fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace,
                ),
                cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(16.dp)
                    .semantics { contentDescription = bodyLabel },
                decorationBox = { inner ->
                    if (entry.body.isEmpty()) {
                        Text(
                            placeholder,
                            style = MaterialTheme.typography.bodyLarge,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    inner()
                },
            )
        }
    }
}

@Composable
private fun MetadataDialogs(
    dialog: MetadataDialog?,
    state: EntryUiState.Editing,
    actions: EntryActions,
    editor: BlockEditor,
    close: () -> Unit,
) {
    val entry = state.entry
    val zoned = entry.entryAt.atZone(entry.timeZone)
    when (dialog) {
        MetadataDialog.Date -> EntryDatePickerDialog(
            initial = zoned.toLocalDate(),
            onDismiss = close,
            onConfirm = {
                actions.onSetDate(it)
                close()
            },
        )
        MetadataDialog.Time -> EntryTimePickerDialog(
            initial = zoned.toLocalTime(),
            onDismiss = close,
            onConfirm = {
                actions.onSetTime(it)
                close()
            },
        )
        MetadataDialog.TimeZone -> TimeZonePickerDialog(
            current = entry.timeZone,
            at = entry.entryAt,
            onDismiss = close,
            onSelect = {
                actions.onSetTimeZone(it)
                close()
            },
        )
        MetadataDialog.Journal -> JournalPickerDialog(
            journals = state.journals,
            selectedId = entry.journalId,
            onDismiss = close,
            onSelect = {
                actions.onSetJournal(it)
                close()
            },
        )
        MetadataDialog.Tag -> AddTagDialog(
            knownTags = state.knownTags.filterNot { known -> entry.tags.any { it.name.equals(known.name, true) } },
            onDismiss = close,
            onAdd = {
                actions.onAddTag(it)
                close()
            },
        )
        MetadataDialog.Location -> LocationPickerDialog(
            initial = entry.location,
            onDismiss = close,
            onConfirm = {
                actions.onSetLocation(it)
                close()
            },
        )
        MetadataDialog.Link -> LinkDialog(
            initial = editor.linkAtCaret(),
            onDismiss = close,
            onConfirm = {
                editor.setLink(it)
                close()
            },
        )
        null -> Unit
    }
}

@Composable
private fun LinkDialog(initial: String?, onDismiss: () -> Unit, onConfirm: (String?) -> Unit) {
    var url by rememberSaveable { mutableStateOf(initial ?: "https://") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.editor_link_title)) },
        text = {
            OutlinedTextField(
                value = url,
                onValueChange = { url = it },
                label = { Text(stringResource(R.string.editor_link_url)) },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
            )
        },
        confirmButton = {
            TextButton(onClick = { onConfirm(url) }, enabled = url.isNotBlank()) {
                Text(stringResource(R.string.action_ok))
            }
        },
        dismissButton = {
            if (initial != null) {
                TextButton(onClick = { onConfirm(null) }) { Text(stringResource(R.string.editor_link_remove)) }
            } else {
                TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) }
            }
        },
    )
}
