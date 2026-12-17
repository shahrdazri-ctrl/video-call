package com.aether.core.network.scheduler

import com.aether.core.proto.wire.ClientFrame
import com.aether.core.proto.wire.ServerFrame

/** The acknowledging reply to a frame that has already been written to the wire. */
fun interface ReplyHandle {
    suspend fun await(): ServerFrame
}

/**
 * Where scheduled frames go (implemented by `RelayClient`). [dispatch] writes the frame immediately, preserving call
 * order on the wire, and returns a handle for its acknowledgement so several frames can share one radio burst.
 */
interface RelayFrameSink {
    suspend fun dispatch(frame: ClientFrame): ReplyHandle

    suspend fun request(frame: ClientFrame): ServerFrame

    suspend fun post(frame: ClientFrame)
}
