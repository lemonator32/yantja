package com.yantja.app.core.settings

import com.yantja.app.testing.testDataStore
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test

class SettingsRepositoryTest {
    private val settings = SettingsRepository(testDataStore())

    @Test
    fun networkFeaturesStartOff() = runBlocking {
        assertEquals(
            NetworkSettings(MapTiles.Unasked, DEFAULT_MAP_STYLE_URL, placeLookup = false),
            settings.network.first(),
        )
    }

    @Test
    fun choicesPersist_andBlankStyleRestoresDefault() = runBlocking {
        settings.setMapTilesAllowed(false)
        settings.setPlaceLookup(true)
        settings.setMapStyleUrl("  https://example.org/style.json ")
        assertEquals(
            NetworkSettings(MapTiles.Declined, "https://example.org/style.json", placeLookup = true),
            settings.network.first(),
        )

        settings.setMapTilesAllowed(true)
        settings.setMapStyleUrl("")
        assertEquals(NetworkSettings(MapTiles.Allowed, DEFAULT_MAP_STYLE_URL, true), settings.network.first())
    }
}
