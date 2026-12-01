package com.yantja.app.feature.importer

import android.Manifest
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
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
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.yantja.app.R
import com.yantja.app.core.model.Journal
import com.yantja.app.core.ui.JournalColorDot
import com.yantja.app.feature.importer.yantja.YantjaArchiveImporter

@Composable
fun ImportRoute(onBack: () -> Unit, onOpenEntry: (String) -> Unit, viewModel: ImportViewModel = hiltViewModel()) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val pickFile = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        viewModel.onFileChosen(uri)
    }
    val pickFolder = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        viewModel.onMediaFolderChosen(uri)
    }
    // Progress shows in a notification; without the permission the import still runs, just silently.
    val askNotifications = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { }
    ImportScreen(
        uiState = uiState,
        actions = ImportActions(
            onBack = onBack,
            onChooseFile = {
                pickFile.launch(arrayOf("application/zip", "application/x-zip-compressed", "application/octet-stream"))
            },
            onSetTarget = viewModel::setTarget,
            onChooseMediaFolder = { pickFolder.launch(null) },
            onStart = {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    askNotifications.launch(Manifest.permission.POST_NOTIFICATIONS)
                }
                viewModel.startImport()
            },
            onCancel = viewModel::cancelImport,
            onReset = viewModel::reset,
            onOpenEntry = onOpenEntry,
        ),
    )
}

data class ImportActions(
    val onBack: () -> Unit = {},
    val onChooseFile: () -> Unit = {},
    val onSetTarget: (String, JournalTarget) -> Unit = { _, _ -> },
    val onChooseMediaFolder: () -> Unit = {},
    val onStart: () -> Unit = {},
    val onCancel: () -> Unit = {},
    val onReset: () -> Unit = {},
    val onOpenEntry: (String) -> Unit = {},
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ImportScreen(uiState: ImportUiState, actions: ImportActions, modifier: Modifier = Modifier) {
    Scaffold(
        modifier = modifier,
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.import_title)) },
                navigationIcon = {
                    IconButton(onClick = actions.onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.action_back))
                    }
                },
            )
        },
    ) { padding ->
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(padding),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            when (uiState) {
                ImportUiState.Start -> startItems(actions, null)
                is ImportUiState.Unreadable -> startItems(
                    actions,
                    if (uiState.noJournals) R.string.import_no_journals else R.string.import_unreadable,
                )
                is ImportUiState.Reading -> item { Reading(uiState.fileName) }
                is ImportUiState.Preview -> previewItems(uiState, actions)
                is ImportUiState.Running -> item { Running(uiState.progress, actions) }
                is ImportUiState.Finished -> reportItems(uiState.report, actions)
            }
        }
    }
}

private fun LazyListScope.startItems(actions: ImportActions, error: Int?) {
    item { Paragraph(stringResource(R.string.import_intro)) }
    item { SectionHeader(stringResource(R.string.import_tips_header)) }
    items(
        listOf(
            R.string.import_tip_json,
            R.string.import_tip_media,
            R.string.import_tip_android,
            R.string.import_tip_warnings,
            R.string.import_tip_web,
        ),
    ) { Paragraph("•  " + stringResource(it)) }
    if (error != null) {
        item { Paragraph(stringResource(error), color = MaterialTheme.colorScheme.error) }
    }
    item {
        Button(onClick = actions.onChooseFile, modifier = Modifier.padding(16.dp)) {
            Text(stringResource(R.string.import_choose_file))
        }
    }
}

@Composable
private fun Reading(fileName: String) {
    Column(
        Modifier.fillMaxWidth().padding(32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        CircularProgressIndicator()
        Text(stringResource(R.string.import_reading, fileName), style = MaterialTheme.typography.bodyLarge)
    }
}

private fun LazyListScope.previewItems(state: ImportUiState.Preview, actions: ImportActions) {
    item {
        Column(Modifier.padding(horizontal = 16.dp)) {
            Text(state.preview.fileName, style = MaterialTheme.typography.titleMedium)
            Text(
                stringResource(
                    R.string.import_journal_counts,
                    pluralStringResource(
                        R.plurals.import_summary_entries,
                        state.preview.entryCount,
                        state.preview.entryCount,
                    ),
                    pluralStringResource(
                        R.plurals.import_summary_media,
                        state.preview.mediaCount,
                        state.preview.mediaCount,
                    ),
                ),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
    item { HorizontalDivider() }
    if (!state.preview.canChooseTargets) {
        item { Paragraph(stringResource(R.string.import_archive_note)) }
        items(state.preview.journals, key = { it.sourceName }) { journal ->
            val media = journal.media.total
            ListItem(
                headlineContent = { Text(journal.displayName) },
                supportingContent = {
                    Text(
                        stringResource(
                            R.string.import_journal_counts,
                            pluralStringResource(R.plurals.import_summary_entries, journal.entries, journal.entries),
                            pluralStringResource(R.plurals.import_summary_media, media, media),
                        ),
                    )
                },
            )
        }
    }
    if (!state.preview.mediaIncluded) {
        item { Paragraph(stringResource(R.string.import_backup_media_note)) }
        item {
            ListItem(
                headlineContent = { Text(stringResource(R.string.import_backup_media_folder)) },
                supportingContent = {
                    Text(state.mediaFolderName ?: stringResource(R.string.import_backup_media_folder_none))
                },
                modifier = Modifier.clickable(onClick = actions.onChooseMediaFolder),
            )
        }
    }
    val choosable = if (state.preview.canChooseTargets) state.preview.journals else emptyList()
    items(choosable, key = { it.sourceName }) { journal ->
        JournalRow(
            journal,
            state.targets[journal.sourceName] ?: JournalTarget.Named(journal.sourceName),
            state.journals,
        ) {
            actions.onSetTarget(journal.sourceName, it)
        }
    }
    if (state.preview.warnings.isNotEmpty()) {
        item {
            Paragraph(
                pluralStringResource(
                    R.plurals.import_preview_problems,
                    state.preview.warnings.size,
                    state.preview.warnings.size,
                ),
                color = MaterialTheme.colorScheme.error,
            )
        }
    }
    item {
        Row(Modifier.padding(16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = actions.onStart, enabled = state.canImport) { Text(stringResource(R.string.import_start)) }
            OutlinedButton(onClick = actions.onReset) { Text(stringResource(R.string.import_choose_other)) }
        }
    }
}

@Composable
private fun JournalRow(
    journal: JournalPreview,
    target: JournalTarget,
    journals: List<Journal>,
    onSetTarget: (JournalTarget) -> Unit,
) {
    var open by remember { mutableStateOf(false) }
    val existingByName = journals.firstOrNull { it.name.equals(journal.sourceName, ignoreCase = true) }
    val label = when (target) {
        JournalTarget.Skip -> stringResource(R.string.import_target_skip)
        is JournalTarget.Existing -> journals.firstOrNull { it.id == target.journalId }?.name.orEmpty()
        is JournalTarget.Named -> existingByName?.name ?: stringResource(R.string.import_target_new, target.name)
    }
    ListItem(
        headlineContent = { Text(journal.sourceName) },
        supportingContent = {
            Column {
                Text(
                    stringResource(
                        R.string.import_journal_counts,
                        pluralStringResource(R.plurals.import_summary_entries, journal.entries, journal.entries),
                        pluralStringResource(R.plurals.import_summary_media, journal.media.total, journal.media.total),
                    ),
                )
                Box {
                    TextButton(onClick = { open = true }) {
                        Text("${stringResource(R.string.import_target_label)}: $label")
                        Icon(Icons.Filled.ArrowDropDown, contentDescription = null)
                    }
                    DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
                        if (existingByName == null) {
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.import_target_new, journal.sourceName)) },
                                onClick = {
                                    onSetTarget(JournalTarget.Named(journal.sourceName))
                                    open = false
                                },
                            )
                        }
                        journals.forEach { existing ->
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.import_target_existing, existing.name)) },
                                leadingIcon = { JournalColorDot(existing.color) },
                                onClick = {
                                    onSetTarget(JournalTarget.Existing(existing.id))
                                    open = false
                                },
                            )
                        }
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.import_target_skip)) },
                            onClick = {
                                onSetTarget(JournalTarget.Skip)
                                open = false
                            },
                        )
                    }
                }
            }
        },
    )
}

@Composable
private fun Running(progress: ImportProgress, actions: ImportActions) {
    Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(
            stringResource(
                when (progress.phase) {
                    ImportProgress.Phase.Reading -> R.string.import_phase_reading
                    ImportProgress.Phase.Entries -> R.string.import_phase_entries
                    ImportProgress.Phase.Media -> R.string.import_phase_media
                },
            ),
            style = MaterialTheme.typography.titleMedium,
        )
        val fraction = progress.fraction
        if (fraction != null) {
            LinearProgressIndicator(progress = { fraction }, modifier = Modifier.fillMaxWidth())
        } else {
            LinearProgressIndicator(Modifier.fillMaxWidth())
        }
        Text(
            stringResource(
                R.string.import_progress_counts,
                progress.counts.entriesCreated + progress.counts.entriesUpdated,
                progress.counts.mediaImported,
            ),
            style = MaterialTheme.typography.bodyMedium,
        )
        Text(
            stringResource(R.string.import_running_note),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        OutlinedButton(onClick = actions.onCancel) { Text(stringResource(R.string.import_cancel)) }
    }
}

private fun LazyListScope.reportItems(report: ImportReport, actions: ImportActions) {
    item {
        Column(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                stringResource(
                    when (report.status) {
                        ImportStatus.Completed, ImportStatus.Running -> R.string.import_done_title
                        ImportStatus.Failed -> R.string.import_failed_title
                        ImportStatus.Cancelled -> R.string.import_cancelled_title
                        ImportStatus.Interrupted -> R.string.import_interrupted_title
                    },
                ),
                style = MaterialTheme.typography.titleLarge,
                modifier = Modifier.semantics { heading() },
            )
            report.fileName?.let { Text(it, style = MaterialTheme.typography.bodyMedium) }
            val explanation = when (report.status) {
                ImportStatus.Failed -> when {
                    report.warnings.any { it.detail == "out-of-space" } -> R.string.import_failed_space
                    report.warnings.any { it.detail == YantjaArchiveImporter.NEWER_FORMAT } ->
                        R.string.import_failed_newer
                    else -> R.string.import_failed_read
                }
                ImportStatus.Cancelled -> R.string.import_cancelled_body
                ImportStatus.Interrupted -> R.string.import_interrupted_body
                else -> null
            }
            explanation?.let { Text(stringResource(it), color = MaterialTheme.colorScheme.error) }
        }
    }
    val counts = report.counts
    val rows = listOf(
        R.string.import_count_created to counts.entriesCreated,
        R.string.import_count_updated to counts.entriesUpdated,
        R.string.import_count_skipped to counts.entriesSkipped,
        R.string.import_count_trashed to counts.entriesSkippedTrashed,
        R.string.import_count_media to counts.mediaImported,
        R.string.import_count_missing to counts.mediaMissing,
    ).filterIndexed { index, (_, value) -> value > 0 || index == 0 || index == 4 }
    items(rows) { (label, value) ->
        ListItem(
            headlineContent = { Text(stringResource(label)) },
            trailingContent = { Text(value.toString(), style = MaterialTheme.typography.titleMedium) },
        )
    }
    val warnings = report.warnings.filter { it.kind != ImportWarning.Kind.Fatal || it.detail != "out-of-space" }
    if (warnings.isNotEmpty()) {
        item { SectionHeader(stringResource(R.string.import_warnings_header)) }
        items(warnings.take(MAX_WARNINGS_SHOWN)) { warning -> WarningRow(warning, actions.onOpenEntry) }
        val extra = warnings.size - MAX_WARNINGS_SHOWN
        if (extra > 0) item { Paragraph(stringResource(R.string.import_warnings_more, extra)) }
    }
    item {
        Row(Modifier.padding(16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = actions.onBack) { Text(stringResource(R.string.import_done)) }
            OutlinedButton(onClick = actions.onReset) { Text(stringResource(R.string.import_again)) }
        }
    }
}

@Composable
private fun WarningRow(warning: ImportWarning, onOpenEntry: (String) -> Unit) {
    val detail = warning.detail.orEmpty()
    val text = when (warning.kind) {
        ImportWarning.Kind.MalformedEntry ->
            stringResource(
                R.string.import_warning_malformed,
                listOfNotNull(warning.entryDate, detail).joinToString(", "),
            )
        ImportWarning.Kind.UnreadableJournal -> stringResource(R.string.import_warning_journal, detail)
        ImportWarning.Kind.UnknownTimeZone -> stringResource(R.string.import_warning_zone, detail)
        ImportWarning.Kind.UnresolvedPlaceholder -> stringResource(R.string.import_warning_placeholder, detail)
        ImportWarning.Kind.MissingMedia -> stringResource(R.string.import_warning_missing, detail)
        ImportWarning.Kind.Fatal -> stringResource(R.string.import_warning_fatal, detail)
        ImportWarning.Kind.ConflictingAttachment -> stringResource(R.string.import_warning_conflict, detail)
    }
    val entryId = warning.entryId
    ListItem(
        headlineContent = { Text(text, style = MaterialTheme.typography.bodyMedium) },
        trailingContent = entryId?.let {
            { TextButton(onClick = { onOpenEntry(it) }) { Text(stringResource(R.string.import_open_entry)) } }
        },
        modifier = if (entryId != null) Modifier.clickable { onOpenEntry(entryId) } else Modifier,
    )
}

@Composable
private fun SectionHeader(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier
            .padding(start = 16.dp, end = 16.dp, top = 8.dp)
            .semantics { heading() },
    )
}

@Composable
private fun Paragraph(text: String, color: androidx.compose.ui.graphics.Color = MaterialTheme.colorScheme.onSurface) {
    Text(
        text,
        style = MaterialTheme.typography.bodyMedium,
        color = color,
        modifier = Modifier.padding(horizontal = 16.dp),
    )
}

private const val MAX_WARNINGS_SHOWN = 200
