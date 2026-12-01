package com.yantja.app.feature.backup

import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.yantja.app.core.backup.BackupRepository
import com.yantja.app.core.settings.BackupFrequency
import com.yantja.app.core.settings.BackupSettings
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

data class BackupUiState(
    val settings: BackupSettings = BackupSettings(),
    /** The folder's name, for display. */
    val folderName: String? = null,
    val running: Boolean = false,
    /** The picked folder could not be used (no lasting permission was granted for it). */
    val folderError: Boolean = false,
)

@HiltViewModel
class BackupViewModel @Inject constructor(private val backups: BackupRepository) : ViewModel() {
    private val folderError = MutableStateFlow(false)

    private val folderName = backups.settings.map { it.folder }.distinctUntilChanged()
        .map { folder -> folder?.let { backups.folderName(it) ?: Uri.parse(it).lastPathSegment } }
        .flowOn(Dispatchers.IO)

    val uiState: StateFlow<BackupUiState> = combine(
        backups.settings,
        folderName,
        backups.observeRunning(),
        folderError,
    ) { settings, name, running, error ->
        BackupUiState(settings, name, running, error)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), BackupUiState())

    fun onFolderChosen(tree: Uri?) {
        tree ?: return
        viewModelScope.launch {
            folderError.value = runCatching { backups.chooseFolder(tree) }.isFailure
        }
    }

    fun setEnabled(enabled: Boolean) {
        viewModelScope.launch { backups.setEnabled(enabled) }
    }

    fun setFrequency(frequency: BackupFrequency) {
        viewModelScope.launch { backups.setFrequency(frequency) }
    }

    fun setChargingOnly(chargingOnly: Boolean) {
        viewModelScope.launch { backups.setChargingOnly(chargingOnly) }
    }

    fun setKeep(keep: Int) {
        viewModelScope.launch { backups.setKeep(keep) }
    }

    fun backUpNow() = backups.backUpNow()
}
