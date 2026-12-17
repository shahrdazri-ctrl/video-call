package com.aether.core.sync.location

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationManager
import android.os.Build
import android.os.Looper
import androidx.core.content.ContextCompat
import androidx.core.location.LocationListenerCompat
import androidx.core.location.LocationManagerCompat
import androidx.core.location.LocationRequestCompat
import java.util.concurrent.Executor
import kotlin.coroutines.resume
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull

/** Positions for location sharing. Emits nothing while the location permission is missing. */
interface LocationSource {
    fun hasPermission(): Boolean

    /** One fresh position, or null when none arrives in time (or the permission is missing). */
    suspend fun current(): LocationFix?

    /** Continuous updates at [cadence]; the provider batches and filters by distance itself. */
    fun updates(cadence: LocationCadence): Flow<LocationFix>
}

/**
 * Platform location through `LocationManager`: the fused provider on API 31+ (the same engine Play services uses,
 * without the dependency), network-then-GPS below. Requests ask for balanced power accuracy so Wi-Fi/cell positioning
 * is preferred over GPS.
 */
class AndroidLocationSource(private val context: Context) : LocationSource {
    private val manager: LocationManager? get() = ContextCompat.getSystemService(context, LocationManager::class.java)
    private val mainExecutor: Executor get() = ContextCompat.getMainExecutor(context)

    override fun hasPermission(): Boolean = PERMISSIONS.any {
        ContextCompat.checkSelfPermission(context, it) == PackageManager.PERMISSION_GRANTED
    }

    @SuppressLint("MissingPermission")
    override suspend fun current(): LocationFix? {
        val lm = manager ?: return null
        val provider = provider(lm) ?: return null
        if (!hasPermission()) return null
        return withTimeoutOrNull(CURRENT_TIMEOUT_MILLIS) {
            suspendCancellableCoroutine { cont ->
                val signal = androidx.core.os.CancellationSignal()
                cont.invokeOnCancellation { signal.cancel() }
                LocationManagerCompat.getCurrentLocation(lm, provider, signal, mainExecutor) { location ->
                    cont.resume(location?.toFix())
                }
            }
        }
    }

    @SuppressLint("MissingPermission")
    override fun updates(cadence: LocationCadence): Flow<LocationFix> {
        val lm = manager ?: return emptyFlow()
        val provider = provider(lm) ?: return emptyFlow()
        if (!hasPermission()) return emptyFlow()
        return callbackFlow {
            val listener = LocationListenerCompat { location -> trySend(location.toFix()) }
            val request = LocationRequestCompat.Builder(cadence.intervalMillis)
                .setQuality(LocationRequestCompat.QUALITY_BALANCED_POWER_ACCURACY)
                .setMinUpdateDistanceMeters(cadence.minDistanceMeters)
                .setMinUpdateIntervalMillis(cadence.intervalMillis)
                .build()
            LocationManagerCompat.requestLocationUpdates(lm, provider, request, listener, Looper.getMainLooper())
            awaitClose { LocationManagerCompat.removeUpdates(lm, listener) }
        }
    }

    private fun provider(lm: LocationManager): String? {
        val candidates = buildList {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) add(LocationManager.FUSED_PROVIDER)
            add(LocationManager.NETWORK_PROVIDER)
            add(LocationManager.GPS_PROVIDER)
        }
        return candidates.firstOrNull { runCatching { lm.isProviderEnabled(it) }.getOrDefault(false) }
    }

    private fun Location.toFix() = LocationFix(
        latitude = latitude,
        longitude = longitude,
        accuracyMeters = if (hasAccuracy()) accuracy else null,
        headingDegrees = if (hasBearing()) bearing else null,
        atMillis = time,
    )

    companion object {
        val PERMISSIONS = listOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)
        private const val CURRENT_TIMEOUT_MILLIS = 15_000L
    }
}
