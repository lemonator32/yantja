package com.yantja.app.feature.trash

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.yantja.app.core.data.EntryRepository
import com.yantja.app.core.data.JournalRepository
import com.yantja.app.core.data.TrashRepository
import com.yantja.app.core.model.EntrySummary
import com.yantja.app.core.model.Journal
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

data class TrashUiState(
    val journals: List<Journal> = emptyList(),
    val entries: List<EntrySummary> = emptyList(),
    val isLoading: Boolean = true,
    val confirmingEmpty: Boolean = false,
) {
    val isEmpty: Boolean get() = journals.isEmpty() && entries.isEmpty()
}

@HiltViewModel
class TrashViewModel @Inject constructor(
    private val trash: TrashRepository,
    private val journals: JournalRepository,
    private val entries: EntryRepository,
) : ViewModel() {
    private val confirmingEmpty = MutableStateFlow(false)

    val uiState: StateFlow<TrashUiState> =
        combine(trash.observeJournals(), trash.observeEntries(), confirmingEmpty) { journals, entries, confirming ->
            TrashUiState(journals = journals, entries = entries, isLoading = false, confirmingEmpty = confirming)
        }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), TrashUiState())

    fun restoreJournal(id: String) {
        viewModelScope.launch { journals.restore(id) }
    }

    fun restoreEntry(id: String) {
        viewModelScope.launch { entries.restore(id) }
    }

    fun requestEmpty() {
        confirmingEmpty.value = true
    }

    fun cancelEmpty() {
        confirmingEmpty.value = false
    }

    fun confirmEmpty() {
        confirmingEmpty.value = false
        viewModelScope.launch { trash.empty() }
    }
}
