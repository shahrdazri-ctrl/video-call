package com.aether.core.sync.mesh

import kotlinx.coroutines.flow.Flow

/** Link-layer events of the local mesh. Endpoint ids are opaque, per-session handles (never account ids). */
sealed interface MeshEvent {
    val endpointId: String

    data class Connected(override val endpointId: String) : MeshEvent

    data class Disconnected(override val endpointId: String) : MeshEvent

    class Received(override val endpointId: String, val bytes: ByteArray) : MeshEvent
}

/**
 * Phase 077 — the device-to-device link (Nearby Connections in production, [MeshEvent]-driven fakes in tests).
 * Implementations discover, connect and accept peers on their own; [MeshMessenger] only sees connected
 * endpoints and opaque byte payloads of at most [MAX_PAYLOAD] bytes.
 */
interface MeshTransport {
    val events: Flow<MeshEvent>

    /** Starts advertising and discovery. Requires the Nearby runtime permissions (granted by the UI). */
    suspend fun start()

    suspend fun stop()

    /** Sends one payload; returns false when the endpoint is gone or the payload could not be queued. */
    suspend fun send(endpointId: String, bytes: ByteArray): Boolean

    companion object {
        /** Nearby Connections' `BYTES` payload limit (`ConnectionsClient.MAX_BYTES_DATA_SIZE`). */
        const val MAX_PAYLOAD = 32 * 1024
    }
}
