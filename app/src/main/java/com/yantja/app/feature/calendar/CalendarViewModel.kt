package com.yantja.app.feature.calendar

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.yantja.app.core.data.EntryRepository
import com.yantja.app.core.model.EntrySummary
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
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn

data class CalendarUiState(
    val today: LocalDate,
    val month: YearMonth,
    /** The day whose entries are listed under the grid; null lists nothing. */
    val selectedDay: LocalDate? = null,
    val dayEntries: List<EntrySummary> = emptyList(),
    /** Years the month picker offers: from the first entry's year (or earlier) to next year. */
    val years: IntRange,
)

@HiltViewModel
class CalendarViewModel @Inject constructor(
    private val savedStateHandle: SavedStateHandle,
    private val entries: EntryRepository,
    clock: Clock,
) : ViewModel() {
    val today: LocalDate = LocalDate.now(clock.withZone(ZoneId.systemDefault()))

    private val month = savedStateHandle.getStateFlow(KEY_MONTH, YearMonth.from(today).toString())
    private val selectedDay = savedStateHandle.getStateFlow<String?>(KEY_DAY, null)

    @OptIn(ExperimentalCoroutinesApi::class)
    private val dayEntries: Flow<List<EntrySummary>> = selectedDay.flatMapLatest { day ->
        if (day == null) flowOf(emptyList()) else entries.onDate(LocalDate.parse(day), journalId = null)
    }

    private val years: Flow<IntRange> = entries.dateRange().map { range ->
        val first = minOf(range?.start?.year ?: today.year, today.year - 10)
        val last = maxOf(range?.endInclusive?.year ?: today.year, today.year + 1)
        first..last
    }

    val uiState: StateFlow<CalendarUiState> =
        combine(month, selectedDay, dayEntries, years) { month, day, dayEntries, years ->
            CalendarUiState(
                today = today,
                month = YearMonth.parse(month),
                selectedDay = day?.let(LocalDate::parse),
                dayEntries = dayEntries,
                years = years,
            )
        }.stateIn(
            viewModelScope,
            SharingStarted.WhileSubscribed(5_000),
            CalendarUiState(today = today, month = YearMonth.from(today), years = today.year - 10..today.year + 1),
        )

    /** Day counts for [month]; each pager page collects its own, so swiping only queries months in view. */
    fun dayCounts(month: YearMonth): Flow<Map<LocalDate, Int>> = entries.dayCounts(month, journalId = null)

    fun showMonth(month: YearMonth) {
        if (month.toString() == this.month.value) return
        savedStateHandle[KEY_MONTH] = month.toString()
        // A selection in another month would list entries the grid no longer shows.
        if (selectedDay.value?.let { YearMonth.from(LocalDate.parse(it)) } != month) savedStateHandle[KEY_DAY] = null
    }

    fun selectDay(day: LocalDate?) {
        savedStateHandle[KEY_DAY] = day?.toString()
    }

    private companion object {
        const val KEY_MONTH = "month"
        const val KEY_DAY = "day"
    }
}
