package com.aether.core.network.relay

import com.aether.core.common.time.FakeClock
import com.aether.core.network.nqe.NetworkQualityEstimator
import com.aether.core.network.testing.FakeConnectivity
import com.aether.core.network.testing.FakeDoze
import com.aether.core.network.testing.SchedulerClock
import com.aether.core.network.transport.AetherTransportSocket
import com.aether.core.network.transport.FrameConnection
import com.aether.core.network.transport.FrameConnector
import com.aether.core.network.transport.LocalFramePipe
import com.aether.core.network.transport.RawTestCodec
import com.aether.core.network.transport.TransportKind
import com.aether.core.proto.wire.ClientFrame
import com.aether.core.proto.wire.EncryptedMessage
import com.aether.core.proto.wire.serverFrame
import com.aether.core.proto.wire.serverReceipt
import com.google.protobuf.ByteString
import kotlin.random.Random
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** Phase 071: Wi-Fi ↔ cellular handover keeps every frame and sends none twice per connection. */
class NetworkMigrationTest {
    /** A gateway that stays silent (no acks) while [answer] is false, modelling replies lost in a handover. */
    private class Gateway(private val scope: CoroutineScope) : FrameConnector {
        override val kind = TransportKind.WEBSOCKET
        val pipes = mutableListOf<LocalFramePipe>()
        val perConnection = mutableListOf<MutableList<ClientFrame>>()
        var answer = true

        override suspend fun connect(bearerToken: String): FrameConnection {
            val pipe = LocalFramePipe()
            val seen = mutableListOf<ClientFrame>()
            pipes += pipe
            perConnection += seen
            scope.launch {
                runCatching {
                    for (raw in pipe.server.incoming) {
                        val frame = RawTestCodec.decodeClient(raw)
                        seen += frame
                        if (!answer || !frame.hasSend()) continue
                        val reply = serverFrame { receipt = serverReceipt { messageId = frame.send.id } }
                        pipe.server.send(RawTestCodec.encodeServer(reply.toBuilder().addAckSeq(frame.seq).build()))
                    }
                }
            }
            return pipe.client
        }
    }

    private fun frame(n: Int): ClientFrame = ClientFrame.newBuilder()
        .setSend(EncryptedMessage.newBuilder().setId(ByteString.copyFrom(ByteArray(16) { n.toByte() })))
        .build()

    private fun kotlinx.coroutines.test.TestScope.relay(gateway: Gateway, connectivity: FakeConnectivity) = RelayClient(
        socket = AetherTransportSocket(null, gateway, FakeClock()),
        codec = RawTestCodec,
        tokens = { "t" },
        connectivity = connectivity,
        estimator = NetworkQualityEstimator(SchedulerClock(testScheduler)),
        doze = FakeDoze(),
        clock = SchedulerClock(testScheduler),
        random = Random(5),
    )

    @Test
    fun `wifi lost mid-burst - unacked frames drain on cellular exactly once`() = runTest {
        val gateway = Gateway(backgroundScope)
        val connectivity = FakeConnectivity(FakeConnectivity.wifi(1))
        val client = relay(gateway, connectivity)
        client.start(backgroundScope)
        client.session.first { it != null }

        gateway.answer = false
        val handles = (1..5).map { client.dispatch(frame(it)) }
        val replies = handles.map { handle -> async { handle.await() } }
        runCurrent()
        assertEquals(5, gateway.perConnection[0].count { it.hasSend() })

        gateway.answer = true
        connectivity.switchTo(FakeConnectivity.cellular(2))
        advanceTimeBy(1_000)
        val ids = replies.awaitAll().map { it.receipt.messageId.byteAt(0).toInt() }

        assertEquals((1..5).toList(), ids)
        assertEquals(2, gateway.pipes.size)
        assertEquals(5, gateway.perConnection[1].count { it.hasSend() }, "each unacked frame re-sent once on the new network")
        assertEquals(ConnectionState.Connected(TransportKind.LOCAL), client.state.value)
    }

    @Test
    fun `wifi joining while cellular stays up re-attaches the socket on wifi`() = runTest {
        val gateway = Gateway(backgroundScope)
        val connectivity = FakeConnectivity(FakeConnectivity.cellular(7))
        val client = relay(gateway, connectivity)
        client.start(backgroundScope)
        val first = client.session.first { it != null }

        connectivity.handover(FakeConnectivity.wifi(8))
        advanceTimeBy(1_000)
        val second = client.session.first { it != null && it !== first }
        assertTrue(!first!!.isOpen)
        assertEquals(2, gateway.pipes.size)
        assertEquals(3, client.request(frame(3)).receipt.messageId.byteAt(0).toInt())
        assertTrue(second!!.isOpen)
    }

    @Test
    fun `capability changes on the same network do not churn the connection`() = runTest {
        val gateway = Gateway(backgroundScope)
        val connectivity = FakeConnectivity(FakeConnectivity.wifi(1))
        val client = relay(gateway, connectivity)
        client.start(backgroundScope)
        client.session.first { it != null }
        val snapshot = FakeConnectivity.wifi(1).copy(downstreamKbps = 900)
        connectivity.link.value = snapshot
        connectivity.events.tryEmit(com.aether.core.network.nqe.LinkEvent.CapabilitiesChanged(1, snapshot))
        advanceTimeBy(1_000)
        assertEquals(1, gateway.pipes.size)
        connectivity.events.tryEmit(com.aether.core.network.nqe.LinkEvent.CapabilitiesChanged(1, snapshot.copy(blocked = true)))
        advanceTimeBy(100)
        assertTrue(gateway.pipes.size >= 1)
        assertTrue(!gateway.pipes[0].client.isOpen, "a blocked network tears the socket down")
    }
}
