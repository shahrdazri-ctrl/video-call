package com.aether.core.sync.integration

import com.aether.core.common.dispatchers.SingleAetherDispatchers
import com.aether.core.common.id.Ulid
import com.aether.core.common.time.Clock
import com.aether.core.common.time.SystemClock
import com.aether.core.crypto.identity.LocalKeyBootstrapper
import com.aether.core.crypto.identity.PersistentIdentityStore
import com.aether.core.crypto.identity.PersistentPreKeyStore
import com.aether.core.crypto.identity.ProtocolAddress
import com.aether.core.crypto.keystore.InMemorySecureBlobStore
import com.aether.core.crypto.pqxdh.PreKeyBundleFactory
import com.aether.core.crypto.session.PersistentSessionStore
import com.aether.core.crypto.session.SessionManager
import com.aether.core.database.AetherDatabase
import com.aether.core.database.entity.DeviceEntity
import com.aether.core.database.model.MessageStatus
import com.aether.core.network.chaos.ChaosConfig
import com.aether.core.network.chaos.ChaosConnectorDecorator
import com.aether.core.network.chaos.ChaosNetwork
import com.aether.core.network.chaos.FlapSchedule
import com.aether.core.network.codec.FrameHeader
import com.aether.core.network.codec.WireFrameCodec
import com.aether.core.network.codec.ZstdDictionaryCompressor
import com.aether.core.network.codec.ZstdDictionarySource
import com.aether.core.network.heartbeat.DozeState
import com.aether.core.network.nqe.ConnectivityMonitor
import com.aether.core.network.nqe.LinkEvent
import com.aether.core.network.nqe.LinkSnapshot
import com.aether.core.network.nqe.LinkTransport
import com.aether.core.network.nqe.NetworkProfile
import com.aether.core.network.nqe.NetworkQualityEstimator
import com.aether.core.network.relay.DeviceCredentials
import com.aether.core.network.relay.RelayClient
import com.aether.core.network.scheduler.PriorityFrameScheduler
import com.aether.core.network.transport.AetherTransportSocket
import com.aether.core.proto.WireIds.toByteString
import com.aether.core.proto.wire.EncryptedMessage
import com.aether.core.proto.wire.clientFrame
import com.aether.core.proto.wire.content
import com.aether.core.proto.wire.encryptedMessage
import com.aether.core.sync.crdt.HybridLogicalClock
import com.aether.core.sync.engine.ReattachCoordinator
import com.aether.core.sync.engine.RelayInboundSource
import com.aether.core.sync.engine.SchedulerServerAckSink
import com.aether.core.sync.engine.SyncEngine
import com.aether.core.sync.inbound.ContentApplier
import com.aether.core.sync.inbound.SessionEnvelopeOpener
import com.aether.core.sync.outbox.OutboxProcessor
import com.aether.core.sync.outbox.SchedulerOutboxTransport
import com.aether.core.sync.outbox.SessionEnvelopeSealer
import com.aether.core.sync.testing.Fixtures
import com.aether.core.sync.testing.TestTransactions
import com.aether.core.sync.testing.inMemoryDatabase
import com.google.protobuf.ByteString
import java.io.File
import java.time.Instant
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * Phase 079 — end to end over the simulated survival link: real Double Ratchet sessions, real outbox, scheduler,
 * relay client, Protobuf + Zstd codec and sync engine on both phones, an in-process relay, and the chaos layer
 * (2G 32 kbps, 800 ms latency, 25 % loss, connection resets, an airplane-mode flap) between them.
 */
@RunWith(RobolectricTestRunner::class)
class ChaosDeliveryTest {
    private val clock: Clock = SystemClock()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val dispatchers = SingleAetherDispatchers(Dispatchers.Default)
    private val dictionary = File("../network/src/main/assets/zdict/chat_v1.zdict").readBytes()
    private val compressor = ZstdDictionaryCompressor(ZstdDictionarySource { v -> dictionary.takeIf { v == FrameHeader.DICT_CHAT_V1 } })
    private val codec = WireFrameCodec(compressor)
    private val gateway = FakeRelayGateway(codec, scope)
    private val databases = mutableListOf<AetherDatabase>()

    private val survival2g = ChaosConfig.SURVIVAL
        .withResets(0.04)
        .withFlaps(FlapSchedule(upMillis = 60_000, downMillis = 6_000))
        .scaled(0.02)

    @After
    fun tearDown() {
        scope.cancel()
        databases.forEach { it.close() }
        compressor.close()
    }

    private class Link : ConnectivityMonitor {
        override val link = MutableStateFlow(LinkSnapshot.NONE)
        override val events = MutableSharedFlow<LinkEvent>(extraBufferCapacity = 16)

        override fun start() = Unit

        override fun stop() = Unit

        fun cellular2g(id: Long) {
            link.value = LinkSnapshot(id, true, true, false, LinkTransport.CELLULAR, downstreamKbps = 32, upstreamKbps = 32)
            events.tryEmit(LinkEvent.Available(id))
        }
    }

    private object Awake : DozeState {
        override val dozing = MutableStateFlow(false)
    }

    /** A device's protocol state over in-memory sealed stores. */
    private open inner class Keys(val user: String) {
        private val blobs = InMemorySecureBlobStore()
        private val identity = PersistentIdentityStore(blobs, clock)
        private val preKeys = PersistentPreKeyStore(blobs)
        val sessions = SessionManager(identity, preKeys, PersistentSessionStore(blobs), clock)
        val address = ProtocolAddress(user, 1)

        suspend fun bootstrap() = LocalKeyBootstrapper(identity, preKeys, clock).bootstrap(5)

        suspend fun bundle() = PreKeyBundleFactory(identity, preKeys).create(1, emptySet())
    }

    /** One phone: keys, database, relay client over its own chaos link, outbox and sync engine. */
    private inner class Phone(user: String, chaos: ChaosConfig) : Keys(user) {
        val db = inMemoryDatabase(clock).also { databases += it }
        val link = Link()
        val network = ChaosNetwork(chaos)
        private val credentials = object : DeviceCredentials {
            override suspend fun userId() = Ulid.parse(user)

            override suspend fun deviceId() = 1

            override suspend fun sign(message: ByteArray) = ByteArray(64)
        }
        val relay = RelayClient(
            socket = AetherTransportSocket(null, ChaosConnectorDecorator { network }.decorate(gateway.connector()), clock),
            codec = codec,
            tokens = { user },
            connectivity = link,
            estimator = NetworkQualityEstimator(clock),
            doze = Awake,
            clock = clock,
        )
        val scheduler = PriorityFrameScheduler(relay, MutableStateFlow(NetworkProfile.SURVIVAL_2G), MutableStateFlow(false), clock)
        val outbox = OutboxProcessor(
            transaction = TestTransactions(db),
            outbox = db.outboxDao(),
            messages = db.messageDao(),
            hlc = HybridLogicalClock(clock),
            sealer = SessionEnvelopeSealer(sessions, db.deviceDao(), credentials, compressor),
            transport = SchedulerOutboxTransport(scheduler),
            clock = clock,
            dispatchers = dispatchers,
            receiptDelayMillis = { 0L },
            linkUp = { relay.session.value?.isOpen == true },
        )
        val engine = SyncEngine(
            RelayInboundSource(relay),
            SessionEnvelopeOpener(sessions, compressor),
            ContentApplier(db.chatDao(), db.userDao(), db.messageDao()),
            db.syncStateDao(),
            TestTransactions(db),
            SchedulerServerAckSink(scheduler),
            clock,
            dispatchers,
        )

        fun start() {
            relay.start(scope)
            scheduler.start(scope)
            outbox.start(scope)
            engine.start(scope)
            ReattachCoordinator(relay.session.filterNotNull(), outbox, engine).start(scope)
        }
    }

    /** An existing conversation: PQXDH done and one reply received, so sends are plain ratchet messages. */
    private suspend fun converse(alice: Keys, bob: Keys) {
        alice.bootstrap()
        bob.bootstrap()
        alice.sessions.processPreKeyBundle(bob.address, bob.bundle())
        bob.sessions.decrypt(alice.address, alice.sessions.encrypt(bob.address, "hi".toByteArray()))
        alice.sessions.decrypt(bob.address, bob.sessions.encrypt(alice.address, "hey".toByteArray()))
    }

    /**
     * What the same messages cost sent the naive way: one relay frame per message, `Content` encrypted without the
     * dictionary (same ratchet, same envelope fields, same codec). Measured on a separate session pair so the
     * phones' ratchets are untouched.
     */
    private suspend fun naiveWireBytes(ids: List<Ulid>, contents: List<ByteArray>, recipient: String): Int {
        val sender = Keys(Fixtures.SELF)
        val receiver = Keys(recipient)
        converse(sender, receiver)
        return ids.indices.sumOf { i ->
            val ciphertext = sender.sessions.encrypt(receiver.address, contents[i])
            val frame = clientFrame {
                seq = i + 1
                send = encryptedMessage {
                    id = ids[i].toByteString()
                    this.recipient = Ulid.parse(recipient).toByteString()
                    recipientDevice = 1
                    type = EncryptedMessage.Type.CIPHERTEXT
                    this.ciphertext = ByteString.copyFrom(ciphertext.serialize())
                }
            }
            codec.encode(frame).size
        }
    }

    private suspend fun eventually(what: String, timeoutMillis: Long = 120_000, condition: suspend () -> Boolean) {
        withTimeout(timeoutMillis) { while (!condition()) delay(POLL_MS) }
        assertTrue(what, condition())
    }

    @Test
    fun fiftyOfflineMessagesArriveOnceInOrderOverLossy2g(): Unit = runBlocking {
        val alice = Phone(Fixtures.SELF, survival2g.seeded(11))
        val bob = Phone(Fixtures.PEER, survival2g.seeded(23))
        val fx = Fixtures(clock)
        val chat = fx.seedChat(alice.db)
        converse(alice, bob)
        alice.db.deviceDao().upsert(DeviceEntity(userId = bob.user, deviceId = 1, registrationId = 2, linkedAt = Instant.now()))
        alice.start()
        bob.start()

        // Offline: everything is persisted and queued; nothing leaves the phone.
        val texts = chatScript()
        val contents = texts.map { text -> content { this.text = text }.toByteArray() }
        val ids = texts.mapIndexed { i, text ->
            val bundle = fx.outgoing(chat.id, text)
            alice.outbox.enqueueMessage(bundle, listOf(bob.user), contents[i])
            bundle.message.id
        }
        delay(300)
        assertEquals(0, gateway.connections)
        ids.forEach { assertTrue(alice.db.messageDao().get(it)!!.status in setOf(MessageStatus.QUEUED, MessageStatus.SENDING)) }

        // The 2G link comes up (25 % loss, resets, a flap); Bob is on the same kind of link.
        alice.link.cellular2g(1)
        bob.link.cellular2g(2)
        alice.relay.session.filterNotNull().first()

        eventually("all 50 acknowledged by the relay") { ids.all { alice.db.messageDao().get(it)!!.status == MessageStatus.SENT } }
        eventually("all 50 stored on Bob's phone") { ids.all { bob.db.messageDao().get(it) != null } }
        eventually("Bob's mailbox drained") { gateway.pending(bob.user) == 0 }

        // 100 % delivery, zero duplicates, exact order, decrypted bodies intact.
        val bobChat = bob.db.chatDao().findDirectChat(alice.user)!!
        val stored = bob.db.messageDao().observeLatest(bobChat.id, limit = 200).first().map { it.message }
        assertEquals("no duplicates", ids.size, stored.size)
        assertEquals(ids.size, bob.db.chatDao().get(bobChat.id)!!.unreadCount)
        val ordered = stored.sortedWith(compareBy({ it.timestamp }, { it.id }))
        assertEquals("exact order", ids, ordered.map { it.id })
        assertEquals(texts, ordered.map { it.body })
        assertEquals(0, alice.db.outboxDao().observePendingCount().first())

        // Wire compression: the distinct sends the relay accepted (codec frames, ratchet overhead included) versus the
        // same 50 messages as naive per-message frames without dictionary compression.
        val naive = naiveWireBytes(ids, contents, bob.user)
        val wire = gateway.acceptedWireBytes.values.sum()
        val savings = 1.0 - wire.toDouble() / naive
        val report = "$naive naive -> $wire wire bytes (${"%.1f".format(savings * 100)} % saved), " +
            "${gateway.sendFrames} send frames, ${gateway.connections} connections, " +
            "retransmits up=${alice.network.uplink.retransmits} down=${bob.network.downlink.retransmits}"
        assertTrue(report, savings >= 0.55)
        assertTrue("the chaos layer really interfered: $report", alice.network.uplink.retransmits + bob.network.downlink.retransmits > 0)
    }

    @Test
    fun messagesTypedDuringResetsAndFlapsStillArriveExactlyOnceInOrder(): Unit = runBlocking {
        val harsh = survival2g.withResets(0.12).withFlaps(FlapSchedule(upMillis = 20_000, downMillis = 4_000))
        val alice = Phone(Fixtures.SELF, harsh.seeded(5))
        val bob = Phone(Fixtures.PEER, harsh.seeded(9))
        val fx = Fixtures(clock)
        val chat = fx.seedChat(alice.db)
        converse(alice, bob)
        alice.db.deviceDao().upsert(DeviceEntity(userId = bob.user, deviceId = 1, registrationId = 2, linkedAt = Instant.now()))
        alice.start()
        bob.start()
        alice.link.cellular2g(1)
        bob.link.cellular2g(2)

        val texts = chatScript()
        val ids = texts.map { text ->
            val bundle = fx.outgoing(chat.id, text)
            alice.outbox.enqueueMessage(bundle, listOf(bob.user), content { this.text = text }.toByteArray())
            delay(TYPING_GAP_MS)
            bundle.message.id
        }

        eventually("all 50 stored on Bob's phone", timeoutMillis = 240_000) { ids.all { bob.db.messageDao().get(it) != null } }
        eventually("all 50 acknowledged") { ids.all { alice.db.messageDao().get(it)!!.status == MessageStatus.SENT } }
        val bobChat = bob.db.chatDao().findDirectChat(alice.user)!!
        val stored = bob.db.messageDao().observeLatest(bobChat.id, limit = 200).first().map { it.message }
        assertEquals("no duplicates", ids.size, stored.size)
        assertEquals(ids.size, bob.db.chatDao().get(bobChat.id)!!.unreadCount)
        assertEquals("exact order", ids, stored.sortedWith(compareBy({ it.timestamp }, { it.id })).map { it.id })
        assertTrue("resets forced reconnects (${gateway.connections})", gateway.connections > 2)
    }

    private companion object {
        const val POLL_MS = 50L
        const val TYPING_GAP_MS = 40L

        /** A realistic 50-message burst typed while offline (mixed lengths, names, times, emoji). */
        fun chatScript(): List<String> {
            val lines = listOf(
                "hey are you still coming tonight?",
                "we're meeting at 8 near the station",
                "running a bit late, be there in 20 min",
                "ok sounds good, see you soon",
                "thanks so much ❤️",
                "did you see the message from Maria about the trip?",
                "can you send me the address again please",
                "I'm at the cafe near the market, the one with the blue door",
                "haha yes 😂😂",
                "no worries, take your time",
                "what time does the train leave tomorrow morning?",
                "I think it's 7:45 but let me check",
                "ok I'll bring the documents and the charger",
                "the signal here is really bad, messages might be slow",
                "call me when you get this",
                "did you eat already? we can get something on the way",
                "yes please, I'm starving",
                "let's meet at the bus stop instead",
                "on my way now",
                "where are you? I can't find you",
            )
            val names = listOf("Maria", "Ahmed", "Priya", "João", "Lena")
            return List(50) { i ->
                val base = lines[(i * 7) % lines.size]
                when (i % 5) {
                    0 -> "$base ${names[i % names.size]}"
                    1 -> "$base at ${1 + i % 12}:${(i * 5 % 60).toString().padStart(2, '0')}"
                    else -> base
                }
            }
        }
    }
}
