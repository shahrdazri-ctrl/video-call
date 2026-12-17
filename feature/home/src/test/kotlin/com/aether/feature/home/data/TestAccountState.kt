package com.aether.feature.home.data

import com.aether.core.common.dispatchers.SingleAetherDispatchers
import com.aether.core.common.time.Clock
import com.aether.core.database.AetherDatabase
import com.aether.core.database.RoomTransactionRunner
import com.aether.core.database.model.OutboxKind
import com.aether.core.proto.wire.Content
import com.aether.core.proto.wire.SelfSync
import com.aether.core.sync.crdt.HybridLogicalClock
import com.aether.core.sync.outbox.OutboxPayload
import com.aether.core.sync.outbox.OutboxProcessor
import com.aether.core.sync.outbox.SealResult
import com.aether.core.sync.selfsync.AccountStateSync
import com.aether.core.sync.selfsync.ChatRefs
import java.time.Instant
import kotlinx.coroutines.Dispatchers

/** The real [AccountStateSync] over [db]; its outbox never drains, so tests can read the queued self-sync ops. */
fun accountStateSync(db: AetherDatabase, clock: Clock): AccountStateSync {
    val transaction = RoomTransactionRunner(db)
    val hlc = HybridLogicalClock(clock)
    val outbox = OutboxProcessor(
        transaction,
        db.outboxDao(),
        db.messageDao(),
        hlc,
        { SealResult.Sealed(emptyList()) },
        { _, _ -> error("no network in home tests") },
        clock,
        SingleAetherDispatchers(Dispatchers.Unconfined),
    )
    val refs = ChatRefs(db.chatDao(), db.groupDao())
    return AccountStateSync(transaction, hlc, outbox, db.chatDao(), refs, db.draftDao(), db.starDao(), db.folderDao())
}

/** Every self-sync op waiting in the outbox, oldest first. */
suspend fun queuedSelfSync(db: AetherDatabase): List<SelfSync> = db.outboxDao().ready(Instant.parse("9999-01-01T00:00:00Z"), Int.MAX_VALUE)
    .filter { it.kind == OutboxKind.SELF_SYNC }
    .map { row ->
        val envelope = OutboxPayload.decode(row.payload.toByteArray()) as OutboxPayload.Envelope
        check(envelope.recipients.isEmpty() && envelope.selfSync) { "self-sync must only reach the user's own devices" }
        Content.parseFrom(envelope.content).selfSync
    }
