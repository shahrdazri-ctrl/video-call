package com.aether.core.webrtc.session

import com.aether.core.webrtc.stats.CallStatsSample
import com.aether.core.webrtc.stats.LinkMetrics

/** Post-call quality summary used by the Call History hub (Phase 159). */
data class CallQualitySummary(
    val avgAudioBitrateKbps: Int?,
    val avgVideoBitrateKbps: Int?,
    val avgRttMs: Int?,
    val packetLossPercent: Float?,
    /** E-model based MOS estimate 1.0–5.0. */
    val mos: Float?,
    val bytesSent: Long,
    val bytesReceived: Long,
    val relayed: Boolean,
)

/** Aggregates per-second link metrics over the call. Confined to the controller's dispatcher. */
class CallQualityAccumulator {
    private var samples = 0
    private var audioBpsSum = 0L
    private var videoBpsSum = 0L
    private var rttSum = 0.0
    private var rttCount = 0
    private var lossSum = 0.0
    private var lastSample: CallStatsSample? = null
    private var relayedSeen = false

    fun add(sample: CallStatsSample, metrics: LinkMetrics) {
        samples++
        audioBpsSum += metrics.audioSendBps
        videoBpsSum += (metrics.sendBps - metrics.audioSendBps).coerceAtLeast(0)
        metrics.roundTripTimeMs?.let {
            rttSum += it
            rttCount++
        }
        lossSum += maxOf(metrics.uplinkLossFraction, metrics.downlinkLossFraction)
        lastSample = sample
        relayedSeen = relayedSeen || sample.relayed
    }

    fun summary(): CallQualitySummary {
        if (samples == 0) return CallQualitySummary(null, null, null, null, null, 0, 0, false)
        val rtt = if (rttCount == 0) null else rttSum / rttCount
        val loss = lossSum / samples
        val video = videoBpsSum / samples
        return CallQualitySummary(
            avgAudioBitrateKbps = (audioBpsSum / samples / KILO).toInt(),
            avgVideoBitrateKbps = if (video > 0) (video / KILO).toInt() else null,
            avgRttMs = rtt?.toInt(),
            packetLossPercent = (loss * PERCENT).toFloat(),
            mos = MosEstimator.mos(rtt ?: DEFAULT_RTT, loss).toFloat(),
            bytesSent = lastSample?.bytesSent ?: 0,
            bytesReceived = lastSample?.bytesReceived ?: 0,
            relayed = relayedSeen,
        )
    }

    private companion object {
        const val KILO = 1_000L
        const val PERCENT = 100.0
        const val DEFAULT_RTT = 100.0
    }
}

/**
 * Simplified ITU-T G.107 E-model for Opus: R = 93.2 − Id − Ie,eff with one-way delay RTT/2 + 40 ms jitter buffer,
 * Opus Ie = 0 and packet-loss robustness Bpl = 20 (FEC + RED), mapped to MOS with the standard cubic.
 */
object MosEstimator {
    fun mos(rttMs: Double, lossFraction: Double): Double {
        val delay = rttMs / 2 + JITTER_BUFFER_MS
        val id = 0.024 * delay + if (delay > 177.3) 0.11 * (delay - 177.3) else 0.0
        val ppl = (lossFraction * 100).coerceIn(0.0, 100.0)
        val ie = IE + (95 - IE) * ppl / (ppl + BPL)
        val r = (93.2 - id - ie).coerceIn(0.0, 100.0)
        val mos = 1 + 0.035 * r + r * (r - 60) * (100 - r) * 7e-6
        return mos.coerceIn(1.0, 4.5)
    }

    private const val JITTER_BUFFER_MS = 40.0
    private const val IE = 0.0
    private const val BPL = 20.0
}
