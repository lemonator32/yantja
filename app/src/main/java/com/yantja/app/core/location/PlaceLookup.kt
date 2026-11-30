package com.yantja.app.core.location

import android.content.Context
import android.location.Address
import android.location.Geocoder
import android.os.Build
import androidx.annotation.RequiresApi
import com.yantja.app.BuildConfig
import com.yantja.app.core.model.Location
import com.yantja.app.core.settings.SettingsRepository
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.Locale
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.coroutines.resume
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/**
 * Place names for coordinates, and places for a name. Off unless the user turns on place lookup. Uses the
 * platform [Geocoder] when the device has one, otherwise OpenStreetMap's Nominatim within its usage policy:
 * the app identifies itself, sends at most one request a second, and caches answers.
 */
@Singleton
class PlaceLookup @Inject constructor(
    @ApplicationContext private val context: Context,
    private val settings: SettingsRepository,
) {
    private val nominatimLock = Mutex()
    private var lastNominatimRequest = 0L
    private val reverseCache = object : LinkedHashMap<String, Location>(64, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Location>) = size > 256
    }

    suspend fun isEnabled(): Boolean = settings.network.first().placeLookup

    /**
     * Names the place at [latitude], [longitude]: the returned location carries those coordinates plus whatever
     * names were found. Null when lookup is off, offline, or nothing is there.
     */
    suspend fun nameFor(latitude: Double, longitude: Double): Location? {
        if (!isEnabled()) return null
        val key = "%.4f,%.4f".format(Locale.ROOT, latitude, longitude)
        synchronized(reverseCache) { reverseCache[key]?.let { return it } }
        // A device can report a geocoder that answers nothing (de-Googled phones often do), so an empty platform
        // answer falls through to Nominatim.
        val found = try {
            (if (Geocoder.isPresent()) platformReverse(latitude, longitude)?.takeUnless { it.isUnnamed } else null)
                ?: nominatim("reverse?format=jsonv2&zoom=18&lat=$latitude&lon=$longitude")
                    ?.let { NominatimParser.reverse(it) }
        } catch (_: IOException) {
            null
        }
        val named = found?.copy(latitude = latitude, longitude = longitude)?.takeUnless { it.isUnnamed } ?: return null
        // Only answers are cached: an empty one may be a passing network problem.
        synchronized(reverseCache) { reverseCache[key] = named }
        return named
    }

    /** Places matching [query], best first. Empty when lookup is off or nothing matches; throws [IOException] offline. */
    suspend fun search(query: String): List<Location> {
        val trimmed = query.trim()
        if (trimmed.isEmpty() || !isEnabled()) return emptyList()
        val platform = if (Geocoder.isPresent()) platformSearch(trimmed) else emptyList()
        if (platform.isNotEmpty()) return platform
        val encoded = URLEncoder.encode(trimmed, "UTF-8")
        return nominatim("search?format=jsonv2&addressdetails=1&limit=10&q=$encoded")
            ?.let { NominatimParser.search(it) }
            .orEmpty()
    }

    private suspend fun platformReverse(latitude: Double, longitude: Double): Location? =
        platformAddresses { geocoder, deliver ->
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                geocoder.getFromLocation(latitude, longitude, 1, listener(deliver))
            } else {
                @Suppress("DEPRECATION")
                deliver(geocoder.getFromLocation(latitude, longitude, 1).orEmpty())
            }
        }.firstOrNull()?.toLocation()

    private suspend fun platformSearch(query: String): List<Location> = platformAddresses { geocoder, deliver ->
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            geocoder.getFromLocationName(query, 10, listener(deliver))
        } else {
            @Suppress("DEPRECATION")
            deliver(geocoder.getFromLocationName(query, 10).orEmpty())
        }
    }.mapNotNull { it.toLocation().takeIf { location -> location.hasCoordinates } }

    private suspend fun platformAddresses(request: (Geocoder, (List<Address>) -> Unit) -> Unit): List<Address> =
        withContext(Dispatchers.IO) {
            val geocoder = Geocoder(context, Locale.getDefault())
            suspendCancellableCoroutine { continuation ->
                try {
                    request(geocoder) { if (continuation.isActive) continuation.resume(it) }
                } catch (_: IOException) {
                    if (continuation.isActive) continuation.resume(emptyList())
                } catch (_: IllegalArgumentException) {
                    if (continuation.isActive) continuation.resume(emptyList())
                }
            }
        }

    @RequiresApi(Build.VERSION_CODES.TIRAMISU)
    private fun listener(deliver: (List<Address>) -> Unit) = object : Geocoder.GeocodeListener {
        override fun onGeocode(addresses: MutableList<Address>) = deliver(addresses)

        override fun onError(errorMessage: String?) = deliver(emptyList())
    }

    private suspend fun nominatim(path: String): String? = nominatimLock.withLock {
        val wait = lastNominatimRequest + NOMINATIM_INTERVAL_MS - System.currentTimeMillis()
        if (wait > 0) delay(wait)
        try {
            withContext(Dispatchers.IO) {
                val connection = URL("$NOMINATIM/$path").openConnection() as HttpURLConnection
                try {
                    connection.connectTimeout = 15_000
                    connection.readTimeout = 15_000
                    connection.setRequestProperty("User-Agent", USER_AGENT)
                    connection.setRequestProperty("Accept-Language", Locale.getDefault().toLanguageTag())
                    if (connection.responseCode != HttpURLConnection.HTTP_OK) return@withContext null
                    connection.inputStream.bufferedReader().use { it.readText() }
                } finally {
                    connection.disconnect()
                }
            }
        } finally {
            lastNominatimRequest = System.currentTimeMillis()
        }
    }

    private companion object {
        const val NOMINATIM = "https://nominatim.openstreetmap.org"
        const val NOMINATIM_INTERVAL_MS = 1_100L
        val USER_AGENT = "Yantja/${BuildConfig.VERSION_NAME} (Android journal app)"
    }
}

internal fun Address.toLocation(): Location {
    val town = locality ?: subAdminArea
    val street = listOfNotNull(thoroughfare, subThoroughfare).joinToString(" ").ifBlank { null }
    // The platform puts the house number, or the town itself, in featureName when the place has no name.
    val feature = featureName?.takeUnless {
        it == town || it == subThoroughfare || it == adminArea || it == countryName
    }
    return Location(
        latitude = if (hasLatitude()) latitude else null,
        longitude = if (hasLongitude()) longitude else null,
        placeName = feature?.takeUnless { street?.contains(it) == true } ?: street,
        locality = town,
        adminArea = adminArea,
        country = countryName,
    )
}

/** Reads Nominatim's `jsonv2` answers. */
internal object NominatimParser {
    private val json = Json { ignoreUnknownKeys = true }

    fun reverse(body: String): Location? = runCatching {
        val root = json.parseToJsonElement(body).jsonObject
        if (root.containsKey("error")) null else place(root)
    }.getOrNull()

    fun search(body: String): List<Location> = runCatching {
        (json.parseToJsonElement(body) as JsonArray).mapNotNull { (it as? JsonObject)?.let(::place) }
    }.getOrDefault(emptyList())

    private fun place(obj: JsonObject): Location? {
        val address = obj["address"] as? JsonObject
        fun field(o: JsonObject?, vararg keys: String) =
            keys.firstNotNullOfOrNull { key -> o?.get(key)?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() } }
        val town = field(address, "city", "town", "village", "hamlet", "municipality", "suburb")
        val road = field(address, "road", "pedestrian", "footway")
        val street = road?.let { listOfNotNull(it, field(address, "house_number")).joinToString(" ") }
        val name = field(obj, "name")?.takeUnless { it == town }
        val location = Location(
            latitude = obj["lat"]?.jsonPrimitive?.let { it.doubleOrNull ?: it.contentOrNull?.toDoubleOrNull() },
            longitude = obj["lon"]?.jsonPrimitive?.let { it.doubleOrNull ?: it.contentOrNull?.toDoubleOrNull() },
            placeName = name ?: street,
            locality = town,
            adminArea = field(address, "state", "county", "region"),
            country = field(address, "country"),
        )
        return location.takeIf { it.hasCoordinates }
    }
}
