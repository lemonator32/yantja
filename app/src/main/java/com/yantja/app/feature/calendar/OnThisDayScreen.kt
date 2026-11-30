package com.yantja.app.feature.calendar

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.yantja.app.R
import com.yantja.app.core.data.EntryRepository
import com.yantja.app.core.model.EntrySummary
import com.yantja.app.core.ui.CenteredMessage
import com.yantja.app.core.ui.EntrySummaryRow
import com.yantja.app.core.ui.Formatting
import com.yantja.app.core.ui.currentLocale
import dagger.hilt.android.lifecycle.HiltViewModel
import java.time.Clock
import java.time.LocalDate
import java.time.ZoneId
import javax.inject.Inject
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn

sealed interface OnThisDayUiState {
    data object Loading : OnThisDayUiState

    data class Loaded(val today: LocalDate, val entries: List<EntrySummary>) : OnThisDayUiState
}

@HiltViewModel
class OnThisDayViewModel @Inject constructor(entries: EntryRepository, clock: Clock) : ViewModel() {
    private val today = LocalDate.now(clock.withZone(ZoneId.systemDefault()))

    val uiState: StateFlow<OnThisDayUiState> = entries.onThisDay(today)
        .map<List<EntrySummary>, OnThisDayUiState> { OnThisDayUiState.Loaded(today, it) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), OnThisDayUiState.Loading)
}

@Composable
fun OnThisDayRoute(onBack: () -> Unit, onOpenEntry: (String) -> Unit, viewModel: OnThisDayViewModel = hiltViewModel()) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    OnThisDayScreen(uiState, onBack, onOpenEntry)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun OnThisDayScreen(
    uiState: OnThisDayUiState,
    onBack: () -> Unit,
    onOpenEntry: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val locale = currentLocale()
    Scaffold(
        modifier = modifier,
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.on_this_day_title)) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(
                            Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = stringResource(R.string.on_this_day_back),
                        )
                    }
                },
            )
        },
    ) { padding ->
        when (uiState) {
            OnThisDayUiState.Loading -> Unit
            is OnThisDayUiState.Loaded -> if (uiState.entries.isEmpty()) {
                CenteredMessage(body = stringResource(R.string.on_this_day_empty), modifier = Modifier.padding(padding))
            } else {
                LazyColumn(Modifier.fillMaxSize().padding(padding)) {
                    // Entries arrive grouped by day, most recent year first.
                    uiState.entries.groupBy { it.localDate }.forEach { (date, dayEntries) ->
                        val yearsAgo = uiState.today.year - date.year
                        item(key = "header-$date", contentType = "header") {
                            Text(
                                text = pluralStringResource(R.plurals.on_this_day_years_ago, yearsAgo, yearsAgo) +
                                    " · " + Formatting.longDate(date, locale),
                                style = MaterialTheme.typography.titleSmall,
                                color = MaterialTheme.colorScheme.primary,
                                modifier = Modifier
                                    .padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 4.dp)
                                    .semantics { heading() },
                            )
                        }
                        items(dayEntries, key = { it.id }, contentType = { "entry" }) { entry ->
                            EntrySummaryRow(entry, onClick = { onOpenEntry(entry.id) })
                        }
                    }
                }
            }
        }
    }
}
