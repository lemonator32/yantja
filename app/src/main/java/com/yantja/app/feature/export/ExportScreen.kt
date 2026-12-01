package com.yantja.app.feature.export

import android.Manifest
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.yantja.app.R
import com.yantja.app.core.ui.Choice
import com.yantja.app.core.ui.ChoiceDialog
import com.yantja.app.core.ui.DatesDialog
import com.yantja.app.feature.export.pdf.PdfOptions
import com.yantja.app.feature.export.pdf.PdfPageSize
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle

@Composable
fun ExportRoute(onBack: () -> Unit, viewModel: ExportViewModel = hiltViewModel()) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    // The MIME type is fixed when the launcher is made, so there is one per type.
    val createZip = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) {
        viewModel.onDestinationChosen(it)
    }
    val createPdf = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/pdf")) {
        viewModel.onDestinationChosen(it)
    }
    val askNotifications = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { }
    ExportScreen(
        uiState = uiState,
        actions = ExportActions(
            onBack = onBack,
            onSetFormat = viewModel::setFormat,
            onSetJournals = viewModel::setJournals,
            onSetTags = viewModel::setTags,
            onSetDates = viewModel::setDates,
            onSetPdfOptions = viewModel::setPdfOptions,
            onExport = {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    askNotifications.launch(Manifest.permission.POST_NOTIFICATIONS)
                }
                val launcher = if (uiState.choices.format == ExportFormat.Pdf) createPdf else createZip
                launcher.launch(viewModel.suggestedName())
            },
            onCancel = viewModel::cancel,
            onReset = viewModel::reset,
        ),
    )
}

data class ExportActions(
    val onBack: () -> Unit = {},
    val onSetFormat: (ExportFormat) -> Unit = {},
    val onSetJournals: (Set<String>) -> Unit = {},
    val onSetTags: (Set<String>) -> Unit = {},
    val onSetDates: (LocalDate?, LocalDate?) -> Unit = { _, _ -> },
    val onSetPdfOptions: (PdfOptions) -> Unit = {},
    val onExport: () -> Unit = {},
    val onCancel: () -> Unit = {},
    val onReset: () -> Unit = {},
)

private enum class ScopeDialog { Journals, Tags, Dates }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ExportScreen(uiState: ExportUiState, actions: ExportActions, modifier: Modifier = Modifier) {
    var dialog by rememberSaveable { mutableStateOf<ScopeDialog?>(null) }
    Scaffold(
        modifier = modifier,
        topBar = {
            TopAppBar(
                title = {
                    val title = if (uiState.entryId != null) R.string.export_entry_title else R.string.export_title
                    Text(stringResource(title))
                },
                navigationIcon = {
                    IconButton(onClick = actions.onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.action_back))
                    }
                },
            )
        },
    ) { padding ->
        Column(
            Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            when (val work = uiState.work) {
                ExportState.Idle -> Choices(uiState, actions) { dialog = it }
                is ExportState.Running -> Running(work, actions)
                is ExportState.Finished -> Finished(work, actions)
                ExportState.Failed -> Failed(actions)
            }
        }
    }

    val choices = uiState.choices
    when (dialog) {
        ScopeDialog.Journals -> ChoiceDialog(
            title = stringResource(R.string.export_journals),
            options = uiState.journals.map { Choice(it.id, it.name, color = it.color) },
            selected = choices.journalIds,
            note = stringResource(R.string.export_all_when_none),
            onDismiss = { dialog = null },
            onConfirm = {
                actions.onSetJournals(it)
                dialog = null
            },
        )
        ScopeDialog.Tags -> ChoiceDialog(
            title = stringResource(R.string.export_tags),
            options = uiState.tags.map { Choice(it.id, it.name) },
            selected = choices.tagIds,
            note = stringResource(R.string.export_tags_note),
            empty = stringResource(R.string.export_no_tags),
            onDismiss = { dialog = null },
            onConfirm = {
                actions.onSetTags(it)
                dialog = null
            },
        )
        ScopeDialog.Dates -> DatesDialog(
            title = stringResource(R.string.export_dates),
            from = choices.from,
            to = choices.to,
            onDismiss = { dialog = null },
            onConfirm = { from, to ->
                actions.onSetDates(from, to)
                dialog = null
            },
        )
        null -> Unit
    }
}

@Composable
private fun Choices(uiState: ExportUiState, actions: ExportActions, onOpen: (ScopeDialog) -> Unit) {
    val choices = uiState.choices
    SectionHeader(stringResource(R.string.export_format_header))
    ExportFormat.entries.forEach { format ->
        val selected = format == choices.format
        ListItem(
            headlineContent = { Text(stringResource(format.label())) },
            supportingContent = { Text(stringResource(format.summary())) },
            leadingContent = { RadioButton(selected = selected, onClick = null) },
            modifier = Modifier.selectable(selected, role = Role.RadioButton) { actions.onSetFormat(format) },
        )
    }
    if (choices.format == ExportFormat.Pdf) PdfChoices(choices.pdf, actions.onSetPdfOptions)
    if (uiState.entryId == null) {
        HorizontalDivider()
        SectionHeader(stringResource(R.string.export_scope_header))
        val all = stringResource(R.string.export_all)
        ScopeRow(
            title = stringResource(R.string.export_journals),
            value = if (choices.journalIds.isEmpty()) {
                all
            } else {
                uiState.journals.filter { it.id in choices.journalIds }.joinToString { it.name }
            },
        ) { onOpen(ScopeDialog.Journals) }
        ScopeRow(
            title = stringResource(R.string.export_tags),
            value = if (choices.tagIds.isEmpty()) {
                all
            } else {
                uiState.tags.filter { it.id in choices.tagIds }.joinToString { it.name }
            },
        ) { onOpen(ScopeDialog.Tags) }
        ScopeRow(
            title = stringResource(R.string.export_dates),
            value = datesLabel(choices.from, choices.to) ?: stringResource(R.string.export_all_dates),
        ) { onOpen(ScopeDialog.Dates) }
        val note = when {
            choices.format == ExportFormat.Archive && choices.isEverything -> R.string.export_note_backup
            choices.format == ExportFormat.Archive -> R.string.export_note_partial_archive
            else -> R.string.export_note_reading
        }
        Paragraph(stringResource(note))
    }
    Button(onClick = actions.onExport, modifier = Modifier.padding(16.dp)) {
        Text(stringResource(R.string.export_start))
    }
}

@Composable
private fun PdfChoices(options: PdfOptions, onChange: (PdfOptions) -> Unit) {
    HorizontalDivider()
    SectionHeader(stringResource(R.string.export_pdf_header))
    PdfPageSize.entries.forEach { size ->
        val selected = size == options.pageSize
        ListItem(
            headlineContent = {
                val label = if (size == PdfPageSize.A4) R.string.export_pdf_a4 else R.string.export_pdf_letter
                Text(stringResource(label))
            },
            leadingContent = { RadioButton(selected = selected, onClick = null) },
            modifier = Modifier.selectable(
                selected,
                role = Role.RadioButton,
            ) { onChange(options.copy(pageSize = size)) },
        )
    }
    SwitchItem(stringResource(R.string.export_pdf_photos), options.includePhotos) {
        onChange(options.copy(includePhotos = it))
    }
    SwitchItem(stringResource(R.string.export_pdf_metadata), options.includeMetadata) {
        onChange(options.copy(includeMetadata = it))
    }
}

@Composable
private fun SwitchItem(title: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    ListItem(
        headlineContent = { Text(title) },
        trailingContent = { Switch(checked = checked, onCheckedChange = null) },
        modifier = Modifier.toggleable(value = checked, role = Role.Switch, onValueChange = onChange),
    )
}

@Composable
private fun ScopeRow(title: String, value: String, onClick: () -> Unit) {
    ListItem(
        headlineContent = { Text(title) },
        supportingContent = { Text(value) },
        modifier = Modifier.clickable(onClick = onClick),
    )
}

@Composable
private fun datesLabel(from: LocalDate?, to: LocalDate?): String? {
    if (from == null && to == null) return null
    val format = DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM)
    return when {
        from != null && to != null ->
            stringResource(R.string.export_dates_between, format.format(from), format.format(to))
        from != null -> stringResource(R.string.export_dates_from, format.format(from))
        else -> stringResource(R.string.export_dates_until, format.format(to!!))
    }
}

@Composable
private fun Running(work: ExportState.Running, actions: ExportActions) {
    Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(stringResource(R.string.export_running), style = MaterialTheme.typography.titleMedium)
        val fraction = work.progress?.fraction
        if (fraction != null) {
            LinearProgressIndicator(progress = { fraction }, modifier = Modifier.fillMaxWidth())
        } else {
            LinearProgressIndicator(Modifier.fillMaxWidth())
        }
        Text(
            stringResource(R.string.export_running_note),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        OutlinedButton(onClick = actions.onCancel) { Text(stringResource(R.string.action_cancel)) }
    }
}

@Composable
private fun Finished(work: ExportState.Finished, actions: ExportActions) {
    Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(
            stringResource(R.string.export_done_title),
            style = MaterialTheme.typography.titleLarge,
            modifier = Modifier.semantics { heading() },
        )
        val result = work.result
        Text(
            stringResource(
                R.string.export_done_counts,
                pluralStringResource(R.plurals.import_summary_entries, result.entries, result.entries),
                pluralStringResource(R.plurals.import_summary_media, result.mediaFiles, result.mediaFiles),
            ),
        )
        if (work.missingMedia > 0) {
            Text(
                pluralStringResource(R.plurals.export_missing_media, work.missingMedia, work.missingMedia),
                color = MaterialTheme.colorScheme.error,
            )
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = actions.onBack) { Text(stringResource(R.string.action_done)) }
            OutlinedButton(onClick = actions.onReset) { Text(stringResource(R.string.export_another)) }
        }
    }
}

@Composable
private fun Failed(actions: ExportActions) {
    Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(
            stringResource(R.string.export_failed_title),
            style = MaterialTheme.typography.titleLarge,
            modifier = Modifier.semantics { heading() },
        )
        Text(stringResource(R.string.export_failed_body), color = MaterialTheme.colorScheme.error)
        OutlinedButton(onClick = actions.onReset) { Text(stringResource(R.string.export_try_again)) }
    }
}

private fun ExportFormat.label() = when (this) {
    ExportFormat.Archive -> R.string.export_format_archive
    ExportFormat.Markdown -> R.string.export_format_markdown
    ExportFormat.DayOne -> R.string.export_format_dayone
    ExportFormat.Pdf -> R.string.export_format_pdf
}

private fun ExportFormat.summary() = when (this) {
    ExportFormat.Archive -> R.string.export_format_archive_summary
    ExportFormat.Markdown -> R.string.export_format_markdown_summary
    ExportFormat.DayOne -> R.string.export_format_dayone_summary
    ExportFormat.Pdf -> R.string.export_format_pdf_summary
}

@Composable
private fun SectionHeader(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 12.dp).semantics { heading() },
    )
}

@Composable
private fun Paragraph(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
    )
}
