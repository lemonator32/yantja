package com.yantja.app.feature.map

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.yantja.app.R
import com.yantja.app.core.map.MapLibreView
import com.yantja.app.core.map.MapTilesConsent
import com.yantja.app.core.model.EntrySummary
import com.yantja.app.core.ui.EntrySummaryRow
import org.maplibre.android.camera.CameraPosition
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.android.style.sources.GeoJsonSource

@Composable
fun MapRoute(onOpenEntry: (String) -> Unit, viewModel: MapViewModel = hiltViewModel()) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    MapScreen(
        uiState = uiState,
        onAllowTiles = { viewModel.setTilesAllowed(true) },
        onDeclineTiles = { viewModel.setTilesAllowed(false) },
        onOpenEntry = onOpenEntry,
        onOpenCluster = viewModel::openCluster,
        onCloseCluster = viewModel::closeCluster,
        camera = viewModel.camera,
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MapScreen(
    uiState: MapUiState,
    onAllowTiles: () -> Unit,
    onDeclineTiles: () -> Unit,
    onOpenEntry: (String) -> Unit,
    onOpenCluster: (List<String>) -> Unit,
    onCloseCluster: () -> Unit,
    modifier: Modifier = Modifier,
    camera: MapCamera = remember { MapCamera() },
) {
    Scaffold(
        modifier = modifier,
        topBar = { TopAppBar(title = { Text(stringResource(R.string.destination_map)) }) },
    ) { padding ->
        when (uiState) {
            MapUiState.Loading -> Unit
            is MapUiState.NeedsConsent -> MapTilesConsent(
                onAllow = onAllowTiles,
                // Once declined, offering "not now" again would do nothing.
                onDecline = if (uiState.declined) null else onDeclineTiles,
                modifier = Modifier.padding(padding),
            )
            is MapUiState.Ready -> Box(Modifier.fillMaxSize().padding(padding)) {
                EntryMap(uiState, onOpenEntry, onOpenCluster, camera)
                if (uiState.points.isEmpty()) {
                    Card(Modifier.align(Alignment.BottomCenter).padding(16.dp)) {
                        Text(
                            stringResource(R.string.map_empty),
                            style = MaterialTheme.typography.bodyMedium,
                            modifier = Modifier.padding(16.dp),
                        )
                    }
                }
            }
        }
    }

    val selection = (uiState as? MapUiState.Ready)?.selection
    if (selection != null) {
        ModalBottomSheet(onDismissRequest = onCloseCluster) {
            ClusterList(selection) {
                onCloseCluster()
                onOpenEntry(it)
            }
        }
    }
}

@Composable
private fun EntryMap(
    state: MapUiState.Ready,
    onOpenEntry: (String) -> Unit,
    onOpenCluster: (List<String>) -> Unit,
    camera: MapCamera,
) {
    val colors = MaterialTheme.colorScheme
    val pinColor = colors.primary.toArgb()
    val labelColor = colors.onPrimary.toArgb()
    val outlineColor = colors.surface.toArgb()
    val openEntry by rememberUpdatedState(onOpenEntry)
    val openCluster by rememberUpdatedState(onOpenCluster)
    var source by remember { mutableStateOf<GeoJsonSource?>(null) }
    var mapRef by remember { mutableStateOf<MapLibreMap?>(null) }
    var fitted by remember { mutableStateOf(camera.position != null) }
    val latestPoints by rememberUpdatedState(state.points)

    MapLibreView(styleUrl = state.styleUrl, modifier = Modifier.fillMaxSize()) { map, style ->
        source = EntryMapLayers.install(style, latestPoints, pinColor, labelColor, outlineColor)
        if (mapRef !== map) {
            // Listeners go on once per map; a style reload (new style URL) calls back here again.
            camera.position?.let { map.cameraPosition = it }
            map.addOnCameraIdleListener { camera.position = map.cameraPosition }
            map.addOnMapClickListener { latLng ->
                val current = source ?: return@addOnMapClickListener false
                val ids = EntryMapLayers.idsAt(map, current, map.projection.toScreenLocation(latLng))
                when (ids.size) {
                    0 -> return@addOnMapClickListener false
                    1 -> openEntry(ids.single())
                    else -> openCluster(ids)
                }
                true
            }
            mapRef = map
        }
    }

    // Points arriving after the style, or entries added and moved while the map is showing.
    LaunchedEffect(source, mapRef, state.points) {
        source?.setGeoJson(EntryMapLayers.features(state.points))
        val map = mapRef
        if (!fitted && map != null && state.points.isNotEmpty()) {
            EntryMapLayers.fit(map, state.points)
            fitted = true
        }
    }
}

/** The camera position, kept by the view model so that returning to the Map tab shows the same place. */
class MapCamera {
    var position: CameraPosition? = null
}

@Composable
private fun ClusterList(entries: List<EntrySummary>, onOpen: (String) -> Unit) {
    LazyColumn {
        item {
            Text(
                pluralStringResource(R.plurals.map_cluster_title, entries.size, entries.size),
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier
                    .padding(horizontal = 16.dp, vertical = 8.dp)
                    .semantics { heading() },
            )
        }
        items(entries, key = { it.id }) { entry -> EntrySummaryRow(entry, onClick = { onOpen(entry.id) }) }
    }
}
