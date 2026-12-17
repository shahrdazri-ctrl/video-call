package com.aether.core.sync.metering

import com.aether.core.common.dispatchers.AetherDispatchers
import com.aether.core.common.log.SafeLogger
import com.aether.core.common.time.Clock
import com.aether.core.database.dao.BandwidthDao
import com.aether.core.database.model.BandwidthCategory
import com.aether.core.database.model.NetworkClass
import com.aether.core.network.http.TrafficCategory
import com.aether.core.network.metering.BandwidthMeter
import com.aether.core.network.metering.MeteredLink
import java.time.Instant
import java.time.ZoneId
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Phase 075 — persists the [BandwidthMeter] counters into `bandwidth_usage` (one row per local day, category and
 * network class) every [intervalMillis], or sooner once [burstBytes] have accumulated. Rows older than
 * [retentionDays] are pruned once a day.
 */
class BandwidthRecorder(
    private val meter: BandwidthMeter,
    private val dao: BandwidthDao,
    private val clock: Clock,
    private val dispatchers: AetherDispatchers,
    private val zone: () -> ZoneId = { ZoneId.systemDefault() },
    private val intervalMillis: Long = DEFAULT_INTERVAL_MS,
    private val burstBytes: Long = DEFAULT_BURST_BYTES,
    private val retentionDays: Long = DEFAULT_RETENTION_DAYS,
) {
    private val mutex = Mutex()
    private var prunedDay = Long.MIN_VALUE

    fun start(scope: CoroutineScope): Job = scope.launch(dispatchers.io) {
        try {
            while (true) {
                withTimeoutOrNull(intervalMillis) { meter.pendingBytes.filter { it >= burstBytes }.first() }
                flush()
                delay(MIN_GAP_MS)
            }
        } finally {
            withContext(NonCancellable) { flush() }
        }
    }

    /** Writes everything recorded so far; on failure the counts go back to the meter for the next attempt. */
    suspend fun flush() = mutex.withLock {
        val samples = meter.drain()
        if (samples.isEmpty()) return@withLock
        val day = dayOf(clock.nowMillis())
        try {
            withContext(dispatchers.io) {
                for (s in samples) {
                    dao.record(day, categoryOf(s.category), networkOf(s.link), s.sentWire, s.receivedWire, s.sentRaw, s.receivedRaw)
                }
                if (prunedDay != day) {
                    dao.deleteBefore(day - retentionDays)
                    prunedDay = day
                }
            }
        } catch (e: CancellationException) {
            meter.restore(samples)
            throw e
        } catch (e: android.database.SQLException) {
            SafeLogger.w(TAG, e) { "bandwidth flush failed; retrying later" }
            meter.restore(samples)
        }
    }

    internal fun dayOf(millis: Long): Long = Instant.ofEpochMilli(millis).atZone(zone()).toLocalDate().toEpochDay()

    companion object {
        const val DEFAULT_INTERVAL_MS = 60_000L
        const val DEFAULT_BURST_BYTES = 4L shl 20
        const val DEFAULT_RETENTION_DAYS = 400L
        private const val MIN_GAP_MS = 1_000L
        private const val TAG = "BandwidthRecorder"

        fun categoryOf(category: TrafficCategory): BandwidthCategory = when (category) {
            TrafficCategory.MESSAGES -> BandwidthCategory.MESSAGES
            TrafficCategory.VOICE_CALLS -> BandwidthCategory.VOICE_CALLS
            TrafficCategory.VIDEO_CALLS -> BandwidthCategory.VIDEO_CALLS
            TrafficCategory.MEDIA -> BandwidthCategory.MEDIA
            TrafficCategory.STORIES -> BandwidthCategory.STORIES
            TrafficCategory.BACKUP -> BandwidthCategory.BACKUP
            TrafficCategory.SYNC -> BandwidthCategory.SYNC
            TrafficCategory.OTHER -> BandwidthCategory.UNKNOWN
        }

        fun networkOf(link: MeteredLink): NetworkClass = when (link) {
            MeteredLink.WIFI -> NetworkClass.WIFI
            MeteredLink.CELLULAR -> NetworkClass.CELLULAR
            MeteredLink.MESH -> NetworkClass.MESH
            MeteredLink.UNKNOWN -> NetworkClass.UNKNOWN
        }
    }
}
