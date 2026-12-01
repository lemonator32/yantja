package com.yantja.app.feature.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.yantja.app.BuildConfig
import com.yantja.app.core.data.SampleData
import com.yantja.app.core.settings.BackupSettings
import com.yantja.app.core.settings.BackupSettingsStore
import com.yantja.app.core.settings.MapTiles
import com.yantja.app.core.settings.NetworkSettings
import com.yantja.app.core.settings.SettingsRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

enum class SampleDataStatus { Idle, Working, Done }

data class SettingsUiState(
    val network: NetworkSettings = NetworkSettings(),
    val backup: BackupSettings = BackupSettings(),
    /** Debug builds only. */
    val showDebugTools: Boolean = BuildConfig.DEBUG,
    val sampleData: SampleDataStatus = SampleDataStatus.Idle,
)

@HiltViewModel
class SettingsViewModel @Inject constructor(
    private val sampleData: SampleData,
    private val settings: SettingsRepository,
    backups: BackupSettingsStore,
) : ViewModel() {
    private val _uiState = MutableStateFlow(SettingsUiState())
    val uiState: StateFlow<SettingsUiState> = _uiState.asStateFlow()

    init {
        settings.network.onEach { network -> _uiState.update { it.copy(network = network) } }.launchIn(viewModelScope)
        backups.settings.onEach { backup -> _uiState.update { it.copy(backup = backup) } }.launchIn(viewModelScope)
    }

    fun setMapTiles(allowed: Boolean) {
        viewModelScope.launch { settings.setMapTilesAllowed(allowed) }
    }

    fun setMapStyleUrl(url: String) {
        viewModelScope.launch { settings.setMapStyleUrl(url) }
    }

    fun setPlaceLookup(enabled: Boolean) {
        viewModelScope.launch { settings.setPlaceLookup(enabled) }
    }

    fun generateSampleData() {
        if (!BuildConfig.DEBUG || _uiState.value.sampleData == SampleDataStatus.Working) return
        _uiState.update { it.copy(sampleData = SampleDataStatus.Working) }
        viewModelScope.launch {
            sampleData.generate()
            _uiState.update { it.copy(sampleData = SampleDataStatus.Done) }
        }
    }
}

internal val NetworkSettings.mapTilesOn: Boolean get() = mapTiles == MapTiles.Allowed
