package com.aether.core.webrtc.signaling

import com.aether.core.proto.wire.CallSignal
import kotlinx.coroutines.flow.Flow

/**
 * Carrier of [CallSignal] frames between this device and the relay gateway (`ClientFrame.call` /
 * `ServerFrame.call`). Bound in `:app` to the `:core:network` transport; the calling engine only sees this interface.
 */
interface CallSignalingTransport {
    /** Sends a signal; suspends until it was handed to the transport (not until the peer received it). */
    suspend fun send(signal: CallSignal)

    /** Call signals pushed by the gateway, in arrival order. */
    val incoming: Flow<CallSignal>
}
