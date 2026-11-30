package com.yantja.app.core.settings

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStoreFile
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

/**
 * Whether map tiles may be fetched. [Unasked] until the map first opens, when the user is told that loading tiles
 * reveals the viewed area to the tile provider (docs/ARCHITECTURE.md, "Maps and location").
 */
enum class MapTiles { Unasked, Allowed, Declined }

/** Every setting that lets Yantja use the network lives here, so one Settings section can list them all. */
data class NetworkSettings(
    val mapTiles: MapTiles = MapTiles.Unasked,
    val mapStyleUrl: String = DEFAULT_MAP_STYLE_URL,
    /** Look up place names for coordinates, and search places by name. Off until the user turns it on. */
    val placeLookup: Boolean = false,
)

/** OpenFreeMap: OpenStreetMap data, free for app use, no key. */
const val DEFAULT_MAP_STYLE_URL = "https://tiles.openfreemap.org/styles/liberty"

@Singleton
class SettingsRepository @Inject constructor(private val store: DataStore<Preferences>) {
    val network: Flow<NetworkSettings> = store.data.map { prefs ->
        NetworkSettings(
            mapTiles = when (prefs[MAP_TILES]) {
                true -> MapTiles.Allowed
                false -> MapTiles.Declined
                null -> MapTiles.Unasked
            },
            mapStyleUrl = prefs[MAP_STYLE_URL]?.takeIf { it.isNotBlank() } ?: DEFAULT_MAP_STYLE_URL,
            placeLookup = prefs[PLACE_LOOKUP] ?: false,
        )
    }.distinctUntilChanged()

    suspend fun setMapTilesAllowed(allowed: Boolean) {
        store.edit { it[MAP_TILES] = allowed }
    }

    /** A blank [url] goes back to the default style. */
    suspend fun setMapStyleUrl(url: String) {
        store.edit { prefs ->
            val trimmed = url.trim()
            if (trimmed.isEmpty() || trimmed == DEFAULT_MAP_STYLE_URL) {
                prefs.remove(MAP_STYLE_URL)
            } else {
                prefs[MAP_STYLE_URL] = trimmed
            }
        }
    }

    suspend fun setPlaceLookup(enabled: Boolean) {
        store.edit { it[PLACE_LOOKUP] = enabled }
    }

    private companion object {
        val MAP_TILES = booleanPreferencesKey("map_tiles_allowed")
        val MAP_STYLE_URL = stringPreferencesKey("map_style_url")
        val PLACE_LOOKUP = booleanPreferencesKey("place_lookup")
    }
}

@Module
@InstallIn(SingletonComponent::class)
object SettingsModule {
    @Provides
    @Singleton
    fun provideDataStore(@ApplicationContext context: Context): DataStore<Preferences> =
        PreferenceDataStoreFactory.create { context.preferencesDataStoreFile("settings") }
}
