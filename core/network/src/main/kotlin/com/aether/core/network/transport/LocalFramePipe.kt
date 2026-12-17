package com.aether.core.network.transport

import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.ReceiveChannel

/**
 * In-process, ordered, reliable frame pipe: two connected [FrameConnection] ends. Used for loopback transports
 * (in-app gateway simulations, the chaos harness, tests); closing either end closes both directions.
 */
class LocalFramePipe(capacity: Int = Channel.UNLIMITED) {
    private val toServer = Channel<ByteArray>(capacity)
    private val toClient = Channel<ByteArray>(capacity)
    private val open = AtomicBoolean(true)

    val client: FrameConnection = End(toServer, toClient)
    val server: FrameConnection = End(toClient, toServer)

    /** Breaks the pipe abruptly (TCP reset / airplane mode): both ends see [cause]. */
    fun sever(cause: Throwable = TransportException("connection reset")) {
        open.set(false)
        toServer.close(cause)
        toClient.close(cause)
    }

    private inner class End(private val out: Channel<ByteArray>, private val inbound: Channel<ByteArray>) : FrameConnection {
        override val kind = TransportKind.LOCAL
        override val incoming: ReceiveChannel<ByteArray> get() = inbound
        override val isOpen: Boolean get() = open.get()

        override suspend fun send(frame: ByteArray) {
            if (!open.get()) throw TransportException("pipe closed")
            try {
                out.send(frame)
            } catch (e: kotlinx.coroutines.channels.ClosedSendChannelException) {
                throw TransportException("pipe closed", e)
            }
        }

        override fun close(reason: String) {
            open.set(false)
            toServer.close()
            toClient.close()
        }
    }
}
