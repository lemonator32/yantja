package com.yantja.app.feature.map

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.yantja.app.core.data.EntryRepository
import com.yantja.app.core.model.EntryPoint
import com.yantja.app.core.model.EntrySummary
import com.yantja.app.core.settings.MapTiles
import com.yantja.app.core.settings.SettingsRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

sealed interface MapUiState {
    data object Loading : MapUiState

    /** Tiles have not been allowed. [declined] once the user said no, so the screen can word it differently. */
    data class NeedsConsent(val declined: Boolean) : MapUiState

    data class Ready(
        val styleUrl: String,
        val points: List<EntryPoint>,
        /** Entries in the tapped cluster, newest first; null when no cluster is open. */
        val selection: List<EntrySummary>? = null,
    ) : MapUiState
}

@HiltViewModel
class MapViewModel @Inject constructor(
    private val entries: EntryRepository,
    private val settings: SettingsRepository,
) : ViewModel() {
    private val selection = MutableStateFlow<List<EntrySummary>?>(null)

    /** Where the camera was, so coming back to the tab shows the same place. Not part of the UI state. */
    val camera = MapCamera()

    val uiState: StateFlow<MapUiState> = combine(
        settings.network,
        entries.locatedEntries(),
        selection,
    ) { network, points, selected ->
        when (network.mapTiles) {
            MapTiles.Allowed -> MapUiState.Ready(network.mapStyleUrl, points, selected)
            MapTiles.Unasked -> MapUiState.NeedsConsent(declined = false)
            MapTiles.Declined -> MapUiState.NeedsConsent(declined = true)
        }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), MapUiState.Loading)

    fun setTilesAllowed(allowed: Boolean) {
        viewModelScope.launch { settings.setMapTilesAllowed(allowed) }
    }

    /** Lists the entries with [ids], the members of a tapped cluster. */
    fun openCluster(ids: List<String>) {
        viewModelScope.launch { selection.value = entries.summaries(ids) }
    }

    fun closeCluster() {
        selection.value = null
    }
}
