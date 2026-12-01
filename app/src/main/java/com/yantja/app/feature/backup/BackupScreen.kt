package com.yantja.app.feature.backup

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
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.yantja.app.R
import com.yantja.app.core.settings.BackupFrequency
import com.yantja.app.core.settings.BackupSettings
import com.yantja.app.core.ui.currentLocale
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle

@Composable
fun BackupRoute(onBack: () -> Unit, viewModel: BackupViewModel = hiltViewModel()) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val pickFolder = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) {
        viewModel.onFolderChosen(it)
    }
    // Needed for the warning when backups stop working; backups run without it.
    val askNotifications = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { }
    BackupScreen(
        uiState = uiState,
        actions = BackupActions(
            onBack = onBack,
            onChooseFolder = {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    askNotifications.launch(Manifest.permission.POST_NOTIFICATIONS)
                }
                pickFolder.launch(uiState.settings.folder?.let(android.net.Uri::parse))
            },
            onSetEnabled = viewModel::setEnabled,
            onSetFrequency = viewModel::setFrequency,
            onSetChargingOnly = viewModel::setChargingOnly,
            onSetKeep = viewModel::setKeep,
            onBackUpNow = viewModel::backUpNow,
        ),
    )
}

data class BackupActions(
    val onBack: () -> Unit = {},
    val onChooseFolder: () -> Unit = {},
    val onSetEnabled: (Boolean) -> Unit = {},
    val onSetFrequency: (BackupFrequency) -> Unit = {},
    val onSetChargingOnly: (Boolean) -> Unit = {},
    val onSetKeep: (Int) -> Unit = {},
    val onBackUpNow: () -> Unit = {},
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BackupScreen(uiState: BackupUiState, actions: BackupActions, modifier: Modifier = Modifier) {
    var choosingKeep by rememberSaveable { mutableStateOf(false) }
    val settings = uiState.settings
    val hasFolder = settings.folder != null
    Scaffold(
        modifier = modifier,
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.backup_title)) },
                navigationIcon = {
                    IconButton(onClick = actions.onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.action_back))
                    }
                },
            )
        },
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState())) {
            Paragraph(stringResource(R.string.backup_intro))
            ListItem(
                headlineContent = { Text(stringResource(R.string.backup_folder)) },
                supportingContent = {
                    Text(uiState.folderName ?: stringResource(R.string.backup_folder_none))
                },
                modifier = Modifier.clickable(onClick = actions.onChooseFolder),
            )
            if (uiState.folderError) {
                Paragraph(stringResource(R.string.backup_folder_error), MaterialTheme.colorScheme.error)
            }
            Status(settings, uiState.running)
            Row(
                Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Button(onClick = actions.onBackUpNow, enabled = hasFolder && !uiState.running) {
                    Text(stringResource(R.string.backup_now))
                }
            }
            HorizontalDivider()
            SectionHeader(stringResource(R.string.backup_schedule_header))
            SwitchRow(
                title = stringResource(R.string.backup_automatic),
                summary = stringResource(
                    if (hasFolder) R.string.backup_automatic_summary else R.string.backup_automatic_needs_folder,
                ),
                checked = settings.isOn,
                enabled = hasFolder,
                onCheckedChange = actions.onSetEnabled,
            )
            if (settings.isOn) {
                BackupFrequency.entries.forEach { frequency ->
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .selectable(
                                selected = settings.frequency == frequency,
                                role = Role.RadioButton,
                                onClick = { actions.onSetFrequency(frequency) },
                            )
                            .padding(horizontal = 16.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RadioButton(selected = settings.frequency == frequency, onClick = null)
                        Text(stringResource(frequency.label), Modifier.padding(start = 16.dp))
                    }
                }
                SwitchRow(
                    title = stringResource(R.string.backup_charging_only),
                    summary = stringResource(R.string.backup_charging_only_summary),
                    checked = settings.chargingOnly,
                    onCheckedChange = actions.onSetChargingOnly,
                )
            }
            ListItem(
                headlineContent = { Text(stringResource(R.string.backup_keep)) },
                supportingContent = {
                    Text(pluralStringResource(R.plurals.backup_keep_summary, settings.keep, settings.keep))
                },
                modifier = Modifier.clickable { choosingKeep = true },
            )
            HorizontalDivider()
            Paragraph(stringResource(R.string.backup_restore_note), MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }

    if (choosingKeep) {
        KeepDialog(
            current = settings.keep,
            onDismiss = { choosingKeep = false },
            onChoose = {
                actions.onSetKeep(it)
                choosingKeep = false
            },
        )
    }
}

private val BackupFrequency.label: Int
    get() = when (this) {
        BackupFrequency.Daily -> R.string.backup_daily
        BackupFrequency.Weekly -> R.string.backup_weekly
    }

@Composable
private fun Status(settings: BackupSettings, running: Boolean) {
    val locale = currentLocale()
    val format = DateTimeFormatter.ofLocalizedDateTime(FormatStyle.MEDIUM, FormatStyle.SHORT).withLocale(locale)
    fun time(millis: Long) = format.format(Instant.ofEpochMilli(millis).atZone(ZoneId.systemDefault()))
    Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (running) {
            Text(stringResource(R.string.backup_running), style = MaterialTheme.typography.bodyMedium)
            LinearProgressIndicator(Modifier.fillMaxWidth())
        }
        val last = settings.lastSuccessAt
        val lastText = if (last != null) stringResource(R.string.backup_last, time(last)) else null
        Text(
            lastText ?: stringResource(R.string.backup_never),
            style = MaterialTheme.typography.bodyMedium,
        )
        val failedAt = settings.lastFailureAt
        if (settings.lastRunFailed && failedAt != null && !running) {
            Text(
                stringResource(R.string.backup_last_failed, time(failedAt)),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.error,
            )
        }
    }
}

@Composable
private fun KeepDialog(current: Int, onDismiss: () -> Unit, onChoose: (Int) -> Unit) {
    val choices = (BackupSettings.KEEP_CHOICES + current).distinct().sorted()
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.backup_keep)) },
        text = {
            Column {
                choices.forEach { count ->
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .selectable(selected = count == current, role = Role.RadioButton) { onChoose(count) }
                            .padding(vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RadioButton(selected = count == current, onClick = null)
                        Text(
                            pluralStringResource(R.plurals.backup_keep_summary, count, count),
                            Modifier.padding(start = 16.dp),
                        )
                    }
                }
            }
        },
        confirmButton = {},
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) } },
    )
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
private fun Paragraph(text: String, color: Color = MaterialTheme.colorScheme.onSurface) {
    Text(
        text,
        style = MaterialTheme.typography.bodyMedium,
        color = color,
        modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
    )
}

@Composable
private fun SwitchRow(
    title: String,
    summary: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    enabled: Boolean = true,
) {
    ListItem(
        headlineContent = { Text(title) },
        supportingContent = { Text(summary) },
        trailingContent = { Switch(checked = checked, onCheckedChange = null, enabled = enabled) },
        modifier = Modifier.toggleable(
            value = checked,
            enabled = enabled,
            role = Role.Switch,
            onValueChange = onCheckedChange,
        ),
    )
}
