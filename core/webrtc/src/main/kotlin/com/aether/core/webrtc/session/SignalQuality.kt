package com.aether.core.webrtc.session

import com.aether.core.webrtc.stats.CallStatsSample
import com.aether.core.webrtc.stats.LinkMetrics
import kotlin.math.roundToInt

/** Maps link metrics to the telemetry badge (Phase 149). */
object SignalQuality {
    /** 4 bars: RTT < 150 ms and loss < 1 %; 0 bars: RTT > 1 s or loss > 25 %. */
    fun bars(rttMs: Double?, lossFraction: Double): Int {
        val rtt = rttMs ?: return if (lossFraction < 0.05) 3 else 1
        return when {
            rtt > 1_000 || lossFraction > 0.25 -> 0
            rtt > 600 || lossFraction > 0.15 -> 1
            rtt > 300 || lossFraction > 0.05 -> 2
            rtt > 150 || lossFraction > 0.01 -> 3
            else -> 4
        }
    }

    fun telemetry(sample: CallStatsSample, metrics: LinkMetrics): CallTelemetry {
        val loss = maxOf(metrics.uplinkLossFraction, metrics.downlinkLossFraction)
        return CallTelemetry(
            audioCodec = sample.audioCodec,
            videoCodec = sample.videoCodec,
            roundTripTimeMs = metrics.roundTripTimeMs?.roundToInt(),
            packetLossPercent = (loss * PERCENT).toFloat(),
            sendKbps = (metrics.sendBps / KILO).toInt(),
            receiveKbps = (metrics.receiveBps / KILO).toInt(),
            relayed = sample.relayed,
            signalBars = bars(metrics.roundTripTimeMs, loss),
        )
    }

    private const val PERCENT = 100.0
    private const val KILO = 1_000L
}
