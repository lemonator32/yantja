package com.yantja.app.feature.journals

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.yantja.app.core.data.JournalRepository
import com.yantja.app.core.model.Journal
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** A journal waiting for the user to confirm its deletion. */
data class PendingDelete(val journal: Journal, val entryCount: Int)

data class JournalsUiState(
    val journals: List<Journal> = emptyList(),
    val isLoading: Boolean = true,
    val pendingDelete: PendingDelete? = null,
)

@HiltViewModel
class JournalsViewModel @Inject constructor(private val repository: JournalRepository) : ViewModel() {
    private val pendingDelete = MutableStateFlow<PendingDelete?>(null)

    val uiState: StateFlow<JournalsUiState> =
        combine(repository.observeJournals(), pendingDelete) { journals, pending ->
            JournalsUiState(journals = journals, isLoading = false, pendingDelete = pending)
        }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), JournalsUiState())

    fun create(name: String, color: Int) {
        if (name.isBlank()) return
        viewModelScope.launch { repository.create(name, color) }
    }

    fun update(id: String, name: String, color: Int) {
        if (name.isBlank()) return
        viewModelScope.launch { repository.update(id, name, color) }
    }

    /** Moves the journal one place towards the start (-1) or the end (+1) of the list. */
    fun move(id: String, by: Int) {
        val ids = uiState.value.journals.map { it.id }.toMutableList()
        val from = ids.indexOf(id)
        val to = from + by
        if (from < 0 || to !in ids.indices) return
        ids.add(to, ids.removeAt(from))
        viewModelScope.launch { repository.reorder(ids) }
    }

    fun requestDelete(journal: Journal) {
        viewModelScope.launch { pendingDelete.value = PendingDelete(journal, repository.countEntries(journal.id)) }
    }

    fun cancelDelete() = pendingDelete.update { null }

    fun confirmDelete() {
        val pending = pendingDelete.value ?: return
        pendingDelete.value = null
        viewModelScope.launch { repository.trash(pending.journal.id) }
    }
}
