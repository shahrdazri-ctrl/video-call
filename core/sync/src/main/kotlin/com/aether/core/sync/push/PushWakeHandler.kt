package com.aether.core.sync.push

import android.content.Context
import android.os.PowerManager
import com.aether.core.common.dispatchers.AetherDispatchers
import com.aether.core.common.log.SafeLogger
import com.aether.core.common.time.Clock
import com.aether.core.network.transport.ConnectionLostException
import com.aether.core.network.transport.FrameConnection
import com.aether.core.network.transport.RelayFrameCodec
import com.aether.core.network.transport.RelaySession
import com.aether.core.proto.WireIds
import com.aether.core.proto.WireIds.toUlid
import com.aether.core.proto.wire.AckBatch
import com.aether.core.proto.wire.ServerFrame
import com.aether.core.proto.wire.SyncCursor
import com.aether.core.proto.wire.ackBatch
import com.aether.core.proto.wire.clientFrame
import com.aether.core.proto.wire.syncCursor
import com.aether.core.sync.engine.ServerAckSink
import com.aether.core.sync.engine.SyncEngine
import com.google.protobuf.ByteString
import java.io.IOException
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.channels.ClosedReceiveChannelException
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.withTimeout

/** Keeps the CPU awake for at most a few seconds while a push is handled. */
interface WakeLockHolder {
    fun acquire(timeoutMillis: Long)

    fun release()
}

class AndroidWakeLock(context: Context) : WakeLockHolder {
    private val lock = (context.getSystemService(Context.POWER_SERVICE) as PowerManager)
        .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "aether:push")
        .apply { setReferenceCounted(false) }

    override fun acquire(timeoutMillis: Long) = lock.acquire(timeoutMillis)

    override fun release() {
        if (lock.isHeld) lock.release()
    }
}

/**
 * Phase 073 — drains the mailbox over a dedicated short-lived relay connection (used when a push arrives and the
 * long-lived connection is not up): requests `SyncCursor` pages from the start of the pending mailbox, stores each
 * batch through [SyncEngine.processBatch], acknowledges it on the same socket (`SERVER_DELIVERY`) and closes.
 */
class PendingEnvelopeFetcher(
    private val connect: suspend () -> FrameConnection,
    private val codec: RelayFrameCodec,
    private val engine: SyncEngine,
    private val clock: Clock,
    private val pageSize: Int = PAGE_SIZE,
) {
    /** Returns the number of state-changing envelopes stored. */
    suspend fun fetch(): Int = coroutineScope {
        val session = RelaySession(connect(), codec, clock)
        val reader = session.start(this)
        try {
            var stored = 0
            var cursor = ""
            do {
                val pending = ArrayList<ServerFrame>()
                launch { session.request(clientFrame { sync = syncCursor { streamPos = cursor; limit = pageSize } }) }
                val page = awaitPage(session, pending)
                val ids = ArrayList<ByteString>()
                pending.chunked(BATCH).forEach { batch -> stored += engine.processBatch(batch, ServerAckSink { ids += it }).size }
                ids.chunked(MAX_ACK_IDS).forEach { chunk ->
                    session.request(
                        clientFrame {
                            ack = ackBatch {
                                kind = AckBatch.Kind.SERVER_DELIVERY
                                messageIds = WireIds.packIds(chunk.map { it.toUlid() })
                            }
                        },
                    )
                }
                cursor = page.streamPos
            } while (page.hasMore)
            stored
        } finally {
            session.close("push fetch done")
            reader.join()
        }
    }

    /**
     * Collects deliveries until the page's `SyncCursor` reply. Deliveries precede the reply on the wire and the
     * select is biased to its first clause, so every envelope of the page is collected before the reply is seen.
     */
    private suspend fun awaitPage(session: RelaySession, into: MutableList<ServerFrame>): SyncCursor {
        try {
            while (true) {
                val reply = select<SyncCursor?> {
                    session.streams.deliveries.onReceive { into += it; null }
                    session.streams.sync.onReceive { it.sync }
                }
                if (reply != null) return reply
            }
        } catch (e: ClosedReceiveChannelException) {
            throw ConnectionLostException(e)
        }
    }

    private companion object {
        const val PAGE_SIZE = 500
        const val BATCH = 100
        const val MAX_ACK_IDS = 1_000
    }
}

/**
 * Entry point for FCM/UnifiedPush wake-ups. Holds a partial wakelock for at most [WAKELOCK_MS] (3 s), and fetches
 * pending envelopes over a short-lived socket unless the long-lived relay connection is already attached (it then
 * receives them itself). Notifications follow from `SyncEngine.applied` via [NotificationDispatcher].
 */
class PushWakeHandler(
    /** True while the long-lived relay connection is attached (`RelayClient.session`). */
    private val relayAttached: () -> Boolean,
    private val fetcher: PendingEnvelopeFetcher,
    private val wakeLock: WakeLockHolder,
    dispatchers: AetherDispatchers,
) {
    private val scope = CoroutineScope(SupervisorJob() + dispatchers.io)
    private val running = AtomicBoolean(false)

    fun onWake(): Job? {
        if (!running.compareAndSet(false, true)) return null
        wakeLock.acquire(WAKELOCK_MS)
        return scope.launch {
            try {
                if (relayAttached()) return@launch
                val stored = withTimeout(FETCH_TIMEOUT_MS) { fetcher.fetch() }
                SafeLogger.d(TAG) { "push fetch stored $stored envelopes" }
            } catch (e: IOException) {
                SafeLogger.w(TAG, e) { "push fetch failed; the relay connection will catch up" }
            } catch (e: TimeoutCancellationException) {
                SafeLogger.w(TAG, e) { "push fetch timed out" }
            } finally {
                running.set(false)
                wakeLock.release()
            }
        }
    }

    companion object {
        private const val TAG = "PushWake"
        const val WAKELOCK_MS = 3_000L

        /** High-priority FCM grants ~20 s of execution; stay inside it. */
        const val FETCH_TIMEOUT_MS = 15_000L
    }
}
