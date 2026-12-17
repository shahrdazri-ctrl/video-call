package com.aether.core.sync.integration

import com.aether.core.common.id.Ulid
import com.aether.core.network.codec.WireFrameCodec
import com.aether.core.network.transport.FrameConnection
import com.aether.core.network.transport.FrameConnector
import com.aether.core.network.transport.LocalFramePipe
import com.aether.core.network.transport.TransportKind
import com.aether.core.proto.WireIds
import com.aether.core.proto.WireIds.toByteString
import com.aether.core.proto.wire.AckBatch
import com.aether.core.proto.wire.EncryptedMessage
import com.aether.core.proto.wire.ServerFrame
import com.aether.core.proto.wire.pong
import com.aether.core.proto.wire.serverFrame
import com.aether.core.proto.wire.serverReceipt
import com.aether.core.proto.wire.syncCursor
import com.google.protobuf.ByteString
import java.io.IOException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/**
 * In-process JVM stand-in for the Go relay (`backend/internal/relay`): bearer token = account id, one mailbox per
 * account keyed by message id (the relay's de-duplication key), whole-mailbox drain on connect, live pushes,
 * `ServerReceipt` + `ack_seq` replies, SERVER_DELIVERY acks delete mailbox rows, sync answered with an empty page.
 * Speaks the real Protobuf + Zstd wire codec, so byte counts are the production ones.
 */
class FakeRelayGateway(private val codec: WireFrameCodec, private val scope: CoroutineScope) {
    private val lock = Any()
    private val mailboxes = HashMap<String, LinkedHashMap<ByteString, EncryptedMessage>>()
    private val live = HashMap<String, MutableList<FrameConnection>>()
    private val accepted = HashSet<ByteString>()

    /** Wire size (codec frame bytes) of each distinct accepted send, by message id. */
    val acceptedWireBytes = LinkedHashMap<ByteString, Int>()
    var sendFrames = 0
        private set
    var connections = 0
        private set

    fun pending(user: String): Int = synchronized(lock) { mailboxes[user]?.size ?: 0 }

    fun connector(): FrameConnector = object : FrameConnector {
        override val kind = TransportKind.WEBSOCKET

        override suspend fun connect(bearerToken: String): FrameConnection {
            val user = bearerToken
            val pipe = LocalFramePipe()
            val backlog = synchronized(lock) {
                connections++
                live.getOrPut(user) { mutableListOf() } += pipe.server
                mailboxes[user]?.values?.toList().orEmpty()
            }
            scope.launch {
                try {
                    backlog.forEach { pipe.server.send(codec.encode(serverFrame { deliver = it })) }
                    for (raw in pipe.server.incoming) handle(user, pipe.server, raw)
                } catch (_: IOException) {
                    // Connection reset by the chaos layer: the client reconnects.
                } finally {
                    synchronized(lock) { live[user]?.remove(pipe.server) }
                }
            }
            return pipe.client
        }
    }

    private suspend fun handle(user: String, connection: FrameConnection, raw: ByteArray) {
        val frame = codec.decodeClient(raw)
        val reply: ServerFrame? = when {
            frame.hasSend() -> accept(user, frame.send, raw.size)
            frame.hasAck() && frame.ack.kind == AckBatch.Kind.SERVER_DELIVERY -> {
                val ids = WireIds.unpackIds(frame.ack.messageIds).map { it.toByteString() }
                synchronized(lock) { mailboxes[user]?.keys?.removeAll(ids.toSet()) }
                null
            }
            frame.hasSync() -> {
                connection.send(codec.encode(serverFrame { sync = syncCursor { streamPos = "0" } }))
                null
            }
            frame.hasPing() -> serverFrame { pong = pong { clientTs = frame.ping.clientTs } }
            else -> null
        }
        if (reply != null || frame.seq != 0) {
            val withAck = (reply ?: ServerFrame.getDefaultInstance()).toBuilder().apply { if (frame.seq != 0) addAckSeq(frame.seq) }.build()
            connection.send(codec.encode(withAck))
        }
    }

    private suspend fun accept(user: String, message: EncryptedMessage, wireBytes: Int): ServerFrame {
        val stamped = message.toBuilder()
            .setSenderUser(Ulid.parse(user).toByteString())
            .setSenderDevice(1)
            .setServerTs(System.currentTimeMillis())
            .build()
        val recipient = Ulid.fromBytes(message.recipient.toByteArray()).toString()
        val targets = synchronized(lock) {
            sendFrames++
            if (!accepted.add(message.id)) return@synchronized emptyList()
            acceptedWireBytes[message.id] = wireBytes
            mailboxes.getOrPut(recipient) { LinkedHashMap() }[message.id] = stamped
            live[recipient].orEmpty().toList()
        }
        targets.forEach { runCatching { it.send(codec.encode(serverFrame { deliver = stamped })) } }
        return serverFrame {
            receipt = serverReceipt {
                messageId = message.id
                serverTs = stamped.serverTs
            }
        }
    }
}
