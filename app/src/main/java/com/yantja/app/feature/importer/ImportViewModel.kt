package com.yantja.app.feature.importer

import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.yantja.app.core.data.JournalRepository
import com.yantja.app.core.model.Journal
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** What the import screen shows. */
sealed interface ImportUiState {
    /** Nothing chosen yet. */
    data object Start : ImportUiState

    data class Reading(val fileName: String) : ImportUiState

    /** The file is not a zip or not readable ([noJournals] false), or is a zip with no journal files in it. */
    data class Unreadable(val noJournals: Boolean) : ImportUiState

    data class Preview(
        val preview: ImportPreview,
        val journals: List<Journal>,
        /** Where each journal goes, by [JournalPreview.sourceName]. */
        val targets: Map<String, JournalTarget>,
        /** For a backup's metadata archive: the folder its photos are read from, by name; null when none is chosen. */
        val mediaFolderName: String? = null,
    ) : ImportUiState {
        val canImport: Boolean get() = preview.journals.any { targets[it.sourceName] != JournalTarget.Skip }
    }

    data class Running(val progress: ImportProgress) : ImportUiState

    data class Finished(val report: ImportReport) : ImportUiState
}

@HiltViewModel
class ImportViewModel @Inject constructor(
    private val imports: ImportRepository,
    journals: JournalRepository,
) : ViewModel() {
    private sealed interface Local {
        data object Idle : Local

        data class Reading(val fileName: String) : Local

        data class Unreadable(val noJournals: Boolean) : Local

        data class Previewing(
            val uri: Uri,
            val preview: ImportPreview,
            val targets: Map<String, JournalTarget>,
            val mediaFolder: Uri? = null,
            val mediaFolderName: String? = null,
        ) : Local

        /** Started from this screen; the report to show is the one for [sessionId]. */
        data class Started(val sessionId: String) : Local
    }

    private val local = MutableStateFlow<Local>(Local.Idle)
    private var previewJob: Job? = null

    val uiState: StateFlow<ImportUiState> = combine(
        local,
        imports.observeProgress(),
        imports.observeLatestReport(),
        journals.observeJournals(),
    ) { local, progress, latest, journalList ->
        when {
            // An import is running, whether started now or before the screen was opened.
            progress != null -> ImportUiState.Running(progress)
            local is Local.Started && latest?.id == local.sessionId && latest.status != ImportStatus.Running ->
                ImportUiState.Finished(latest)
            local is Local.Started -> ImportUiState.Running(ImportProgress(ImportProgress.Phase.Reading, null))
            local is Local.Reading -> ImportUiState.Reading(local.fileName)
            local is Local.Unreadable -> ImportUiState.Unreadable(local.noJournals)
            local is Local.Previewing ->
                ImportUiState.Preview(local.preview, journalList, local.targets, local.mediaFolderName)
            else -> ImportUiState.Start
        }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), ImportUiState.Start)

    fun onFileChosen(uri: Uri?) {
        uri ?: return
        previewJob?.cancel()
        local.value = Local.Reading(imports.displayName(uri))
        previewJob = viewModelScope.launch {
            val preview = runCatching { imports.preview(uri) }.getOrNull()
            val folder = if (preview?.mediaIncluded == false) imports.backupFolder() else null
            local.value = when {
                preview == null -> Local.Unreadable(noJournals = false)
                preview.journals.isEmpty() -> Local.Unreadable(noJournals = true)
                else -> Local.Previewing(
                    uri,
                    preview,
                    preview.journals.associate { it.sourceName to JournalTarget.Named(it.sourceName) },
                    folder,
                    folder?.let(imports::folderName),
                )
            }
        }
    }

    fun setTarget(sourceName: String, target: JournalTarget) {
        local.update { state ->
            if (state is Local.Previewing) state.copy(targets = state.targets + (sourceName to target)) else state
        }
    }

    /** The folder a backup's photos are in, picked with the system folder picker. */
    fun onMediaFolderChosen(tree: Uri?) {
        tree ?: return
        imports.holdFolder(tree)
        val name = imports.folderName(tree)
        local.update { state ->
            if (state is Local.Previewing) state.copy(mediaFolder = tree, mediaFolderName = name) else state
        }
    }

    fun startImport() {
        val state = local.value as? Local.Previewing ?: return
        val sessionId = imports.start(state.uri, state.targets, state.mediaFolder)
        local.value = Local.Started(sessionId)
    }

    fun cancelImport() = imports.cancel()

    fun reset() {
        previewJob?.cancel()
        local.value = Local.Idle
    }
}
