package com.yantja.app.feature.search

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.navigation.toRoute
import androidx.paging.PagingData
import androidx.paging.cachedIn
import com.yantja.app.core.data.JournalRepository
import com.yantja.app.core.data.SearchRepository
import com.yantja.app.core.data.TagRepository
import com.yantja.app.core.model.AttachmentKind
import com.yantja.app.core.model.Journal
import com.yantja.app.core.model.SearchFilters
import com.yantja.app.core.model.SearchResult
import com.yantja.app.core.model.TagCount
import com.yantja.app.navigation.SearchRoute
import dagger.hilt.android.lifecycle.HiltViewModel
import java.time.LocalDate
import javax.inject.Inject
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update

data class SearchUiState(
    val filters: SearchFilters = SearchFilters(),
    val journals: List<Journal> = emptyList(),
    val tags: List<TagCount> = emptyList(),
)

@OptIn(ExperimentalCoroutinesApi::class, FlowPreview::class)
@HiltViewModel
class SearchViewModel @Inject constructor(
    savedStateHandle: SavedStateHandle,
    journalRepository: JournalRepository,
    tagRepository: TagRepository,
    searchRepository: SearchRepository,
) : ViewModel() {
    private val filters = MutableStateFlow(
        SearchFilters(tagIds = setOfNotNull(savedStateHandle.toRoute<SearchRoute>().tagId)),
    )

    val uiState: StateFlow<SearchUiState> = combine(
        filters,
        journalRepository.observeJournals(),
        tagRepository.observeWithCounts(),
    ) { filters, journals, tags ->
        // A chosen journal or tag that has since been deleted or merged would hide every result.
        val journalIds = journals.map { it.id }.toSet()
        val tagIds = tags.map { it.tag.id }.toSet()
        val live = filters.copy(
            journalIds = filters.journalIds intersect journalIds,
            tagIds = filters.tagIds intersect tagIds,
        )
        if (live != filters) this.filters.value = live
        SearchUiState(filters = live, journals = journals, tags = tags)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), SearchUiState(filters = filters.value))

    /** Typing waits for a short pause before searching; a tapped filter, or clearing the text, searches at once. */
    val results: Flow<PagingData<SearchResult>> = combine(
        filters.map { it.text.trim() }.distinctUntilChanged().debounce { if (it.isEmpty()) 0L else TYPING_DEBOUNCE_MS },
        filters.map { it.copy(text = "") }.distinctUntilChanged(),
    ) { text, others -> others.copy(text = text) }
        .flatMapLatest { if (it.isEmpty) flowOf(PagingData.empty()) else searchRepository.search(it) }
        .cachedIn(viewModelScope)

    fun setText(text: String) = filters.update { it.copy(text = text) }

    fun setJournals(ids: Set<String>) = filters.update { it.copy(journalIds = ids) }

    fun setTags(ids: Set<String>) = filters.update { it.copy(tagIds = ids) }

    fun setDates(from: LocalDate?, to: LocalDate?) = filters.update { it.copy(from = from, to = to) }

    fun toggleFavorites() = filters.update { it.copy(favoritesOnly = !it.favoritesOnly) }

    fun toggleLocation() = filters.update { it.copy(hasLocation = !it.hasLocation) }

    fun toggleKind(kind: AttachmentKind) = filters.update {
        it.copy(attachmentKinds = if (kind in it.attachmentKinds) it.attachmentKinds - kind else it.attachmentKinds + kind)
    }

    fun clearFilters() = filters.update { SearchFilters(text = it.text) }

    private companion object {
        const val TYPING_DEBOUNCE_MS = 250L
    }
}
