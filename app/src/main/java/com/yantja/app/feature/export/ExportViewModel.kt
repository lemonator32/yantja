package com.yantja.app.feature.export

import android.net.Uri
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.navigation.toRoute
import com.yantja.app.core.archive.ExportScope
import com.yantja.app.core.data.EntryRepository
import com.yantja.app.core.data.JournalRepository
import com.yantja.app.core.model.Journal
import com.yantja.app.core.model.Tag
import com.yantja.app.feature.export.pdf.PdfOptions
import com.yantja.app.feature.export.pdf.PdfPageSize
import com.yantja.app.navigation.ExportRoute
import dagger.hilt.android.lifecycle.HiltViewModel
import java.time.LocalDate
import java.util.Locale
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update

/** The export screen's choices. Empty [journalIds] and [tagIds] mean "all". */
data class ExportChoices(
    val format: ExportFormat = ExportFormat.Archive,
    val journalIds: Set<String> = emptySet(),
    val tagIds: Set<String> = emptySet(),
    val from: LocalDate? = null,
    val to: LocalDate? = null,
    val pdf: PdfOptions = PdfOptions(pageSize = PdfPageSize.defaultFor(Locale.getDefault())),
) {
    val isEverything: Boolean get() = journalIds.isEmpty() && tagIds.isEmpty() && from == null && to == null
}

data class ExportUiState(
    val choices: ExportChoices = ExportChoices(),
    val journals: List<Journal> = emptyList(),
    val tags: List<Tag> = emptyList(),
    /** Set when exporting one entry from its menu: the scope choices are hidden. */
    val entryId: String? = null,
    /** Idle until an export is started here, or one is already running. */
    val work: ExportState = ExportState.Idle,
)

@HiltViewModel
class ExportViewModel @Inject constructor(
    savedStateHandle: SavedStateHandle,
    private val exports: ExportRepository,
    journals: JournalRepository,
    entries: EntryRepository,
) : ViewModel() {
    private val entryId = savedStateHandle.toRoute<ExportRoute>().entryId
    private val choices = MutableStateFlow(ExportChoices())

    /** Whether this screen started an export, so a finished one from an earlier visit is not shown as new. */
    private val started = MutableStateFlow(false)

    val uiState: StateFlow<ExportUiState> = combine(
        choices,
        journals.observeJournals(),
        entries.observeTags(),
        exports.observeState(),
        started,
    ) { choices, journalList, tagList, work, started ->
        ExportUiState(
            choices = choices,
            journals = journalList,
            tags = tagList,
            entryId = entryId,
            work = when {
                work is ExportState.Running -> work
                started -> work
                else -> ExportState.Idle
            },
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), ExportUiState(entryId = entryId))

    fun setFormat(format: ExportFormat) = choices.update { it.copy(format = format) }

    fun setJournals(ids: Set<String>) = choices.update { it.copy(journalIds = ids) }

    fun setTags(ids: Set<String>) = choices.update { it.copy(tagIds = ids) }

    fun setDates(from: LocalDate?, to: LocalDate?) = choices.update { it.copy(from = from, to = to) }

    fun setPdfOptions(options: PdfOptions) = choices.update { it.copy(pdf = options) }

    fun suggestedName(): String = exports.suggestedName(choices.value.format)

    /** Called with the file the user chose in the save dialog; null when they backed out. */
    fun onDestinationChosen(uri: Uri?) {
        uri ?: return
        val current = choices.value
        exports.start(current.format, scopeOf(current, entryId), uri, current.pdf)
        started.value = true
    }

    fun cancel() = exports.cancel()

    /** Back to the choices after a finished or failed export. */
    fun reset() {
        started.value = false
    }

    companion object {
        /**
         * The scope for [choices]. A full archive is a backup and keeps drafts and the trash; anything narrower, and
         * every reading format, covers only what the timeline shows.
         */
        fun scopeOf(choices: ExportChoices, entryId: String?): ExportScope = when {
            entryId != null -> ExportScope(entryId = entryId)
            choices.format == ExportFormat.Archive && choices.isEverything -> ExportScope.Everything
            else -> ExportScope(
                journalIds = choices.journalIds,
                tagIds = choices.tagIds,
                from = choices.from?.toString(),
                to = choices.to?.toString(),
            )
        }
    }
}
