package com.yantja.app.feature.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.yantja.app.BuildConfig
import com.yantja.app.core.data.SampleData
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

enum class SampleDataStatus { Idle, Working, Done }

data class SettingsUiState(
    /** Debug builds only. */
    val showDebugTools: Boolean = BuildConfig.DEBUG,
    val sampleData: SampleDataStatus = SampleDataStatus.Idle,
)

@HiltViewModel
class SettingsViewModel @Inject constructor(private val sampleData: SampleData) : ViewModel() {
    private val _uiState = MutableStateFlow(SettingsUiState())
    val uiState: StateFlow<SettingsUiState> = _uiState.asStateFlow()

    fun generateSampleData() {
        if (!BuildConfig.DEBUG || _uiState.value.sampleData == SampleDataStatus.Working) return
        _uiState.update { it.copy(sampleData = SampleDataStatus.Working) }
        viewModelScope.launch {
            sampleData.generate()
            _uiState.update { it.copy(sampleData = SampleDataStatus.Done) }
        }
    }
}
