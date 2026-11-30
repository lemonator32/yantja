package com.yantja.app.feature.timeline

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.paging.PagingData
import androidx.paging.cachedIn
import androidx.paging.insertSeparators
import androidx.paging.map
import com.yantja.app.core.data.EntryRepository
import com.yantja.app.core.data.JournalRepository
import com.yantja.app.core.model.EntrySummary
import com.yantja.app.core.model.Journal
import dagger.hilt.android.lifecycle.HiltViewModel
import java.time.Clock
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import javax.inject.Inject
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn

data class TimelineUiState(
    val journals: List<Journal> = emptyList(),
    /** The journal the timeline is filtered to; `null` shows every journal. */
    val selectedJournal: Journal? = null,
    /** Entries from today's date in earlier years, for the On This Day card; empty hides it. */
    val onThisDay: List<EntrySummary> = emptyList(),
)

sealed interface TimelineItem {
    data class MonthHeader(val month: YearMonth) : TimelineItem

    data class Row(val entry: EntrySummary) : TimelineItem
}

@HiltViewModel
class TimelineViewModel @Inject constructor(
    private val savedStateHandle: SavedStateHandle,
    journalRepository: JournalRepository,
    entryRepository: EntryRepository,
    clock: Clock,
) : ViewModel() {
    private val filter = savedStateHandle.getStateFlow<String?>(KEY_JOURNAL_FILTER, null)

    // Read once per screen visit; a timeline left open past midnight keeps yesterday's card until it is reopened.
    private val today = LocalDate.now(clock.withZone(ZoneId.systemDefault()))

    @OptIn(ExperimentalCoroutinesApi::class)
    private val onThisDay = filter.flatMapLatest { entryRepository.onThisDay(today, it) }

    val uiState: StateFlow<TimelineUiState> =
        combine(journalRepository.observeJournals(), filter, onThisDay) { journals, journalId, memories ->
            val selected = journals.firstOrNull { it.id == journalId }
            // The filtered journal was deleted: fall back to showing everything.
            if (journalId != null && selected == null) savedStateHandle[KEY_JOURNAL_FILTER] = null
            TimelineUiState(journals = journals, selectedJournal = selected, onThisDay = memories)
        }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), TimelineUiState())

    @OptIn(ExperimentalCoroutinesApi::class)
    val items: Flow<PagingData<TimelineItem>> = filter
        .flatMapLatest { entryRepository.timeline(it) }
        .map { page -> page.map { TimelineItem.Row(it) }.withMonthHeaders() }
        .cachedIn(viewModelScope)

    fun selectJournal(journalId: String?) {
        savedStateHandle[KEY_JOURNAL_FILTER] = journalId
    }

    private companion object {
        const val KEY_JOURNAL_FILTER = "journalFilter"
    }
}

/** Puts a month header before the first entry of each month. Entries arrive newest first. */
internal fun PagingData<TimelineItem.Row>.withMonthHeaders(): PagingData<TimelineItem> =
    insertSeparators<TimelineItem.Row, TimelineItem> { before, after ->
        val month = after?.let { YearMonth.from(it.entry.localDate) } ?: return@insertSeparators null
        if (before == null || YearMonth.from(before.entry.localDate) != month) TimelineItem.MonthHeader(month) else null
    }
