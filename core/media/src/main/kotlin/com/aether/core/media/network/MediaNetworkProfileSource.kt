package com.aether.core.media.network

import kotlinx.coroutines.flow.StateFlow

/** The §4 NQE profiles as seen by the media layer (mirrors `:core:network`'s `NetworkProfile`). */
enum class MediaNetworkProfile {
    OFFLINE,
    SURVIVAL_2G,
    CONSTRAINED_3G,
    STANDARD_4G,
    UNLIMITED_WIFI,
}

/** Link facts the media layer acts on. */
data class MediaNetworkState(
    val profile: MediaNetworkProfile,
    val isRoaming: Boolean = false,
    val isMetered: Boolean = profile != MediaNetworkProfile.UNLIMITED_WIFI,
)

/**
 * Bound by `:app` (adapting the network quality estimator of `:core:network`), so `:core:media` stays independent of
 * how the profile is computed. Drives auto-download, voice-note bitrate and the gallery data-cost estimator.
 */
interface MediaNetworkProfileSource {
    val state: StateFlow<MediaNetworkState>
}
