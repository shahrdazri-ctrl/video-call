package com.aether.core.webrtc.sdp

import com.aether.core.webrtc.net.CallNetworkProfile

/**
 * Opus encoder settings negotiated through the `a=fmtp` line (RFC 7587) plus packetisation time.
 *
 * @property maxAverageBitrate `maxaveragebitrate` in bits per second.
 * @property ptimeMs preferred packet duration (`a=ptime`); 60 ms on 2G cuts per-packet RTP/UDP/IP overhead by 3×.
 * @property maxPlaybackRate `maxplaybackrate` hint (8 kHz forces SILK narrowband at 6 kbps).
 */
data class OpusParameters(
    val maxAverageBitrate: Int,
    val ptimeMs: Int,
    val maxPtimeMs: Int,
    val maxPlaybackRate: Int,
    val useInbandFec: Boolean = true,
    val useDtx: Boolean = true,
    val cbr: Boolean = false,
    val stereo: Boolean = false,
) {
    init {
        require(maxAverageBitrate in MIN_BITRATE..MAX_BITRATE) { "Opus bitrate out of range: $maxAverageBitrate" }
        require(ptimeMs in VALID_PTIMES) { "unsupported ptime $ptimeMs" }
        require(maxPtimeMs >= ptimeMs) { "maxptime < ptime" }
    }

    companion object {
        const val MIN_BITRATE = 6_000
        const val MAX_BITRATE = 510_000
        private val VALID_PTIMES = setOf(10, 20, 40, 60, 80, 100, 120)
    }
}

/** Opus policy per network profile (master prompt §4 / Phase 142). */
object OpusProfiles {
    /** 6 kbps SILK used by the Audio-First Degradation FSM while video is paused on a starving link. */
    val SURVIVAL_FLOOR = OpusParameters(maxAverageBitrate = 6_000, ptimeMs = 60, maxPtimeMs = 120, maxPlaybackRate = 8_000)

    fun forProfile(profile: CallNetworkProfile, degraded: Boolean = false): OpusParameters = when {
        degraded -> SURVIVAL_FLOOR
        else -> when (profile) {
            CallNetworkProfile.OFFLINE, CallNetworkProfile.SURVIVAL_2G ->
                OpusParameters(maxAverageBitrate = 8_000, ptimeMs = 60, maxPtimeMs = 120, maxPlaybackRate = 8_000)
            CallNetworkProfile.CONSTRAINED_3G ->
                OpusParameters(maxAverageBitrate = 16_000, ptimeMs = 20, maxPtimeMs = 60, maxPlaybackRate = 16_000)
            CallNetworkProfile.STANDARD_4G ->
                OpusParameters(maxAverageBitrate = 32_000, ptimeMs = 20, maxPtimeMs = 60, maxPlaybackRate = 24_000)
            CallNetworkProfile.UNLIMITED_WIFI ->
                OpusParameters(maxAverageBitrate = 64_000, ptimeMs = 20, maxPtimeMs = 60, maxPlaybackRate = 48_000)
        }
    }
}
