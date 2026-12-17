package com.aether.core.webrtc.net

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow

/**
 * Network inputs for the calling engine. Bound in `:app` to the Network Quality Estimator and the
 * `ConnectivityManager` callback of `:core:network`.
 */
interface CallNetworkSignals {
    /** Current link classification. */
    val profile: StateFlow<CallNetworkProfile>

    /** Emitted whenever the default network changes (Wi-Fi ⇄ cellular, cell re-attach): triggers an ICE restart. */
    val handovers: Flow<NetworkHandover>
}

/**
 * A change of the default network.
 *
 * @property atMonotonicMillis monotonic timestamp of the change, used to measure the audio blip until ICE reconnects.
 * @property fromTransport transport label of the previous network (e.g. "wifi"), `null` when there was none.
 * @property toTransport transport label of the new network, `null` when connectivity was lost.
 */
data class NetworkHandover(
    val atMonotonicMillis: Long,
    val fromTransport: String?,
    val toTransport: String?,
)
