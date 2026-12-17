package com.aether.core.webrtc.testing

import com.aether.core.proto.wire.CallSignal
import com.aether.core.webrtc.signaling.CallSignalingTransport
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow

/** In-memory transport; [onSend] lets tests script the gateway / remote peer. */
class FakeSignalingTransport(var onSend: suspend FakeSignalingTransport.(CallSignal) -> Unit = {}) : CallSignalingTransport {
    val sent = mutableListOf<CallSignal>()
    private val inbox = MutableSharedFlow<CallSignal>(extraBufferCapacity = 64)
    override val incoming: SharedFlow<CallSignal> = inbox

    override suspend fun send(signal: CallSignal) {
        sent += signal
        onSend(signal)
    }

    suspend fun deliver(signal: CallSignal) = inbox.emit(signal)
}
