package com.yantja.app.feature.search

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.DateRangePicker
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.rememberDateRangePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.paging.LoadState
import androidx.paging.compose.LazyPagingItems
import androidx.paging.compose.collectAsLazyPagingItems
import androidx.paging.compose.itemKey
import com.yantja.app.R
import com.yantja.app.core.model.AttachmentKind
import com.yantja.app.core.model.SearchResult
import com.yantja.app.core.model.Snippet
import com.yantja.app.core.ui.CenteredMessage
import com.yantja.app.core.ui.EntrySummaryRow
import com.yantja.app.core.ui.Formatting
import com.yantja.app.core.ui.JournalColorDot
import com.yantja.app.core.ui.currentLocale
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset

@Composable
fun SearchRoute(
    onBack: () -> Unit,
    onOpenEntry: (String) -> Unit,
    onBrowseTags: () -> Unit,
    viewModel: SearchViewModel = hiltViewModel(),
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    SearchScreen(
        uiState = uiState,
        results = viewModel.results.collectAsLazyPagingItems(),
        actions = SearchActions(
            onBack = onBack,
            onOpenEntry = onOpenEntry,
            onBrowseTags = onBrowseTags,
            onTextChange = viewModel::setText,
            onJournalsChange = viewModel::setJournals,
            onTagsChange = viewModel::setTags,
            onDatesChange = viewModel::setDates,
            onToggleFavorites = viewModel::toggleFavorites,
            onToggleLocation = viewModel::toggleLocation,
            onToggleKind = viewModel::toggleKind,
            onClearFilters = viewModel::clearFilters,
        ),
    )
}

data class SearchActions(
    val onBack: () -> Unit = {},
    val onOpenEntry: (String) -> Unit = {},
    val onBrowseTags: () -> Unit = {},
    val onTextChange: (String) -> Unit = {},
    val onJournalsChange: (Set<String>) -> Unit = {},
    val onTagsChange: (Set<String>) -> Unit = {},
    val onDatesChange: (LocalDate?, LocalDate?) -> Unit = { _, _ -> },
    val onToggleFavorites: () -> Unit = {},
    val onToggleLocation: () -> Unit = {},
    val onToggleKind: (AttachmentKind) -> Unit = {},
    val onClearFilters: () -> Unit = {},
)

private enum class FilterDialog { Journals, Tags, Dates }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SearchScreen(
    uiState: SearchUiState,
    results: LazyPagingItems<SearchResult>,
    actions: SearchActions,
    modifier: Modifier = Modifier,
) {
    var dialog by rememberSaveable { mutableStateOf<FilterDialog?>(null) }
    val filters = uiState.filters
    Scaffold(
        modifier = modifier,
        topBar = {
            TopAppBar(
                navigationIcon = {
                    IconButton(onClick = actions.onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.action_back))
                    }
                },
                // Opened from a tag, the user came to browse, not to type: the keyboard stays down.
                title = { SearchField(filters.text, actions.onTextChange, autoFocus = filters.tagIds.isEmpty()) },
            )
        },
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding)) {
            FilterChips(uiState, actions, onOpen = { dialog = it })
            HorizontalDivider()
            val isEmpty = results.loadState.refresh is LoadState.NotLoading && results.itemCount == 0
            when {
                filters.isEmpty -> CenteredMessage(body = stringResource(R.string.search_prompt))
                isEmpty -> CenteredMessage(body = stringResource(R.string.search_no_results))
                else -> ResultList(results, actions.onOpenEntry)
            }
        }
    }

    when (dialog) {
        FilterDialog.Journals -> ChoiceDialog(
            title = stringResource(R.string.search_choose_journals),
            options = uiState.journals.map { Choice(it.id, it.name, color = it.color) },
            selected = filters.journalIds,
            onDismiss = { dialog = null },
            onConfirm = {
                actions.onJournalsChange(it)
                dialog = null
            },
        )
        FilterDialog.Tags -> ChoiceDialog(
            title = stringResource(R.string.search_choose_tags),
            note = stringResource(R.string.search_choose_tags_note),
            empty = stringResource(R.string.search_no_tags),
            options = uiState.tags.map { Choice(it.tag.id, it.tag.name, count = it.count) },
            selected = filters.tagIds,
            onDismiss = { dialog = null },
            onConfirm = {
                actions.onTagsChange(it)
                dialog = null
            },
            extraAction = stringResource(R.string.search_browse_tags) to {
                dialog = null
                actions.onBrowseTags()
            },
        )
        FilterDialog.Dates -> DatesDialog(
            from = filters.from,
            to = filters.to,
            onDismiss = { dialog = null },
            onConfirm = { from, to ->
                actions.onDatesChange(from, to)
                dialog = null
            },
        )
        null -> Unit
    }
}

@Composable
private fun SearchField(text: String, onTextChange: (String) -> Unit, autoFocus: Boolean) {
    val focusRequester = remember { FocusRequester() }
    val focusManager = LocalFocusManager.current
    val hint = stringResource(R.string.search_hint)
    TextField(
        value = text,
        onValueChange = onTextChange,
        placeholder = { Text(hint) },
        singleLine = true,
        trailingIcon = {
            if (text.isNotEmpty()) {
                IconButton(onClick = { onTextChange("") }) {
                    Icon(Icons.Filled.Clear, contentDescription = stringResource(R.string.search_clear_text))
                }
            }
        },
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
        keyboardActions = KeyboardActions(onSearch = { focusManager.clearFocus() }),
        colors = TextFieldDefaults.colors(
            focusedContainerColor = Color.Transparent,
            unfocusedContainerColor = Color.Transparent,
            focusedIndicatorColor = Color.Transparent,
            unfocusedIndicatorColor = Color.Transparent,
        ),
        modifier = Modifier
            .fillMaxWidth()
            .focusRequester(focusRequester)
            .semantics { contentDescription = hint },
    )
    LaunchedEffect(Unit) { if (autoFocus) focusRequester.requestFocus() }
}

@Composable
private fun FilterChips(uiState: SearchUiState, actions: SearchActions, onOpen: (FilterDialog) -> Unit) {
    val filters = uiState.filters
    val locale = currentLocale()
    Row(
        Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        val journalLabel = when (filters.journalIds.size) {
            0 -> stringResource(R.string.search_filter_journal)
            1 -> uiState.journals.firstOrNull { it.id in filters.journalIds }?.name.orEmpty()
            else -> pluralStringResource(R.plurals.search_filter_journals, filters.journalIds.size, filters.journalIds.size)
        }
        DropdownChip(journalLabel, selected = filters.journalIds.isNotEmpty()) { onOpen(FilterDialog.Journals) }

        val tagLabel = when (filters.tagIds.size) {
            0 -> stringResource(R.string.search_filter_tag)
            1 -> uiState.tags.firstOrNull { it.tag.id in filters.tagIds }?.tag?.name.orEmpty()
            else -> pluralStringResource(R.plurals.search_filter_tags, filters.tagIds.size, filters.tagIds.size)
        }
        DropdownChip(tagLabel, selected = filters.tagIds.isNotEmpty()) { onOpen(FilterDialog.Tags) }

        val from = filters.from?.let { Formatting.mediumDate(it, locale) }
        val to = filters.to?.let { Formatting.mediumDate(it, locale) }
        val dateLabel = when {
            from != null && to != null -> stringResource(R.string.search_filter_range, from, to)
            from != null -> stringResource(R.string.search_filter_from, from)
            to != null -> stringResource(R.string.search_filter_until, to)
            else -> stringResource(R.string.search_filter_dates)
        }
        DropdownChip(dateLabel, selected = from != null || to != null) { onOpen(FilterDialog.Dates) }

        ToggleChip(stringResource(R.string.search_filter_favorites), filters.favoritesOnly, actions.onToggleFavorites)
        AttachmentKind.entries.forEach { kind ->
            ToggleChip(stringResource(kind.label()), kind in filters.attachmentKinds) { actions.onToggleKind(kind) }
        }
        ToggleChip(stringResource(R.string.search_filter_location), filters.hasLocation, actions.onToggleLocation)

        if (filters.hasFilters) {
            TextButton(onClick = actions.onClearFilters) { Text(stringResource(R.string.search_clear_filters)) }
        }
    }
}

private fun AttachmentKind.label() = when (this) {
    AttachmentKind.Photo -> R.string.search_filter_photo
    AttachmentKind.Video -> R.string.search_filter_video
    AttachmentKind.Audio -> R.string.search_filter_audio
    AttachmentKind.Pdf -> R.string.search_filter_pdf
}

@Composable
private fun DropdownChip(label: String, selected: Boolean, onClick: () -> Unit) {
    FilterChip(
        selected = selected,
        onClick = onClick,
        label = { Text(label) },
        trailingIcon = { Icon(Icons.Filled.ArrowDropDown, contentDescription = null) },
    )
}

@Composable
private fun ToggleChip(label: String, selected: Boolean, onClick: () -> Unit) {
    FilterChip(selected = selected, onClick = onClick, label = { Text(label) })
}

@Composable
private fun ResultList(results: LazyPagingItems<SearchResult>, onOpenEntry: (String) -> Unit) {
    val highlight = SpanStyle(
        background = MaterialTheme.colorScheme.tertiaryContainer,
        color = MaterialTheme.colorScheme.onTertiaryContainer,
        fontWeight = FontWeight.SemiBold,
    )
    val untitled = stringResource(R.string.timeline_untitled)
    LazyColumn(Modifier.fillMaxSize()) {
        items(count = results.itemCount, key = results.itemKey { it.entry.id }) { index ->
            val result = results[index]
            if (result == null) {
                Spacer(Modifier.heightIn(min = 72.dp))
            } else {
                EntrySummaryRow(
                    entry = result.entry,
                    onClick = { onOpenEntry(result.entry.id) },
                    text = result.snippet.toAnnotatedString(highlight, untitled),
                )
            }
        }
    }
}

internal fun Snippet.toAnnotatedString(highlight: SpanStyle, untitled: String): AnnotatedString {
    if (text.isBlank()) return AnnotatedString(untitled)
    return buildAnnotatedString {
        append(text)
        highlights.forEach { addStyle(highlight, it.first, it.last + 1) }
    }
}

private data class Choice(val id: String, val label: String, val color: Int? = null, val count: Int? = null)

@Composable
private fun ChoiceDialog(
    title: String,
    options: List<Choice>,
    selected: Set<String>,
    onDismiss: () -> Unit,
    onConfirm: (Set<String>) -> Unit,
    note: String? = null,
    empty: String? = null,
    extraAction: Pair<String, () -> Unit>? = null,
) {
    var chosen by rememberSaveable { mutableStateOf(selected.toList()) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column {
                note?.let {
                    Text(
                        it,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(bottom = 8.dp),
                    )
                }
                if (options.isEmpty() && empty != null) Text(empty)
                LazyColumn(Modifier.heightIn(max = 360.dp)) {
                    items(options.size, key = { options[it].id }) { index ->
                        val option = options[index]
                        val checked = option.id in chosen
                        ListItem(
                            headlineContent = { Text(option.label) },
                            leadingContent = { Checkbox(checked = checked, onCheckedChange = null) },
                            trailingContent = option.color?.let { { JournalColorDot(it) } }
                                ?: option.count?.let { { Text(it.toString()) } },
                            modifier = Modifier.toggleable(value = checked, role = Role.Checkbox) {
                                chosen = if (it) chosen + option.id else chosen - option.id
                            },
                        )
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { onConfirm(chosen.toSet()) }) { Text(stringResource(R.string.action_done)) }
        },
        dismissButton = {
            Row {
                extraAction?.let { (label, action) -> TextButton(onClick = action) { Text(label) } }
                TextButton(onClick = { chosen = emptyList() }) { Text(stringResource(R.string.action_clear)) }
            }
        },
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun DatesDialog(
    from: LocalDate?,
    to: LocalDate?,
    onDismiss: () -> Unit,
    onConfirm: (LocalDate?, LocalDate?) -> Unit,
) {
    // The picker works in UTC midnights; the dates are plain calendar days compared with each entry's own day.
    val state = rememberDateRangePickerState(
        initialSelectedStartDateMillis = from?.toUtcMillis(),
        initialSelectedEndDateMillis = to?.toUtcMillis(),
    )
    DatePickerDialog(
        onDismissRequest = onDismiss,
        confirmButton = {
            TextButton(
                onClick = {
                    onConfirm(
                        state.selectedStartDateMillis?.toUtcDate(),
                        state.selectedEndDateMillis?.toUtcDate(),
                    )
                },
            ) { Text(stringResource(R.string.action_done)) }
        },
        dismissButton = {
            TextButton(onClick = { onConfirm(null, null) }) { Text(stringResource(R.string.action_clear)) }
        },
    ) {
        DateRangePicker(
            state = state,
            title = { Text(stringResource(R.string.search_dates_title), Modifier.padding(start = 24.dp, top = 16.dp)) },
            modifier = Modifier.weight(1f),
        )
    }
}

private fun LocalDate.toUtcMillis() = atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()

private fun Long.toUtcDate() = Instant.ofEpochMilli(this).atZone(ZoneOffset.UTC).toLocalDate()
