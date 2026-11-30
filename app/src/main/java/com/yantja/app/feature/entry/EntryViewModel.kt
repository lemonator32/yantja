package com.yantja.app.feature.entry

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.navigation.toRoute
import com.yantja.app.core.data.ApplicationScope
import com.yantja.app.core.data.DefaultJournalName
import com.yantja.app.core.data.EntryRepository
import com.yantja.app.core.data.JournalRepository
import com.yantja.app.core.model.Entry
import com.yantja.app.core.model.Ids
import com.yantja.app.core.model.Journal
import com.yantja.app.core.model.Tag
import com.yantja.app.navigation.EntryRoute
import dagger.hilt.android.lifecycle.HiltViewModel
import java.time.Clock
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import javax.inject.Inject
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

sealed interface EntryUiState {
    data object Loading : EntryUiState

    data object NotFound : EntryUiState

    data class Editing(
        val entry: Entry,
        val journals: List<Journal>,
        val knownTags: List<Tag>,
        val canUndo: Boolean,
        val canRedo: Boolean,
        /** Set once the entry has gone to the trash; the screen acknowledges it by leaving. */
        val trashed: Boolean = false,
    ) : EntryUiState {
        val journal: Journal? get() = journals.firstOrNull { it.id == entry.journalId }
    }
}

@HiltViewModel
class EntryViewModel @Inject constructor(
    private val savedStateHandle: SavedStateHandle,
    private val entries: EntryRepository,
    private val journals: JournalRepository,
    private val clock: Clock,
    @ApplicationScope private val applicationScope: CoroutineScope,
    @DefaultJournalName private val defaultJournalName: String,
) : ViewModel() {
    private val route = savedStateHandle.toRoute<EntryRoute>()

    private val _uiState = MutableStateFlow<EntryUiState>(EntryUiState.Loading)
    val uiState: StateFlow<EntryUiState> = _uiState.asStateFlow()

    private val history = UndoHistory<String>()
    private val autosaver = Autosaver<Entry>(applicationScope) { entries.save(it) }

    /** True when this screen started the entry, so leaving it empty discards it rather than trashing it. */
    private var isNew = false

    /** True once anything has been changed in this session. Untouched entries are never rewritten. */
    private var dirty = false

    /** True once the entry has a row in the database. A new entry gets one with its first character. */
    private var stored = false
    private var closed = false

    init {
        viewModelScope.launch { load() }
    }

    private suspend fun load() {
        val newEntryId = savedStateHandle.get<String>(KEY_NEW_ENTRY_ID)
        val id = route.entryId ?: newEntryId
        val existing = id?.let { entries.get(it) }
        val entry = when {
            // After process death a new entry that already had text comes back from the database.
            existing != null -> existing.also {
                isNew = newEntryId != null
                stored = true
            }
            route.entryId != null -> {
                _uiState.value = EntryUiState.NotFound
                return
            }
            else -> newEntry(id = newEntryId ?: Ids.newId()).also {
                isNew = true
                savedStateHandle[KEY_NEW_ENTRY_ID] = it.id
            }
        }
        _uiState.value = EntryUiState.Editing(
            entry = entry,
            journals = journals.observeJournals().first(),
            knownTags = entries.observeTags().first(),
            canUndo = false,
            canRedo = false,
        )
        journals.observeJournals().onEach { list ->
            updateEditing {
                it.copy(
                    journals = list,
                )
            }
        }.launchIn(viewModelScope)
        entries.observeTags().onEach { list -> updateEditing { it.copy(knownTags = list) } }.launchIn(viewModelScope)
    }

    private suspend fun newEntry(id: String): Entry {
        val active = journals.observeJournals().first()
        val journal = active.firstOrNull { it.id == route.journalId }
            ?: active.firstOrNull()
            ?: journals.defaultJournal(defaultJournalName)
        val now = clock.instant()
        return Entry(
            id = id,
            journalId = journal.id,
            body = "",
            entryAt = now,
            timeZone = ZoneId.systemDefault(),
            createdAt = now,
            modifiedAt = now,
        )
    }

    fun onBodyChange(body: String) {
        val state = _uiState.value as? EntryUiState.Editing ?: return
        if (body == state.entry.body) return
        history.record(state.entry.body, clock.millis())
        edit { it.copy(body = body) }
    }

    fun undo() = applyHistory { history.undo(it) }

    fun redo() = applyHistory { history.redo(it) }

    private fun applyHistory(step: (String) -> String?) {
        val state = _uiState.value as? EntryUiState.Editing ?: return
        val body = step(state.entry.body) ?: return
        edit { it.copy(body = body) }
    }

    fun toggleFavorite() = edit { it.copy(isFavorite = !it.isFavorite) }

    fun setJournal(journalId: String) = edit { it.copy(journalId = journalId) }

    fun setAllDay(allDay: Boolean) = edit { it.copy(isAllDay = allDay) }

    /** Changes the calendar day, keeping the time of day in the entry's zone. */
    fun setDate(date: LocalDate) = edit { entry ->
        val local = entry.entryAt.atZone(entry.timeZone).toLocalDateTime()
        entry.copy(entryAt = LocalDateTime.of(date, local.toLocalTime()).atZone(entry.timeZone).toInstant())
    }

    fun setTime(time: LocalTime) = edit { entry ->
        val local = entry.entryAt.atZone(entry.timeZone).toLocalDate()
        entry.copy(entryAt = LocalDateTime.of(local, time).atZone(entry.timeZone).toInstant())
    }

    /**
     * Changes the zone while keeping the wall-clock date and time, which is what someone backfilling a travel
     * entry means: "it was 9 pm, in Tokyo". The instant moves accordingly.
     */
    fun setTimeZone(zone: ZoneId) = edit { entry ->
        val local = entry.entryAt.atZone(entry.timeZone).toLocalDateTime()
        entry.copy(timeZone = zone, entryAt = local.atZone(zone).toInstant())
    }

    fun addTag(name: String) {
        val trimmed = name.trim()
        if (trimmed.isEmpty()) return
        edit { entry ->
            if (entry.tags.any { it.name.equals(trimmed, ignoreCase = true) }) {
                entry
            } else {
                val known = (_uiState.value as? EntryUiState.Editing)
                    ?.knownTags
                    ?.firstOrNull { it.name.equals(trimmed, ignoreCase = true) }
                // A blank ID tells the repository to match the tag by name or create it.
                entry.copy(
                    tags = (entry.tags + (known ?: Tag(id = "", name = trimmed))).sortedBy { it.name.lowercase() },
                )
            }
        }
    }

    fun removeTag(tag: Tag) = edit { entry ->
        entry.copy(tags = entry.tags.filterNot { it.name.equals(tag.name, ignoreCase = true) })
    }

    /** Writes pending edits now; called when the screen stops. */
    fun flush() {
        autosaver.flush()
    }

    fun moveToTrash() {
        val state = _uiState.value as? EntryUiState.Editing ?: return
        closed = true
        val entry = state.entry
        // The pending save goes first so it cannot resurrect the entry after it is trashed.
        autosaver.flush {
            when {
                !stored -> Unit
                isNew && entry.isDraft -> entries.deleteDraft(entry.id)
                else -> entries.trash(entry.id)
            }
        }
        _uiState.value = state.copy(trashed = true)
    }

    override fun onCleared() {
        if (closed) return
        closed = true
        val state = _uiState.value as? EntryUiState.Editing ?: return
        val entry = state.entry
        autosaver.flush {
            when {
                !stored || !entry.isDraft -> Unit
                // Nothing worth keeping was ever written.
                isNew -> entries.deleteDraft(entry.id)
                // An existing entry emptied by the user goes to the trash, where it can still be restored.
                dirty -> entries.trash(entry.id)
            }
        }
    }

    private fun edit(transform: (Entry) -> Entry) {
        if (closed) return
        var changed: Entry? = null
        updateEditing { state ->
            val next = transform(state.entry)
            if (next == state.entry) return@updateEditing state
            changed = next
            state.copy(entry = next, canUndo = history.canUndo, canRedo = history.canRedo)
        }
        val entry = changed ?: return
        dirty = true
        // A new entry is created in the database with its first character; until then there is nothing to save.
        if (!stored && entry.body.isEmpty()) return
        stored = true
        autosaver.schedule(entry)
    }

    private inline fun updateEditing(crossinline transform: (EntryUiState.Editing) -> EntryUiState.Editing) {
        _uiState.update { state -> if (state is EntryUiState.Editing) transform(state) else state }
    }

    private companion object {
        const val KEY_NEW_ENTRY_ID = "newEntryId"
    }
}
