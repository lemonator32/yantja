package com.yantja.app.core.location

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.location.LocationManager
import android.os.Build
import android.os.CancellationSignal
import androidx.core.content.ContextCompat
import androidx.core.location.LocationManagerCompat
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeoutOrNull

/**
 * The device's position from the platform [LocationManager]: no Play Services fused provider, so it works on
 * de-Googled phones (docs/ARCHITECTURE.md, "Maps and location").
 */
@Singleton
class CurrentLocation @Inject constructor(@ApplicationContext private val context: Context) {
    private val manager: LocationManager? get() = ContextCompat.getSystemService(context, LocationManager::class.java)

    fun hasPermission(): Boolean = PERMISSIONS.any {
        ContextCompat.checkSelfPermission(context, it) == PackageManager.PERMISSION_GRANTED
    }

    /**
     * A fresh fix from every enabled provider at once, taking whichever answers first. Falls back to the newest
     * last-known fix when none answers within [timeoutMillis]. Null without permission or any fix at all.
     */
    @SuppressLint("MissingPermission")
    suspend fun get(timeoutMillis: Long = 30_000): Coordinates? {
        val manager = manager ?: return null
        if (!hasPermission()) return null
        val providers = providerOrder.filter { runCatching { manager.isProviderEnabled(it) }.getOrDefault(false) }
        val result = CompletableDeferred<android.location.Location>()
        val signals = providers.map { provider ->
            CancellationSignal().also { signal ->
                runCatching {
                    LocationManagerCompat.getCurrentLocation(manager, provider, signal, context.mainExecutor()) {
                        if (it != null) result.complete(it)
                    }
                }
            }
        }
        val fix = try {
            if (providers.isEmpty()) null else withTimeoutOrNull(timeoutMillis) { result.await() }
        } finally {
            signals.forEach { it.cancel() }
        }
        val location = fix ?: lastKnown(manager) ?: return null
        return Coordinates(location.latitude, location.longitude)
    }

    @SuppressLint("MissingPermission")
    private fun lastKnown(manager: LocationManager): android.location.Location? = manager.allProviders
        .mapNotNull { runCatching { manager.getLastKnownLocation(it) }.getOrNull() }
        .maxByOrNull { it.time }

    private val providerOrder: List<String> = buildList {
        add(LocationManager.GPS_PROVIDER)
        add(LocationManager.NETWORK_PROVIDER)
        // The platform's own fused provider (AOSP), not Play Services'.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) add(LocationManager.FUSED_PROVIDER)
    }

    private fun Context.mainExecutor() = ContextCompat.getMainExecutor(this)

    companion object {
        val PERMISSIONS = arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)
    }
}

data class Coordinates(val latitude: Double, val longitude: Double)
