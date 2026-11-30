package com.yantja.app.feature.entry

import android.net.Uri
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.navigation.toRoute
import com.yantja.app.core.data.ApplicationScope
import com.yantja.app.core.data.AttachmentRepository
import com.yantja.app.core.data.DefaultJournalName
import com.yantja.app.core.data.EntryRepository
import com.yantja.app.core.data.JournalRepository
import com.yantja.app.core.location.PlaceLookup
import com.yantja.app.core.markdown.AttachmentUri
import com.yantja.app.core.model.Attachment
import com.yantja.app.core.model.Entry
import com.yantja.app.core.model.Ids
import com.yantja.app.core.model.Journal
import com.yantja.app.core.model.Location
import com.yantja.app.core.model.Tag
import com.yantja.app.feature.editor.BlockEditor
import com.yantja.app.feature.editor.UndoHistory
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

/** How the body is shown: rendered for reading, as the WYSIWYG editor, or as raw Markdown. */
enum class EditorMode { Read, Rich, Source }

/** One-off messages the screen shows and then acknowledges. */
enum class EntryMessage { PhotoFailed, CameraUnavailable }

/**
 * What a newly added photo's EXIF says, offered to the user rather than applied: a [location] when the entry has
 * none, a [date] when the photo was taken on another day. Either may be null, never both.
 */
data class PhotoSuggestion(val location: Location?, val date: LocalDate?)

sealed interface EntryUiState {
    data object Loading : EntryUiState

    data object NotFound : EntryUiState

    data class Editing(
        val entry: Entry,
        val journals: List<Journal>,
        val knownTags: List<Tag>,
        val canUndo: Boolean,
        val canRedo: Boolean,
        val mode: EditorMode = EditorMode.Rich,
        /** The entry's attachments by ID, for rendering `yantja://attachment/…` references. */
        val attachments: Map<String, Attachment> = emptyMap(),
        val addingPhotos: Boolean = false,
        val message: EntryMessage? = null,
        /** Where and when an added photo says it was taken, offered when it differs from the entry. */
        val photoSuggestion: PhotoSuggestion? = null,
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
    private val attachments: AttachmentRepository,
    private val placeLookup: PlaceLookup,
    private val clock: Clock,
    @ApplicationScope private val applicationScope: CoroutineScope,
    @DefaultJournalName private val defaultJournalName: String,
) : ViewModel() {
    private val route = savedStateHandle.toRoute<EntryRoute>()

    private val _uiState = MutableStateFlow<EntryUiState>(EntryUiState.Loading)
    val uiState: StateFlow<EntryUiState> = _uiState.asStateFlow()

    /** The WYSIWYG editor. The screen renders it directly; its edits flow back here through [onEditorEdit]. */
    val editor = BlockEditor(now = clock::millis)

    /** Undo for the Markdown source mode, which edits the body as plain text. */
    private val sourceHistory = UndoHistory<String>()
    private val autosaver = Autosaver<Entry>(applicationScope) { entries.save(it) }

    /** True when this screen started the entry, so leaving it empty discards it rather than trashing it. */
    private var isNew = false

    /** True once anything has been changed in this session. Untouched entries are never rewritten. */
    private var dirty = false

    /** True once the entry has a row in the database. A new entry gets one with its first character or photo. */
    private var stored = false
    private var closed = false

    /**
     * Attachments the body referred to at some point in this session. Those it no longer refers to when the
     * screen closes are deleted; until then, undo can bring them back.
     */
    private val sessionAttachmentIds = mutableSetOf<String>()

    init {
        editor.onEdit = ::onEditorEdit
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
        editor.load(entry.body)
        sessionAttachmentIds += attachmentIdsIn(entry.body)
        _uiState.value = EntryUiState.Editing(
            entry = entry,
            journals = journals.observeJournals().first(),
            knownTags = entries.observeTags().first(),
            canUndo = false,
            canRedo = false,
            // Existing entries open for reading; a new one opens ready to type.
            mode = if (isNew || entry.body.isBlank()) EditorMode.Rich else EditorMode.Read,
        )
        journals.observeJournals().onEach { list ->
            updateEditing {
                it.copy(
                    journals = list,
                )
            }
        }.launchIn(viewModelScope)
        entries.observeTags().onEach { list -> updateEditing { it.copy(knownTags = list) } }.launchIn(viewModelScope)
        attachments.observeForEntry(entry.id)
            .onEach { list -> updateEditing { state -> state.copy(attachments = list.associateBy { it.id }) } }
            .launchIn(viewModelScope)
    }

    private suspend fun newEntry(id: String): Entry {
        val active = journals.observeJournals().first()
        val journal = active.firstOrNull { it.id == route.journalId }
            ?: active.firstOrNull()
            ?: journals.defaultJournal(defaultJournalName)
        val now = clock.instant()
        val zone = ZoneId.systemDefault()
        val presetDate = route.date?.let { runCatching { LocalDate.parse(it) }.getOrNull() }
        val entryAt = presetDate?.atTime(now.atZone(zone).toLocalTime())?.atZone(zone)?.toInstant() ?: now
        return Entry(
            id = id,
            journalId = journal.id,
            body = "",
            entryAt = entryAt,
            timeZone = zone,
            createdAt = now,
            modifiedAt = now,
        )
    }

    // --- Body ---

    private fun onEditorEdit() {
        val body = editor.toMarkdown()
        sessionAttachmentIds += editor.attachmentIds()
        edit { it.copy(body = body) }
        refreshUndo()
    }

    /** A change from the Markdown source field. */
    fun onBodyChange(body: String) {
        val state = editingState() ?: return
        if (body == state.entry.body) return
        sourceHistory.record(state.entry.body, clock.millis())
        sessionAttachmentIds += attachmentIdsIn(body)
        edit { it.copy(body = body) }
    }

    fun setMode(mode: EditorMode) {
        val state = editingState() ?: return
        if (mode == state.mode) return
        when {
            mode == EditorMode.Source -> sourceHistory.clear()
            // The editor starts again from the text as the source field left it.
            state.mode == EditorMode.Source -> editor.load(state.entry.body)
        }
        updateEditing { it.copy(mode = mode) }
        refreshUndo()
    }

    fun undo() {
        if (editingState()?.mode == EditorMode.Source) applySourceHistory { sourceHistory.undo(it) } else editor.undo()
    }

    fun redo() {
        if (editingState()?.mode == EditorMode.Source) applySourceHistory { sourceHistory.redo(it) } else editor.redo()
    }

    private fun applySourceHistory(step: (String) -> String?) {
        val state = editingState() ?: return
        val body = step(state.entry.body) ?: return
        edit { it.copy(body = body) }
    }

    private fun refreshUndo() = updateEditing { state ->
        if (state.mode == EditorMode.Source) {
            state.copy(canUndo = sourceHistory.canUndo, canRedo = sourceHistory.canRedo)
        } else {
            state.copy(canUndo = editor.canUndo.value, canRedo = editor.canRedo.value)
        }
    }

    // --- Photos ---

    /**
     * Copies the photos at [uris] into the entry and inserts them at the caret. [afterCopy] runs once the files
     * are copied, whatever the outcome; the camera uses it to delete its temporary file.
     */
    fun addPhotos(uris: List<Uri>, afterCopy: (() -> Unit)? = null) {
        if (uris.isEmpty()) {
            afterCopy?.invoke()
            return
        }
        updateEditing { it.copy(addingPhotos = true) }
        viewModelScope.launch {
            val added = mutableListOf<String>()
            val photos = mutableListOf<Attachment>()
            var failed = false
            for (uri in uris) {
                val entry = editingState()?.entry ?: break
                runCatching { attachments.addPhoto(entry, uri) }
                    .onSuccess {
                        added += it.id
                        photos += it
                        stored = true
                    }
                    .onFailure { failed = true }
            }
            afterCopy?.invoke()
            sessionAttachmentIds += added
            val state = editingState()
            when (state?.mode) {
                EditorMode.Source -> onBodyChange(
                    state.entry.body.trimEnd() + added.joinToString("") { "\n\n![](${AttachmentUri.of(it)})" } + "\n",
                )
                null -> Unit
                else -> {
                    if (state.mode == EditorMode.Read) updateEditing { it.copy(mode = EditorMode.Rich) }
                    editor.insertAttachments(added)
                }
            }
            updateEditing {
                it.copy(
                    addingPhotos = false,
                    message = if (failed) EntryMessage.PhotoFailed else it.message,
                    photoSuggestion = suggestionFrom(it.entry, photos) ?: it.photoSuggestion,
                )
            }
        }
    }

    /** The first photo with coordinates suggests a location; the first with a capture time suggests a day. */
    private fun suggestionFrom(entry: Entry, photos: List<Attachment>): PhotoSuggestion? {
        val located = photos.firstOrNull { it.latitude != null && it.longitude != null }
        val location = located
            ?.takeIf { entry.location?.hasCoordinates != true }
            ?.let { Location(latitude = it.latitude, longitude = it.longitude) }
        val date = photos.firstNotNullOfOrNull { it.capturedAt }
            ?.atZone(entry.timeZone)
            ?.toLocalDate()
            ?.takeIf { it != entry.localDate }
        return if (location == null && date == null) null else PhotoSuggestion(location, date)
    }

    /** Applies what the photo suggested; a suggested place gets its name looked up when lookup is on. */
    fun acceptPhotoSuggestion() {
        val suggestion = editingState()?.photoSuggestion ?: return
        updateEditing { it.copy(photoSuggestion = null) }
        suggestion.date?.let(::setDate)
        suggestion.location?.let(::setLocation)
    }

    fun dismissPhotoSuggestion() = updateEditing { it.copy(photoSuggestion = null) }

    fun showMessage(message: EntryMessage) = updateEditing { it.copy(message = message) }

    fun messageShown() = updateEditing { it.copy(message = null) }

    // --- Metadata ---

    fun toggleFavorite() = edit { it.copy(isFavorite = !it.isFavorite) }

    fun setJournal(journalId: String) = edit { it.copy(journalId = journalId) }

    fun setAllDay(allDay: Boolean) = edit { it.copy(isAllDay = allDay) }

    /**
     * Sets or (with null) removes the entry's location. Coordinates without a name get one looked up when place
     * lookup is on; the lookup is skipped if the location has changed again by the time it answers.
     */
    fun setLocation(location: Location?) {
        val next = location?.orNull()
        edit { it.copy(location = next) }
        if (next == null || !next.isUnnamed || !next.hasCoordinates) return
        viewModelScope.launch {
            val named = placeLookup.nameFor(next.latitude!!, next.longitude!!) ?: return@launch
            edit { entry -> if (entry.location == next) entry.copy(location = named) else entry }
        }
    }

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
                val known = editingState()?.knownTags?.firstOrNull { it.name.equals(trimmed, ignoreCase = true) }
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

    // --- Lifecycle ---

    /** Writes pending edits now; called when the screen stops. */
    fun flush() {
        autosaver.flush()
    }

    fun moveToTrash() {
        val state = editingState() ?: return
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
        val state = editingState() ?: return
        val entry = state.entry
        val removed = sessionAttachmentIds - attachmentIdsIn(entry.body).toSet()
        autosaver.flush {
            when {
                !stored -> Unit
                // Nothing worth keeping was ever written; deleting the row takes its attachments with it.
                isNew && entry.isDraft -> entries.deleteDraft(entry.id)
                else -> {
                    // Photos taken out of the body in this session go; undo can no longer bring them back.
                    attachments.delete(entry.id, removed)
                    // An existing entry emptied by the user goes to the trash, where it can still be restored.
                    if (entry.isDraft && dirty) entries.trash(entry.id)
                }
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
            if (state.mode == EditorMode.Source) {
                state.copy(entry = next, canUndo = sourceHistory.canUndo, canRedo = sourceHistory.canRedo)
            } else {
                state.copy(entry = next)
            }
        }
        val entry = changed ?: return
        dirty = true
        // A new entry is created in the database with its first character; until then there is nothing to save.
        if (!stored && entry.body.isEmpty()) return
        stored = true
        autosaver.schedule(entry)
    }

    private fun editingState() = _uiState.value as? EntryUiState.Editing

    private inline fun updateEditing(crossinline transform: (EntryUiState.Editing) -> EntryUiState.Editing) {
        _uiState.update { state -> if (state is EntryUiState.Editing) transform(state) else state }
    }

    private companion object {
        const val KEY_NEW_ENTRY_ID = "newEntryId"
        val attachmentReference = Regex("""yantja://attachment/([0-9A-Za-z]+)""")

        fun attachmentIdsIn(markdown: String): List<String> =
            attachmentReference.findAll(markdown).map { it.groupValues[1] }.toList()
    }
}
