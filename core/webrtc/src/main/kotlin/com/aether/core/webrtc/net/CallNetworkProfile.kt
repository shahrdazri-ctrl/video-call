package com.aether.core.webrtc.net

/**
 * Link classification consumed by the calling engine (master prompt §4). Mirrors the Network Quality Estimator's
 * profiles in `:core:network`; `:app` maps the estimator's output onto this enum through [CallNetworkSignals] so the
 * calling engine stays independent of the estimator's implementation.
 */
enum class CallNetworkProfile {
    /** No validated network: WAN calls are blocked. */
    OFFLINE,

    /** < 50 kbps, RTT > 600 ms or loss > 15 %: audio-only, 6–8 kbps Opus, 60 ms ptime. */
    SURVIVAL_2G,

    /** 50–300 kbps: 12–16 kbps Opus, video capped at 144p–240p @ 10–15 fps. */
    CONSTRAINED_3G,

    /** 300 kbps–5 Mbps: 24–32 kbps wideband Opus, 480p–720p simulcast. */
    STANDARD_4G,

    /** Unmetered > 5 Mbps: 48–64 kbps fullband Opus, 1080p. */
    UNLIMITED_WIFI,
    ;

    val allowsWanCalls: Boolean get() = this != OFFLINE

    /** Video is forced off on 2G (§4: "Audio-only forced"). */
    val allowsVideo: Boolean get() = this == CONSTRAINED_3G || this == STANDARD_4G || this == UNLIMITED_WIFI
}
