package com.aether.core.network.metering

import com.aether.core.network.codec.WireStatsListener
import com.aether.core.network.http.TrafficCategory
import com.aether.core.network.nqe.LinkSnapshot
import com.aether.core.network.nqe.LinkTransport
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Network class a byte count is charged to. */
enum class MeteredLink { WIFI, CELLULAR, MESH, UNKNOWN }

/** Accumulated byte counts of one (category, link) pair since the last [BandwidthMeter.drain]. */
data class TrafficSample(
    val category: TrafficCategory,
    val link: MeteredLink,
    val sentWire: Long,
    val receivedWire: Long,
    val sentRaw: Long,
    val receivedRaw: Long,
) {
    val isEmpty: Boolean get() = sentWire == 0L && receivedWire == 0L && sentRaw == 0L && receivedRaw == 0L
}

/**
 * Phase 075 — the in-memory side of the bandwidth meter. Every byte source reports here without blocking:
 * - relay sockets via [socketListener] (exact raw protobuf vs compressed codec frame, per frame);
 * - HTTP: [MeteredHttpClient] counts raw (decoded) bodies, and the engine counts wire bytes — OkHttp through
 *   [OkHttpWireMeterInterceptor], Cronet through `RequestFinishedInfo` metrics;
 * - calls and the Nearby mesh call [recordWire]/[recordRaw] directly.
 *
 * `:core:sync`'s `BandwidthRecorder` periodically [drain]s the counters into `BandwidthDao`.
 */
class BandwidthMeter(private val currentLink: () -> MeteredLink) {
    private val lock = Any()
    private val counters = HashMap<Pair<TrafficCategory, MeteredLink>, LongArray>()
    private val _pendingBytes = MutableStateFlow(0L)

    /** Wire bytes recorded since the last drain (lets the recorder flush early after bursts). */
    val pendingBytes: StateFlow<Long> = _pendingBytes.asStateFlow()

    fun recordWire(category: TrafficCategory, sent: Long, received: Long, link: MeteredLink = currentLink()) =
        add(category, link, sent, received, 0, 0)

    fun recordRaw(category: TrafficCategory, sent: Long, received: Long, link: MeteredLink = currentLink()) =
        add(category, link, 0, 0, sent, received)

    /** Records one relay frame (both views at once). */
    fun recordFrame(category: TrafficCategory, outbound: Boolean, rawBytes: Int, wireBytes: Int, link: MeteredLink = currentLink()) =
        if (outbound) {
            add(category, link, wireBytes.toLong(), 0, rawBytes.toLong(), 0)
        } else {
            add(category, link, 0, wireBytes.toLong(), 0, rawBytes.toLong())
        }

    /** Listener for a frame codec whose traffic belongs to [category]. */
    fun socketListener(category: TrafficCategory = TrafficCategory.MESSAGES): WireStatsListener =
        WireStatsListener { outbound, raw, wire -> recordFrame(category, outbound, raw, wire) }

    /** Returns and resets every non-empty counter. */
    fun drain(): List<TrafficSample> = synchronized(lock) {
        val out = counters.mapNotNull { (key, c) ->
            TrafficSample(key.first, key.second, c[SENT_WIRE], c[RECEIVED_WIRE], c[SENT_RAW], c[RECEIVED_RAW]).takeUnless { it.isEmpty }
        }
        counters.clear()
        _pendingBytes.value = 0
        out
    }

    /** Puts samples back after a failed persist so no bytes are lost. */
    fun restore(samples: List<TrafficSample>) = samples.forEach {
        add(it.category, it.link, it.sentWire, it.receivedWire, it.sentRaw, it.receivedRaw)
    }

    private fun add(category: TrafficCategory, link: MeteredLink, sentWire: Long, receivedWire: Long, sentRaw: Long, receivedRaw: Long) {
        require(sentWire >= 0 && receivedWire >= 0 && sentRaw >= 0 && receivedRaw >= 0) { "byte counts are non-negative" }
        if (sentWire + receivedWire + sentRaw + receivedRaw == 0L) return
        synchronized(lock) {
            val c = counters.getOrPut(category to link) { LongArray(FIELDS) }
            c[SENT_WIRE] += sentWire
            c[RECEIVED_WIRE] += receivedWire
            c[SENT_RAW] += sentRaw
            c[RECEIVED_RAW] += receivedRaw
            _pendingBytes.value += sentWire + receivedWire
        }
    }

    companion object {
        private const val SENT_WIRE = 0
        private const val RECEIVED_WIRE = 1
        private const val SENT_RAW = 2
        private const val RECEIVED_RAW = 3
        private const val FIELDS = 4

        fun linkOf(snapshot: LinkSnapshot): MeteredLink = when {
            !snapshot.available -> MeteredLink.UNKNOWN
            snapshot.transport == LinkTransport.WIFI || snapshot.transport == LinkTransport.ETHERNET -> MeteredLink.WIFI
            snapshot.transport == LinkTransport.CELLULAR -> MeteredLink.CELLULAR
            snapshot.transport == LinkTransport.VPN -> if (snapshot.notMetered) MeteredLink.WIFI else MeteredLink.CELLULAR
            else -> MeteredLink.UNKNOWN
        }
    }
}
