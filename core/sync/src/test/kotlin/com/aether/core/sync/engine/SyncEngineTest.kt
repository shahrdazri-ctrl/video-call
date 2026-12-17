package com.aether.core.sync.engine

import com.aether.core.common.dispatchers.AetherDispatchers
import com.aether.core.common.id.Ulid
import com.aether.core.common.time.FakeClock
import com.aether.core.database.DatabaseTransactionRunner
import com.aether.core.database.entity.SyncStateEntity
import com.aether.core.proto.WireIds.toByteString
import com.aether.core.proto.wire.ClientFrame
import com.aether.core.proto.wire.Content
import com.aether.core.proto.wire.ServerFrame
import com.aether.core.proto.wire.content
import com.aether.core.proto.wire.encryptedMessage
import com.aether.core.proto.wire.serverFrame
import com.aether.core.proto.wire.syncCursor
import com.aether.core.sync.inbound.ContentApplier
import com.aether.core.sync.inbound.InboundEnvelopeOpener
import com.aether.core.sync.inbound.Opened
import com.aether.core.sync.testing.Fixtures
import com.aether.core.sync.testing.TestTransactions
import com.aether.core.sync.testing.inMemoryDatabase
import com.google.protobuf.ByteString
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** Treats the ciphertext as the serialized `Content` (crypto is covered by :core:crypto). */
val PlaintextOpener = InboundEnvelopeOpener { env ->
    Opened.Decrypted(env, Ulid.fromBytes(env.senderUser.toByteArray()).toString(), env.senderDevice, Content.parseFrom(env.ciphertext))
}

@RunWith(RobolectricTestRunner::class)
class SyncEngineTest {
    private val clock = FakeClock()
    private val fx = Fixtures(clock)
    private val db = inMemoryDatabase(clock)
    private val worker = Executors.newFixedThreadPool(2).asCoroutineDispatcher()
    private val dispatchers = object : AetherDispatchers {
        override val main = worker
        override val io = worker
        override val default = worker
        override val serial = worker
    }
    private val scope = CoroutineScope(SupervisorJob() + worker)
    private val acked = mutableListOf<ByteString>()

    private inner class FakeSource : InboundSource {
        override val deliveries = Channel<ServerFrame>(Channel.UNLIMITED)
        override val syncReplies = Channel<ServerFrame>(Channel.UNLIMITED)
        val requests = mutableListOf<ClientFrame>()
        var pages: ArrayDeque<Pair<List<ServerFrame>, ServerFrame>> = ArrayDeque()

        override suspend fun request(frame: ClientFrame): ServerFrame {
            requests += frame
            val (deliver, reply) = pages.removeFirst()
            deliver.forEach { deliveries.send(it) }
            syncReplies.send(reply)
            return serverFrame { }
        }
    }

    private val source = FakeSource()
    private val transactions = AtomicInteger()
    private val runner = object : DatabaseTransactionRunner {
        val inner = TestTransactions(db)

        override suspend fun <T> invoke(block: suspend () -> T): T {
            transactions.incrementAndGet()
            return inner(block)
        }
    }

    private val engine = SyncEngine(
        source = source,
        opener = PlaintextOpener,
        applier = ContentApplier(db.chatDao(), db.userDao(), db.messageDao()),
        syncState = db.syncStateDao(),
        transaction = runner,
        acks = { ids -> synchronized(acked) { acked += ids } },
        clock = clock,
        dispatchers = dispatchers,
    )

    @After
    fun tearDown() {
        scope.cancel()
        worker.close()
        db.close()
    }

    private fun delivery(n: Int, id: Ulid = fx.ulids.next()) = serverFrame {
        deliver = encryptedMessage {
            this.id = id.toByteString()
            senderUser = Ulid.parse(Fixtures.PEER).toByteString()
            senderDevice = 1
            serverTs = 1_700_000_000_000L + n
            ciphertext = content {
                text = "message $n"
                sentAt = 1_700_000_000_000L + n
            }.toByteString()
        }
    }

    @Test
    fun tenThousandMessagesStreamInBatchesOfAHundredOffTheMainThread(): Unit = runBlocking {
        val mainThread = Thread.currentThread()
        val writerThreads = java.util.concurrent.ConcurrentHashMap.newKeySet<Thread>()
        val probing = ContentApplier(db.chatDao(), db.userDao(), db.messageDao())
        val probeEngine = SyncEngine(
            source, PlaintextOpener,
            { item, at -> writerThreads += Thread.currentThread(); probing.apply(item, at) },
            db.syncStateDao(), runner, { ids -> synchronized(acked) { acked += ids } }, clock, dispatchers,
        )
        repeat(10_000) { source.deliveries.send(delivery(it)) }
        probeEngine.start(scope)
        val started = System.nanoTime()
        withTimeout(120_000) { probeEngine.progress.first { it.applied == 10_000L } }
        val elapsedMs = (System.nanoTime() - started) / 1_000_000

        assertEquals(100L, probeEngine.progress.value.batches)
        assertEquals(100, transactions.get())
        assertEquals(10_000, acked.size)
        assertTrue("writes must never run on the caller/main thread", mainThread !in writerThreads)
        val chat = db.chatDao().findDirectChat(Fixtures.PEER)!!
        assertEquals(10_000, db.chatDao().get(chat.id)!!.unreadCount)
        assertTrue("10k messages took ${elapsedMs}ms", elapsedMs < 120_000)
    }

    @Test
    fun redeliveriesAreDeduplicatedAndStillAcknowledged(): Unit = runBlocking {
        val id = fx.ulids.next()
        engine.processBatch(listOf(delivery(1, id), delivery(2)))
        engine.processBatch(listOf(delivery(1, id)))
        val progress = engine.progress.value
        assertEquals(2L, progress.applied)
        assertEquals(1L, progress.duplicates)
        assertEquals(3, acked.size)
    }

    @Test
    fun catchUpPagesFromTheStoredCursorUntilNoMore(): Unit = runBlocking {
        db.syncStateDao().recordSuccess(SyncStateEntity.SCOPE_MAILBOX, "41", 0L, fx.now())
        source.pages = ArrayDeque(
            listOf(
                listOf(delivery(1), delivery(2)) to serverFrame { sync = syncCursor { streamPos = "43"; hasMore = true } },
                listOf(delivery(3)) to serverFrame { sync = syncCursor { streamPos = "44" } },
            ),
        )
        engine.start(scope)
        assertEquals(2, engine.catchUp())
        assertEquals(listOf("41", "43"), source.requests.map { it.sync.streamPos })
        assertEquals("44", db.syncStateDao().get(SyncStateEntity.SCOPE_MAILBOX)!!.cursor)
        withTimeout(10_000) { engine.progress.first { it.applied == 3L } }
    }
}
