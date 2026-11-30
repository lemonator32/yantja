package com.yantja.app.feature.entry

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.yantja.app.core.location.Coordinates
import com.yantja.app.core.location.CurrentLocation
import com.yantja.app.core.location.PlaceLookup
import com.yantja.app.core.model.Location
import com.yantja.app.core.settings.MapTiles
import com.yantja.app.core.settings.SettingsRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import java.io.IOException
import javax.inject.Inject
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class LocationPickerUiState(
    /** Null until settings have loaded. */
    val mapTiles: MapTiles? = null,
    val styleUrl: String = "",
    val lookupEnabled: Boolean = false,
    val results: List<Location> = emptyList(),
    val searching: Boolean = false,
    val searchFailed: Boolean = false,
    val locating: Boolean = false,
    val locationFailed: Boolean = false,
    /** A fix from "my location", for the screen to move to and then acknowledge. */
    val located: Coordinates? = null,
    /** Names found for the place last asked about with [LocationPickerViewModel.nameAt]. */
    val named: Location? = null,
)

@HiltViewModel
class LocationPickerViewModel @Inject constructor(
    private val currentLocation: CurrentLocation,
    private val places: PlaceLookup,
    private val settings: SettingsRepository,
) : ViewModel() {
    private val _uiState = MutableStateFlow(LocationPickerUiState())
    val uiState: StateFlow<LocationPickerUiState> = _uiState.asStateFlow()
    private var searchJob: Job? = null
    private var nameJob: Job? = null

    init {
        settings.network.onEach { network ->
            _uiState.update {
                it.copy(
                    mapTiles = network.mapTiles,
                    styleUrl = network.mapStyleUrl,
                    lookupEnabled = network.placeLookup,
                )
            }
        }.launchIn(viewModelScope)
    }

    fun setTilesAllowed(allowed: Boolean) {
        viewModelScope.launch { settings.setMapTilesAllowed(allowed) }
    }

    fun search(query: String) {
        searchJob?.cancel()
        if (query.isBlank()) {
            _uiState.update { it.copy(results = emptyList(), searching = false, searchFailed = false) }
            return
        }
        _uiState.update { it.copy(searching = true, searchFailed = false) }
        searchJob = viewModelScope.launch {
            val results = try {
                places.search(query)
            } catch (_: IOException) {
                null
            }
            _uiState.update {
                it.copy(results = results.orEmpty(), searching = false, searchFailed = results == null)
            }
        }
    }

    fun clearResults() {
        searchJob?.cancel()
        _uiState.update { it.copy(results = emptyList(), searching = false, searchFailed = false) }
    }

    fun hasPermission(): Boolean = currentLocation.hasPermission()

    /** Call once location permission is granted. */
    fun locate() {
        if (_uiState.value.locating) return
        _uiState.update { it.copy(locating = true, locationFailed = false) }
        viewModelScope.launch {
            val fix = currentLocation.get()
            _uiState.update { it.copy(locating = false, located = fix, locationFailed = fix == null) }
        }
    }

    fun locationShown() = _uiState.update { it.copy(located = null, locationFailed = false) }

    /** Looks up names for the map centre once it has stopped moving for a moment. */
    fun nameAt(latitude: Double, longitude: Double) {
        nameJob?.cancel()
        if (!_uiState.value.lookupEnabled) return
        nameJob = viewModelScope.launch {
            delay(NAME_DEBOUNCE_MS)
            val named = places.nameFor(latitude, longitude) ?: return@launch
            _uiState.update { it.copy(named = named) }
        }
    }

    private companion object {
        const val NAME_DEBOUNCE_MS = 600L
    }
}
