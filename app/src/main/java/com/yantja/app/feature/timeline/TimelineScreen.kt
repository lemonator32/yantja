package com.yantja.app.feature.timeline

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.paging.LoadState
import androidx.paging.compose.LazyPagingItems
import androidx.paging.compose.collectAsLazyPagingItems
import androidx.paging.compose.itemContentType
import androidx.paging.compose.itemKey
import coil3.compose.AsyncImage
import com.yantja.app.R
import com.yantja.app.core.model.EntrySummary
import com.yantja.app.core.model.Journal
import com.yantja.app.core.ui.CenteredMessage
import com.yantja.app.core.ui.Formatting
import com.yantja.app.core.ui.JournalColorDot
import com.yantja.app.core.ui.currentLocale
import com.yantja.app.core.ui.rememberMediaFile

@Composable
fun TimelineRoute(
    onOpenEntry: (entryId: String) -> Unit,
    onNewEntry: (journalId: String?) -> Unit,
    onManageJournals: () -> Unit,
    viewModel: TimelineViewModel = hiltViewModel(),
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    TimelineScreen(
        uiState = uiState,
        items = viewModel.items.collectAsLazyPagingItems(),
        onSelectJournal = viewModel::selectJournal,
        onOpenEntry = onOpenEntry,
        onNewEntry = { onNewEntry(uiState.selectedJournal?.id) },
        onManageJournals = onManageJournals,
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TimelineScreen(
    uiState: TimelineUiState,
    items: LazyPagingItems<TimelineItem>,
    onSelectJournal: (String?) -> Unit,
    onOpenEntry: (String) -> Unit,
    onNewEntry: () -> Unit,
    onManageJournals: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Scaffold(
        modifier = modifier,
        topBar = {
            TopAppBar(
                title = {
                    JournalFilter(
                        journals = uiState.journals,
                        selected = uiState.selectedJournal,
                        onSelect = onSelectJournal,
                        onManageJournals = onManageJournals,
                    )
                },
            )
        },
        floatingActionButton = {
            ExtendedFloatingActionButton(
                onClick = onNewEntry,
                icon = { Icon(Icons.Filled.Add, contentDescription = null) },
                text = { Text(stringResource(R.string.timeline_new_entry)) },
            )
        },
    ) { padding ->
        val isEmpty = items.loadState.refresh is LoadState.NotLoading && items.itemCount == 0
        when {
            isEmpty && uiState.selectedJournal == null -> CenteredMessage(
                title = stringResource(R.string.timeline_empty_title),
                body = stringResource(R.string.timeline_empty_body),
                modifier = Modifier.padding(padding),
            )
            isEmpty -> CenteredMessage(
                body = stringResource(R.string.timeline_journal_empty_body),
                modifier = Modifier.padding(padding),
            )
            else -> TimelineList(items, onOpenEntry, Modifier.padding(padding))
        }
    }
}

@Composable
private fun JournalFilter(
    journals: List<Journal>,
    selected: Journal?,
    onSelect: (String?) -> Unit,
    onManageJournals: () -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    val label = selected?.name ?: stringResource(R.string.timeline_all_journals)
    val chooseLabel = stringResource(R.string.timeline_choose_journal)
    TextButton(
        onClick = { expanded = true },
        modifier = Modifier.semantics { contentDescription = "$chooseLabel: $label" },
    ) {
        if (selected != null) {
            JournalColorDot(selected.color)
            Spacer(Modifier.width(8.dp))
        }
        Text(label, style = MaterialTheme.typography.titleLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Icon(Icons.Filled.ArrowDropDown, contentDescription = null)
    }
    DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
        DropdownMenuItem(
            text = { Text(stringResource(R.string.timeline_all_journals)) },
            onClick = {
                expanded = false
                onSelect(null)
            },
        )
        journals.forEach { journal ->
            DropdownMenuItem(
                text = { Text(journal.name) },
                leadingIcon = { JournalColorDot(journal.color) },
                onClick = {
                    expanded = false
                    onSelect(journal.id)
                },
            )
        }
        HorizontalDivider()
        DropdownMenuItem(
            text = { Text(stringResource(R.string.timeline_manage_journals)) },
            onClick = {
                expanded = false
                onManageJournals()
            },
        )
    }
}

@Composable
private fun TimelineList(items: LazyPagingItems<TimelineItem>, onOpenEntry: (String) -> Unit, modifier: Modifier) {
    val locale = currentLocale()
    LazyColumn(modifier.fillMaxSize()) {
        items(
            count = items.itemCount,
            key = items.itemKey {
                when (it) {
                    is TimelineItem.MonthHeader -> "month-${it.month}"
                    is TimelineItem.Row -> it.entry.id
                }
            },
            contentType = items.itemContentType { it::class },
        ) { index ->
            when (val item = items[index]) {
                is TimelineItem.MonthHeader -> Text(
                    text = Formatting.monthYear(item.month, locale),
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 16.dp, end = 16.dp, top = 20.dp, bottom = 4.dp)
                        .semantics { heading() },
                )
                is TimelineItem.Row -> EntryRow(item.entry, onClick = { onOpenEntry(item.entry.id) })
                null -> Spacer(Modifier.heightIn(min = 72.dp))
            }
        }
        // Keeps the last entry clear of the floating action button.
        item { Spacer(Modifier.heightIn(min = 88.dp)) }
    }
}

@Composable
private fun EntryRow(entry: EntrySummary, onClick: () -> Unit) {
    val locale = currentLocale()
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 72.dp)
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Column(Modifier.width(40.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Text(
                Formatting.shortWeekday(entry.localDate, locale),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
                entry.localDate.dayOfMonth.toString(),
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.SemiBold,
            )
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(
                entry.preview.ifBlank { stringResource(R.string.timeline_untitled) },
                style = MaterialTheme.typography.bodyLarge,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis,
            )
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                JournalColorDot(entry.journalColor, size = 8.dp)
                Text(
                    text = entry.journalName + " · " + Formatting.shortTime(entry.entryAt, entry.timeZone, locale),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
                if (entry.isFavorite) {
                    Icon(
                        Icons.Filled.Star,
                        contentDescription = stringResource(R.string.timeline_favorite),
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(16.dp),
                    )
                }
            }
        }
        entry.firstPhoto?.let { photo ->
            AsyncImage(
                model = rememberMediaFile(photo),
                // Decorative: the row's text already describes the entry.
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .size(64.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .background(MaterialTheme.colorScheme.surfaceVariant),
            )
        }
    }
}
