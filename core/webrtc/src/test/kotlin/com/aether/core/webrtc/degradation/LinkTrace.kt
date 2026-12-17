package com.aether.core.webrtc.degradation

import com.aether.core.webrtc.stats.CallStatsSample
import kotlin.random.Random

/**
 * Generates cumulative stats samples (1 per second) for a link described per second by its bandwidth estimate and
 * loss rate — the same shape `PeerConnection.getStats` produces, so the tracker's delta logic is exercised too.
 */
class LinkTrace(seed: Int = 7) {
    private var sent = 0L
    private var lost = 0L
    private var received = 0L
    private var inLost = 0L
    private var bytes = 0L
    private val random = Random(seed)

    fun next(second: Int, bandwidthBps: Long, lossFraction: Double, rttMs: Double = 80.0, packetsPerSecond: Int = 50): CallStatsSample {
        repeat(packetsPerSecond) {
            sent++
            if (random.nextDouble() < lossFraction) lost++
            if (random.nextDouble() < lossFraction) inLost++ else received++
        }
        bytes += bandwidthBps / 8
        return CallStatsSample(
            timestampMs = second * 1_000L,
            availableOutgoingBitrateBps = bandwidthBps,
            roundTripTimeMs = rttMs,
            jitterMs = 20.0,
            remotePacketsLost = lost,
            packetsSent = sent,
            inboundPacketsLost = inLost,
            packetsReceived = received,
            audioBytesSent = bytes,
        )
    }
}
