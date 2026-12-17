package com.aether.core.sync.location

import com.aether.core.network.nqe.NetworkProfile
import java.time.Duration
import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/** The opt-in live sharing windows offered to the user (Phase 115). */
enum class LiveDuration(val duration: Duration) {
    MINUTES_15(Duration.ofMinutes(15)),
    HOUR_1(Duration.ofHours(1)),
    HOURS_8(Duration.ofHours(8)),
}

/** One position from the platform location provider. */
data class LocationFix(
    val latitude: Double,
    val longitude: Double,
    val accuracyMeters: Float? = null,
    val headingDegrees: Float? = null,
    val atMillis: Long,
)

/**
 * How often the provider is asked for a position and how far the device must move before an update is sent.
 * [heartbeatMillis] bounds how long a stationary sharer stays silent, so recipients can tell "still here" from "gone".
 */
data class LocationCadence(val intervalMillis: Long, val minDistanceMeters: Float, val heartbeatMillis: Long)

/**
 * Battery- and bandwidth-aware throttling for live location. Updates are tiny (≈ 40 bytes sealed), but every one wakes
 * the radio: on a 2G link the cadence drops to one fix every two minutes with a 75 m movement threshold, and a low
 * battery halves the rate again.
 */
object LiveLocationPolicy {
    private const val HEARTBEAT_FACTOR = 6
    private const val LOW_BATTERY_FACTOR = 2
    private const val EARTH_RADIUS_METERS = 6_371_008.8

    fun cadence(profile: NetworkProfile, batteryLow: Boolean): LocationCadence {
        val base = when (profile) {
            NetworkProfile.UNLIMITED_WIFI, NetworkProfile.STANDARD_4G -> LocationCadence(10_000, 10f, 0)
            NetworkProfile.CONSTRAINED_3G -> LocationCadence(30_000, 25f, 0)
            NetworkProfile.SURVIVAL_2G -> LocationCadence(120_000, 75f, 0)
            NetworkProfile.OFFLINE -> LocationCadence(300_000, 150f, 0)
        }
        val factor = if (batteryLow) LOW_BATTERY_FACTOR else 1
        val interval = base.intervalMillis * factor
        return base.copy(intervalMillis = interval, heartbeatMillis = interval * HEARTBEAT_FACTOR)
    }

    /** Whether [next] is worth sending given the last fix that was actually sent. */
    fun shouldSend(lastSent: LocationFix?, next: LocationFix, cadence: LocationCadence): Boolean {
        if (lastSent == null) return true
        val elapsed = next.atMillis - lastSent.atMillis
        if (elapsed < cadence.intervalMillis) return false
        return elapsed >= cadence.heartbeatMillis || distanceMeters(lastSent, next) >= cadence.minDistanceMeters
    }

    /** Great-circle (haversine) distance. */
    fun distanceMeters(a: LocationFix, b: LocationFix): Double {
        val lat1 = Math.toRadians(a.latitude)
        val lat2 = Math.toRadians(b.latitude)
        val dLat = lat2 - lat1
        val dLon = Math.toRadians(b.longitude - a.longitude)
        val h = sin(dLat / 2).pow(2) + cos(lat1) * cos(lat2) * sin(dLon / 2).pow(2)
        return 2 * EARTH_RADIUS_METERS * asin(sqrt(h.coerceIn(0.0, 1.0)))
    }
}
