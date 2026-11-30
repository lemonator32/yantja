package com.yantja.app.feature.entry

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.LocationOn
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.yantja.app.R
import com.yantja.app.core.location.CurrentLocation
import com.yantja.app.core.map.MapLibreView
import com.yantja.app.core.map.MapTilesConsent
import com.yantja.app.core.model.Location
import com.yantja.app.core.settings.MapTiles
import com.yantja.app.core.ui.Formatting
import com.yantja.app.core.ui.currentLocale
import org.maplibre.android.camera.CameraUpdateFactory
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.maps.MapLibreMap

/**
 * Sets an entry's location: from the device's position, a search, or by moving the map under the centre marker.
 * Location permission is asked for only when "my location" is tapped. Without map tiles the picker still works
 * from the device's position and search; the place name can always be typed.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun LocationPickerDialog(
    initial: Location?,
    onDismiss: () -> Unit,
    onConfirm: (Location?) -> Unit,
    viewModel: LocationPickerViewModel = hiltViewModel(),
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val locale = currentLocale()
    var latitude by rememberSaveable { mutableStateOf(initial?.latitude) }
    var longitude by rememberSaveable { mutableStateOf(initial?.longitude) }
    var name by rememberSaveable {
        mutableStateOf(initial?.let { Formatting.place(it.copy(latitude = null, longitude = null), locale) }.orEmpty())
    }
    // Structured names from a lookup or a search result; dropped once the user edits the name by hand.
    var details by remember { mutableStateOf(initial?.copy(latitude = null, longitude = null)) }
    var nameEdited by rememberSaveable { mutableStateOf(initial?.isUnnamed == false) }
    var query by rememberSaveable { mutableStateOf("") }
    var map by remember { mutableStateOf<MapLibreMap?>(null) }

    val requestPermission = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions(),
    ) { granted -> if (granted.values.any { it }) viewModel.locate() else viewModel.locationShown() }

    fun moveTo(lat: Double, lon: Double, zoom: Double? = null) {
        latitude = lat
        longitude = lon
        map?.let { m ->
            val target = LatLng(lat, lon)
            m.moveCamera(
                if (zoom != null) {
                    CameraUpdateFactory.newLatLngZoom(
                        target,
                        zoom,
                    )
                } else {
                    CameraUpdateFactory.newLatLng(target)
                },
            )
        }
    }

    // A fix from "my location".
    LaunchedEffect(state.located) {
        val fix = state.located ?: return@LaunchedEffect
        nameEdited = false
        details = null
        moveTo(fix.latitude, fix.longitude, zoom = 15.0)
        viewModel.nameAt(fix.latitude, fix.longitude)
        viewModel.locationShown()
    }
    // Names found for the chosen spot fill the name field unless the user has typed one.
    LaunchedEffect(state.named) {
        val named = state.named ?: return@LaunchedEffect
        if (!nameEdited && named.latitude == latitude && named.longitude == longitude) {
            details = named.copy(latitude = null, longitude = null)
            name = Formatting.place(details!!, locale).orEmpty()
        }
    }

    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Scaffold(
            topBar = {
                TopAppBar(
                    title = { Text(stringResource(R.string.location_title)) },
                    navigationIcon = {
                        IconButton(
                            onClick = onDismiss,
                        ) { Icon(Icons.Filled.Close, stringResource(R.string.action_cancel)) }
                    },
                    actions = {
                        if (initial != null) {
                            TextButton(onClick = { onConfirm(null) }) { Text(stringResource(R.string.location_remove)) }
                        }
                        TextButton(
                            enabled = (latitude != null && longitude != null) || name.isNotBlank(),
                            onClick = {
                                val names = when {
                                    name.isBlank() -> Location()
                                    nameEdited || details == null -> Location(placeName = name.trim())
                                    else -> details!!
                                }
                                onConfirm(names.copy(latitude = latitude, longitude = longitude).orNull())
                            },
                        ) { Text(stringResource(R.string.action_save)) }
                    },
                )
            },
        ) { padding ->
            Column(Modifier.fillMaxSize().padding(padding).imePadding()) {
                if (state.lookupEnabled) {
                    OutlinedTextField(
                        value = query,
                        onValueChange = {
                            query = it
                            if (it.isBlank()) viewModel.clearResults()
                        },
                        label = { Text(stringResource(R.string.location_search)) },
                        leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) },
                        trailingIcon = {
                            if (state.searching) CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                        },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                        keyboardActions = KeyboardActions(onSearch = { viewModel.search(query) }),
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                    )
                }
                if (state.searchFailed) {
                    Text(
                        stringResource(R.string.location_search_failed),
                        color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.padding(horizontal = 16.dp),
                    )
                }
                Box(Modifier.weight(1f).fillMaxWidth()) {
                    when (state.mapTiles) {
                        null -> Unit
                        MapTiles.Allowed -> PickerMap(
                            styleUrl = state.styleUrl,
                            latitude = latitude,
                            longitude = longitude,
                            onReady = { map = it },
                            onCentre = { lat, lon ->
                                if (lat != latitude || lon != longitude) {
                                    latitude = lat
                                    longitude = lon
                                    if (!nameEdited) {
                                        details = null
                                        name = ""
                                    }
                                    viewModel.nameAt(lat, lon)
                                }
                            },
                        )
                        else -> MapTilesConsent(
                            onAllow = { viewModel.setTilesAllowed(true) },
                            onDecline = null,
                        )
                    }
                    if (state.results.isNotEmpty()) {
                        Surface(tonalElevation = 3.dp, shadowElevation = 3.dp, modifier = Modifier.fillMaxWidth()) {
                            LazyColumn(Modifier.heightIn(max = 280.dp)) {
                                items(state.results) { result ->
                                    Text(
                                        Formatting.place(result, locale).orEmpty(),
                                        style = MaterialTheme.typography.bodyLarge,
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .heightIn(min = 48.dp)
                                            .clickable {
                                                nameEdited = false
                                                details = result.copy(latitude = null, longitude = null)
                                                name = Formatting.place(details!!, locale).orEmpty()
                                                moveTo(result.latitude!!, result.longitude!!, zoom = 15.0)
                                                query = ""
                                                viewModel.clearResults()
                                            }
                                            .padding(horizontal = 16.dp, vertical = 12.dp),
                                    )
                                }
                            }
                        }
                    }
                }
                Column(
                    Modifier.navigationBarsPadding().padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    OutlinedTextField(
                        value = name,
                        onValueChange = {
                            name = it.replace("\n", "")
                            nameEdited = true
                        },
                        label = { Text(stringResource(R.string.location_place_name)) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        OutlinedButton(
                            enabled = !state.locating,
                            onClick = {
                                if (viewModel.hasPermission()) {
                                    viewModel.locate()
                                } else {
                                    requestPermission.launch(CurrentLocation.PERMISSIONS)
                                }
                            },
                        ) {
                            if (state.locating) {
                                CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                            } else {
                                Icon(Icons.Filled.LocationOn, contentDescription = null)
                            }
                            Text(stringResource(R.string.location_use_current), Modifier.padding(start = 8.dp))
                        }
                        val lat = latitude
                        val lon = longitude
                        if (lat != null && lon != null) {
                            Text(
                                Formatting.coordinates(lat, lon, locale),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                    if (state.locationFailed) {
                        Text(
                            stringResource(R.string.location_unavailable),
                            color = MaterialTheme.colorScheme.error,
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun PickerMap(
    styleUrl: String,
    latitude: Double?,
    longitude: Double?,
    onReady: (MapLibreMap) -> Unit,
    onCentre: (Double, Double) -> Unit,
) {
    var placed by remember { mutableStateOf(false) }
    val centre by rememberUpdatedState(onCentre)
    Box(Modifier.fillMaxSize()) {
        MapLibreView(styleUrl = styleUrl, modifier = Modifier.fillMaxSize()) { map, _ ->
            if (!placed) {
                if (latitude != null && longitude != null) {
                    map.moveCamera(CameraUpdateFactory.newLatLngZoom(LatLng(latitude, longitude), 15.0))
                }
                // Only a gesture moves the chosen spot; programmatic moves already set it.
                map.addOnCameraMoveStartedListener { reason ->
                    if (reason == MapLibreMap.OnCameraMoveStartedListener.REASON_API_GESTURE) {
                        map.addOnCameraIdleListener(object : MapLibreMap.OnCameraIdleListener {
                            override fun onCameraIdle() {
                                map.removeOnCameraIdleListener(this)
                                val target = map.cameraPosition.target ?: return
                                centre(target.latitude, target.longitude)
                            }
                        })
                    }
                }
                placed = true
            }
            onReady(map)
        }
        // The chosen spot is always the centre of the map.
        Icon(
            Icons.Filled.LocationOn,
            contentDescription = stringResource(R.string.location_marker),
            tint = if (latitude != null) MaterialTheme.colorScheme.primary else Color.Gray,
            modifier = Modifier
                .align(Alignment.Center)
                .padding(bottom = 36.dp)
                .size(40.dp),
        )
    }
}
