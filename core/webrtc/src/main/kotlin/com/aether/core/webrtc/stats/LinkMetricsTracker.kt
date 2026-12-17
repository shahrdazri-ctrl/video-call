package com.aether.core.webrtc.stats

/** Converts cumulative [CallStatsSample] counters into per-interval [LinkMetrics]. Not thread-safe. */
class LinkMetricsTracker {
    private var previous: CallStatsSample? = null

    fun update(sample: CallStatsSample): LinkMetrics {
        val prev = previous?.takeIf { sample.timestampMs > it.timestampMs && !sample.countersReset(it) }
        previous = sample
        if (prev == null) {
            return LinkMetrics(
                timestampMs = sample.timestampMs,
                availableOutgoingBps = sample.availableOutgoingBitrateBps,
                uplinkLossFraction = 0.0,
                downlinkLossFraction = 0.0,
                sendBps = 0,
                receiveBps = 0,
                audioSendBps = 0,
                roundTripTimeMs = sample.roundTripTimeMs,
                jitterMs = sample.jitterMs,
            )
        }
        val seconds = (sample.timestampMs - prev.timestampMs) / MILLIS_PER_SECOND
        return LinkMetrics(
            timestampMs = sample.timestampMs,
            availableOutgoingBps = sample.availableOutgoingBitrateBps,
            uplinkLossFraction = lossFraction(sample.remotePacketsLost - prev.remotePacketsLost, sample.packetsSent - prev.packetsSent),
            downlinkLossFraction = lossFraction(
                lost = sample.inboundPacketsLost - prev.inboundPacketsLost,
                total = (sample.packetsReceived - prev.packetsReceived) + (sample.inboundPacketsLost - prev.inboundPacketsLost),
            ),
            sendBps = rate(sample.bytesSent - prev.bytesSent, seconds),
            receiveBps = rate(sample.bytesReceived - prev.bytesReceived, seconds),
            audioSendBps = rate(sample.audioBytesSent - prev.audioBytesSent, seconds),
            roundTripTimeMs = sample.roundTripTimeMs,
            jitterMs = sample.jitterMs,
        )
    }

    fun reset() {
        previous = null
    }

    private fun CallStatsSample.countersReset(prev: CallStatsSample): Boolean =
        packetsSent < prev.packetsSent || packetsReceived < prev.packetsReceived || bytesSent < prev.bytesSent

    private fun lossFraction(lost: Long, total: Long): Double =
        if (total <= 0 || lost <= 0) 0.0 else (lost.toDouble() / total).coerceIn(0.0, 1.0)

    private fun rate(bytes: Long, seconds: Double): Long = if (seconds <= 0 || bytes <= 0) 0 else (bytes * BITS_PER_BYTE / seconds).toLong()

    private companion object {
        const val MILLIS_PER_SECOND = 1_000.0
        const val BITS_PER_BYTE = 8
    }
}
