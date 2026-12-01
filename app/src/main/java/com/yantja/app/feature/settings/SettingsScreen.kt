package com.yantja.app.feature.settings

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.yantja.app.R
import com.yantja.app.core.settings.BackupSettings
import com.yantja.app.core.ui.currentLocale
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle

@Composable
fun SettingsRoute(
    onOpenJournals: () -> Unit,
    onOpenTrash: () -> Unit,
    onOpenImport: () -> Unit,
    onOpenTags: () -> Unit,
    onOpenExport: () -> Unit = {},
    onOpenBackup: () -> Unit = {},
    viewModel: SettingsViewModel = hiltViewModel(),
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    SettingsScreen(
        uiState = uiState,
        onOpenJournals = onOpenJournals,
        onOpenTrash = onOpenTrash,
        onOpenImport = onOpenImport,
        onOpenTags = onOpenTags,
        onOpenExport = onOpenExport,
        onOpenBackup = onOpenBackup,
        onGenerateSampleData = viewModel::generateSampleData,
        network = NetworkActions(
            onSetMapTiles = viewModel::setMapTiles,
            onSetMapStyleUrl = viewModel::setMapStyleUrl,
            onSetPlaceLookup = viewModel::setPlaceLookup,
        ),
    )
}

/** The Network section's switches. */
data class NetworkActions(
    val onSetMapTiles: (Boolean) -> Unit = {},
    val onSetMapStyleUrl: (String) -> Unit = {},
    val onSetPlaceLookup: (Boolean) -> Unit = {},
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    uiState: SettingsUiState,
    onOpenJournals: () -> Unit,
    onOpenTrash: () -> Unit,
    onGenerateSampleData: () -> Unit,
    modifier: Modifier = Modifier,
    onOpenImport: () -> Unit = {},
    network: NetworkActions = NetworkActions(),
    onOpenTags: () -> Unit = {},
    onOpenExport: () -> Unit = {},
    onOpenBackup: () -> Unit = {},
) {
    var editingStyle by rememberSaveable { mutableStateOf(false) }
    Scaffold(
        modifier = modifier,
        topBar = { TopAppBar(title = { Text(stringResource(R.string.destination_settings)) }) },
    ) { padding ->
        LazyColumn(Modifier.fillMaxSize().padding(padding)) {
            item {
                ListItem(
                    headlineContent = { Text(stringResource(R.string.settings_journals)) },
                    supportingContent = { Text(stringResource(R.string.settings_journals_summary)) },
                    modifier = Modifier.clickable(onClick = onOpenJournals),
                )
            }
            item {
                ListItem(
                    headlineContent = { Text(stringResource(R.string.settings_tags)) },
                    supportingContent = { Text(stringResource(R.string.settings_tags_summary)) },
                    modifier = Modifier.clickable(onClick = onOpenTags),
                )
            }
            item {
                ListItem(
                    headlineContent = { Text(stringResource(R.string.settings_trash)) },
                    supportingContent = { Text(stringResource(R.string.settings_trash_summary)) },
                    modifier = Modifier.clickable(onClick = onOpenTrash),
                )
            }
            item {
                ListItem(
                    headlineContent = { Text(stringResource(R.string.settings_import)) },
                    supportingContent = { Text(stringResource(R.string.settings_import_summary)) },
                    modifier = Modifier.clickable(onClick = onOpenImport),
                )
            }
            item {
                ListItem(
                    headlineContent = { Text(stringResource(R.string.settings_export)) },
                    supportingContent = { Text(stringResource(R.string.settings_export_summary)) },
                    modifier = Modifier.clickable(onClick = onOpenExport),
                )
            }
            item {
                ListItem(
                    headlineContent = { Text(stringResource(R.string.settings_backup)) },
                    supportingContent = { Text(backupSummary(uiState.backup)) },
                    modifier = Modifier.clickable(onClick = onOpenBackup),
                )
            }
            item { HorizontalDivider() }
            item { SectionHeader(stringResource(R.string.settings_network_header)) }
            item {
                Text(
                    stringResource(R.string.settings_network_note),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                )
            }
            item {
                SwitchRow(
                    title = stringResource(R.string.settings_map_tiles),
                    summary = stringResource(R.string.settings_map_tiles_summary),
                    checked = uiState.network.mapTilesOn,
                    onCheckedChange = network.onSetMapTiles,
                )
            }
            item {
                ListItem(
                    headlineContent = { Text(stringResource(R.string.settings_map_style)) },
                    supportingContent = {
                        Text(stringResource(R.string.settings_map_style_summary, uiState.network.mapStyleUrl))
                    },
                    modifier = Modifier.clickable { editingStyle = true },
                )
            }
            item {
                SwitchRow(
                    title = stringResource(R.string.settings_place_lookup),
                    summary = stringResource(R.string.settings_place_lookup_summary),
                    checked = uiState.network.placeLookup,
                    onCheckedChange = network.onSetPlaceLookup,
                )
            }
            if (uiState.showDebugTools) {
                item { HorizontalDivider() }
                item { SectionHeader(stringResource(R.string.settings_debug_header)) }
                item {
                    val summary = when (uiState.sampleData) {
                        SampleDataStatus.Idle -> R.string.settings_sample_data_summary
                        SampleDataStatus.Working -> R.string.settings_sample_data_working
                        SampleDataStatus.Done -> R.string.settings_sample_data_done
                    }
                    ListItem(
                        headlineContent = { Text(stringResource(R.string.settings_sample_data)) },
                        supportingContent = { Text(stringResource(summary)) },
                        modifier = Modifier.clickable(
                            enabled = uiState.sampleData != SampleDataStatus.Working,
                            onClick = onGenerateSampleData,
                        ),
                    )
                }
            }
        }
    }

    if (editingStyle) {
        MapStyleDialog(
            initial = uiState.network.mapStyleUrl,
            onDismiss = { editingStyle = false },
            onSave = {
                network.onSetMapStyleUrl(it)
                editingStyle = false
            },
        )
    }
}

@Composable
private fun backupSummary(backup: BackupSettings): String {
    val last = backup.lastSuccessAt
    return when {
        backup.lastRunFailed -> stringResource(R.string.settings_backup_failed)
        last != null -> {
            val format = DateTimeFormatter.ofLocalizedDateTime(FormatStyle.MEDIUM, FormatStyle.SHORT)
                .withLocale(currentLocale())
            val time = format.format(Instant.ofEpochMilli(last).atZone(ZoneId.systemDefault()))
            stringResource(if (backup.isOn) R.string.settings_backup_last else R.string.settings_backup_off_last, time)
        }
        backup.isOn -> stringResource(R.string.settings_backup_none_yet)
        else -> stringResource(R.string.settings_backup_off)
    }
}

@Composable
private fun SectionHeader(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier
            .padding(start = 16.dp, top = 16.dp, bottom = 4.dp)
            .semantics { heading() },
    )
}

@Composable
private fun SwitchRow(title: String, summary: String, checked: Boolean, onCheckedChange: (Boolean) -> Unit) {
    ListItem(
        headlineContent = { Text(title) },
        supportingContent = { Text(summary) },
        trailingContent = { Switch(checked = checked, onCheckedChange = null) },
        modifier = Modifier.toggleable(value = checked, role = Role.Switch, onValueChange = onCheckedChange),
    )
}

@Composable
private fun MapStyleDialog(initial: String, onDismiss: () -> Unit, onSave: (String) -> Unit) {
    var url by rememberSaveable { mutableStateOf(initial) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.settings_map_style)) },
        text = {
            OutlinedTextField(
                value = url,
                onValueChange = { url = it.trim() },
                supportingText = { Text(stringResource(R.string.settings_map_style_hint)) },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
            )
        },
        confirmButton = { TextButton(onClick = { onSave(url) }) { Text(stringResource(R.string.action_save)) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) } },
    )
}
