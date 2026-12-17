package com.aether.core.webrtc.stats

/**
 * One snapshot of an `RTCStatsReport`, reduced to what the degradation FSM, the bitrate controller and the telemetry
 * badge need. Counters are cumulative as in the W3C stats spec; [LinkMetricsTracker] turns them into rates.
 */
data class CallStatsSample(
    val timestampMs: Long,
    /** `candidate-pair.availableOutgoingBitrate` of the selected pair (send-side bandwidth estimate), bps. */
    val availableOutgoingBitrateBps: Long? = null,
    val roundTripTimeMs: Double? = null,
    /** Receive jitter of the far-end audio, ms. */
    val jitterMs: Double? = null,
    /** Our packets the far end reports lost (`remote-inbound-rtp.packetsLost`). */
    val remotePacketsLost: Long = 0,
    val packetsSent: Long = 0,
    /** Far-end packets we lost (`inbound-rtp.packetsLost`). */
    val inboundPacketsLost: Long = 0,
    val packetsReceived: Long = 0,
    val audioBytesSent: Long = 0,
    val videoBytesSent: Long = 0,
    val bytesReceived: Long = 0,
    val audioCodec: String? = null,
    val videoCodec: String? = null,
    val sentFrameHeight: Int? = null,
    val sentFramesPerSecond: Double? = null,
    val relayed: Boolean = false,
) {
    val bytesSent: Long get() = audioBytesSent + videoBytesSent
}

/** Rates derived from two consecutive samples. */
data class LinkMetrics(
    val timestampMs: Long,
    val availableOutgoingBps: Long?,
    val uplinkLossFraction: Double,
    val downlinkLossFraction: Double,
    val sendBps: Long,
    val receiveBps: Long,
    val audioSendBps: Long,
    val roundTripTimeMs: Double?,
    val jitterMs: Double?,
) {
    /** Usable uplink: the bandwidth estimate discounted by the loss it currently suffers. */
    val effectiveUplinkBps: Long?
        get() = availableOutgoingBps?.let { (it * (1.0 - uplinkLossFraction)).toLong() }
}
