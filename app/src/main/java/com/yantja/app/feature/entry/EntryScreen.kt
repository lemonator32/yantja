package com.yantja.app.feature.entry

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Star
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
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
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
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.yantja.app.R
import com.yantja.app.core.model.Tag
import com.yantja.app.core.ui.CenteredMessage
import com.yantja.app.core.ui.Formatting
import com.yantja.app.core.ui.JournalColorDot
import com.yantja.app.core.ui.currentLocale
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId

@Composable
fun EntryRoute(onBack: () -> Unit, viewModel: EntryViewModel = hiltViewModel()) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    // Leaving the app (home, a phone call, the recents screen) writes what is pending straight away.
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { viewModel.flush() }
    val state = uiState
    if (state is EntryUiState.Editing && state.trashed) {
        LaunchedEffect(Unit) { onBack() }
    }
    EntryScreen(
        uiState = state,
        actions = EntryActions(
            onBack = onBack,
            onBodyChange = viewModel::onBodyChange,
            onUndo = viewModel::undo,
            onRedo = viewModel::redo,
            onToggleFavorite = viewModel::toggleFavorite,
            onMoveToTrash = viewModel::moveToTrash,
            onSetDate = viewModel::setDate,
            onSetTime = viewModel::setTime,
            onSetTimeZone = viewModel::setTimeZone,
            onSetAllDay = viewModel::setAllDay,
            onSetJournal = viewModel::setJournal,
            onAddTag = viewModel::addTag,
            onRemoveTag = viewModel::removeTag,
        ),
    )
}

/** Everything the entry screen can ask for, bundled to keep the composable signatures readable. */
data class EntryActions(
    val onBack: () -> Unit = {},
    val onBodyChange: (String) -> Unit = {},
    val onUndo: () -> Unit = {},
    val onRedo: () -> Unit = {},
    val onToggleFavorite: () -> Unit = {},
    val onMoveToTrash: () -> Unit = {},
    val onSetDate: (LocalDate) -> Unit = {},
    val onSetTime: (LocalTime) -> Unit = {},
    val onSetTimeZone: (ZoneId) -> Unit = {},
    val onSetAllDay: (Boolean) -> Unit = {},
    val onSetJournal: (String) -> Unit = {},
    val onAddTag: (String) -> Unit = {},
    val onRemoveTag: (Tag) -> Unit = {},
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun EntryScreen(uiState: EntryUiState, actions: EntryActions, modifier: Modifier = Modifier) {
    val editing = uiState as? EntryUiState.Editing
    Scaffold(
        modifier = modifier,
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
            is EntryUiState.Editing -> EntryEditor(uiState, actions, Modifier.padding(padding))
        }
    }
}

@Composable
private fun EntryTopBarActions(state: EntryUiState.Editing, actions: EntryActions) {
    TextButton(onClick = actions.onUndo, enabled = state.canUndo) { Text(stringResource(R.string.entry_undo)) }
    TextButton(onClick = actions.onRedo, enabled = state.canRedo) { Text(stringResource(R.string.entry_redo)) }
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
        DropdownMenuItem(
            text = { Text(stringResource(R.string.entry_delete)) },
            onClick = {
                menuOpen = false
                actions.onMoveToTrash()
            },
        )
    }
}

private enum class MetadataDialog { Date, Time, TimeZone, Journal, Tag }

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun EntryEditor(state: EntryUiState.Editing, actions: EntryActions, modifier: Modifier) {
    val entry = state.entry
    val locale = currentLocale()
    var dialog by rememberSaveable { mutableStateOf<MetadataDialog?>(null) }
    val zoned = entry.entryAt.atZone(entry.timeZone)

    Column(
        modifier
            .fillMaxSize()
            .imePadding()
            .verticalScroll(rememberScrollState()),
    ) {
        FlowRow(
            modifier = Modifier.padding(horizontal = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            AssistChip(
                onClick = { dialog = MetadataDialog.Date },
                label = { Text(Formatting.longDate(entry.localDate, locale)) },
            )
            if (!entry.isAllDay) {
                AssistChip(
                    onClick = { dialog = MetadataDialog.Time },
                    label = { Text(Formatting.shortTime(entry.entryAt, entry.timeZone, locale)) },
                )
            }
            FilterChip(
                selected = entry.isAllDay,
                onClick = { actions.onSetAllDay(!entry.isAllDay) },
                label = { Text(stringResource(R.string.entry_all_day)) },
            )
            AssistChip(
                onClick = { dialog = MetadataDialog.TimeZone },
                label = { Text(Formatting.timeZone(entry.timeZone, entry.entryAt, locale)) },
            )
            AssistChip(
                onClick = { dialog = MetadataDialog.Journal },
                label = { Text(state.journal?.name.orEmpty()) },
                leadingIcon = { state.journal?.let { JournalColorDot(it.color) } },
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
                onClick = { dialog = MetadataDialog.Tag },
                label = { Text(stringResource(R.string.entry_add_tag)) },
                leadingIcon = { Icon(Icons.Filled.Add, contentDescription = null) },
            )
        }
        HorizontalDivider(Modifier.padding(top = 8.dp))

        val placeholder = stringResource(R.string.entry_body_placeholder)
        val bodyLabel = stringResource(R.string.entry_body_label)
        BasicTextField(
            value = entry.body,
            onValueChange = actions.onBodyChange,
            textStyle = MaterialTheme.typography.bodyLarge.copy(color = MaterialTheme.colorScheme.onSurface),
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

    when (dialog) {
        MetadataDialog.Date -> EntryDatePickerDialog(
            initial = zoned.toLocalDate(),
            onDismiss = { dialog = null },
            onConfirm = {
                actions.onSetDate(it)
                dialog = null
            },
        )
        MetadataDialog.Time -> EntryTimePickerDialog(
            initial = zoned.toLocalTime(),
            onDismiss = { dialog = null },
            onConfirm = {
                actions.onSetTime(it)
                dialog = null
            },
        )
        MetadataDialog.TimeZone -> TimeZonePickerDialog(
            current = entry.timeZone,
            at = entry.entryAt,
            onDismiss = { dialog = null },
            onSelect = {
                actions.onSetTimeZone(it)
                dialog = null
            },
        )
        MetadataDialog.Journal -> JournalPickerDialog(
            journals = state.journals,
            selectedId = entry.journalId,
            onDismiss = { dialog = null },
            onSelect = {
                actions.onSetJournal(it)
                dialog = null
            },
        )
        MetadataDialog.Tag -> AddTagDialog(
            knownTags = state.knownTags.filterNot { known -> entry.tags.any { it.name.equals(known.name, true) } },
            onDismiss = { dialog = null },
            onAdd = {
                actions.onAddTag(it)
                dialog = null
            },
        )
        null -> Unit
    }
}
