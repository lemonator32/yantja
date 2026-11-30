package com.yantja.app.feature.trash

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.yantja.app.R
import com.yantja.app.core.ui.CenteredMessage
import com.yantja.app.core.ui.Formatting
import com.yantja.app.core.ui.JournalColorDot
import com.yantja.app.core.ui.currentLocale
import java.time.Instant
import java.time.ZoneId

@Composable
fun TrashRoute(onBack: () -> Unit, viewModel: TrashViewModel = hiltViewModel()) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    TrashScreen(
        uiState = uiState,
        onBack = onBack,
        onRestoreJournal = viewModel::restoreJournal,
        onRestoreEntry = viewModel::restoreEntry,
        onRequestEmpty = viewModel::requestEmpty,
        onConfirmEmpty = viewModel::confirmEmpty,
        onCancelEmpty = viewModel::cancelEmpty,
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TrashScreen(
    uiState: TrashUiState,
    onBack: () -> Unit,
    onRestoreJournal: (String) -> Unit,
    onRestoreEntry: (String) -> Unit,
    onRequestEmpty: () -> Unit,
    onConfirmEmpty: () -> Unit,
    onCancelEmpty: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Scaffold(
        modifier = modifier,
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.trash_title)) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.action_back))
                    }
                },
                actions = {
                    if (!uiState.isEmpty) {
                        TextButton(onClick = onRequestEmpty) { Text(stringResource(R.string.trash_empty_action)) }
                    }
                },
            )
        },
    ) { padding ->
        when {
            uiState.isLoading -> Unit
            uiState.isEmpty -> CenteredMessage(
                body = stringResource(R.string.trash_empty_state),
                modifier = Modifier.padding(padding),
            )
            else -> LazyColumn(Modifier.fillMaxSize().padding(padding)) {
                item {
                    Text(
                        stringResource(R.string.trash_retention_note),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(16.dp),
                    )
                }
                if (uiState.journals.isNotEmpty()) {
                    item { SectionHeader(stringResource(R.string.trash_journals_header)) }
                    items(uiState.journals, key = { "journal-${it.id}" }) { journal ->
                        TrashRow(
                            title = journal.name,
                            color = journal.color,
                            deletedAt = journal.deletedAt,
                            onRestore = { onRestoreJournal(journal.id) },
                        )
                    }
                }
                if (uiState.entries.isNotEmpty()) {
                    item { SectionHeader(stringResource(R.string.trash_entries_header)) }
                    items(uiState.entries, key = { "entry-${it.id}" }) { entry ->
                        TrashRow(
                            title = entry.preview.ifBlank { stringResource(R.string.timeline_untitled) },
                            subtitle = entry.journalName,
                            color = entry.journalColor,
                            deletedAt = entry.deletedAt,
                            onRestore = { onRestoreEntry(entry.id) },
                        )
                    }
                }
            }
        }
    }

    if (uiState.confirmingEmpty) {
        AlertDialog(
            onDismissRequest = onCancelEmpty,
            title = { Text(stringResource(R.string.trash_empty_title)) },
            text = { Text(stringResource(R.string.trash_empty_body)) },
            confirmButton = {
                TextButton(onClick = onConfirmEmpty) { Text(stringResource(R.string.trash_empty_confirm)) }
            },
            dismissButton = { TextButton(onClick = onCancelEmpty) { Text(stringResource(R.string.action_cancel)) } },
        )
    }
}

@Composable
private fun SectionHeader(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier
            .padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 4.dp)
            .semantics { heading() },
    )
}

@Composable
private fun TrashRow(title: String, color: Int, deletedAt: Instant?, onRestore: () -> Unit, subtitle: String? = null) {
    val locale = currentLocale()
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .padding(start = 16.dp, end = 8.dp, top = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        JournalColorDot(color, size = 12.dp)
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge, maxLines = 2, overflow = TextOverflow.Ellipsis)
            val details = listOfNotNull(
                subtitle,
                deletedAt?.let {
                    stringResource(
                        R.string.trash_deleted_on,
                        Formatting.mediumDate(it.atZone(ZoneId.systemDefault()).toLocalDate(), locale),
                    )
                },
            ).joinToString(" · ")
            if (details.isNotEmpty()) {
                Text(
                    details,
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        TextButton(onClick = onRestore) { Text(stringResource(R.string.action_restore)) }
    }
}
