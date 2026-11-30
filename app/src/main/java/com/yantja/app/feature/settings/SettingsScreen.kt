package com.yantja.app.feature.settings

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.yantja.app.R

@Composable
fun SettingsRoute(
    onOpenJournals: () -> Unit,
    onOpenTrash: () -> Unit,
    onOpenImport: () -> Unit,
    viewModel: SettingsViewModel = hiltViewModel(),
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    SettingsScreen(
        uiState = uiState,
        onOpenJournals = onOpenJournals,
        onOpenTrash = onOpenTrash,
        onOpenImport = onOpenImport,
        onGenerateSampleData = viewModel::generateSampleData,
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    uiState: SettingsUiState,
    onOpenJournals: () -> Unit,
    onOpenTrash: () -> Unit,
    onGenerateSampleData: () -> Unit,
    modifier: Modifier = Modifier,
    onOpenImport: () -> Unit = {},
) {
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
            if (uiState.showDebugTools) {
                item { HorizontalDivider() }
                item {
                    Text(
                        stringResource(R.string.settings_debug_header),
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier
                            .padding(start = 16.dp, top = 16.dp, bottom = 4.dp)
                            .semantics { heading() },
                    )
                }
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
}
