package com.aether.core.sync.crdt

import com.aether.core.common.id.Ulid
import com.aether.core.database.DatabaseTransactionRunner
import com.aether.core.database.dao.MessageDao
import com.aether.core.database.dao.PinDao
import com.aether.core.database.dao.ReactionDao
import com.aether.core.database.entity.PinnedMessageEntity
import com.aether.core.database.entity.ReactionEntity
import com.aether.core.database.model.OutboxKind
import com.aether.core.proto.WireIds.toByteString
import com.aether.core.proto.wire.content
import com.aether.core.proto.wire.edit
import com.aether.core.proto.wire.reaction
import com.aether.core.proto.wire.revoke
import com.aether.core.sync.outbox.OutboxProcessor
import java.time.Instant

/**
 * Local side of the CRDT: applies the user's own edit/revoke/reaction/pin immediately (optimistic, SSOT) and queues
 * the operation in the same transaction. The operation id is minted by the [HybridLogicalClock], so the stamp the
 * local DAOs store is exactly the stamp every peer recovers from the id.
 */
class LocalOperations(
    private val transaction: DatabaseTransactionRunner,
    private val hlc: HybridLogicalClock,
    private val outbox: OutboxProcessor,
    private val messages: MessageDao,
    private val reactions: ReactionDao,
    private val pins: PinDao,
    private val selfUserId: suspend () -> String,
) {
    suspend fun react(chatId: Ulid, messageId: Ulid, emoji: String, recipients: List<String>, remove: Boolean = false): Boolean {
        val id = hlc.nextOperationId()
        val stamp = HybridLogicalClock.of(id)
        val self = selfUserId()
        val body = content {
            reaction = reaction {
                targetId = messageId.toByteString()
                this.emoji = emoji
                this.remove = remove
            }
        }
        return transaction {
            val applied = if (remove) {
                reactions.remove(messageId, self, emoji, stamp) > 0
            } else {
                reactions.react(ReactionEntity(messageId, self, emoji, at(stamp), isPending = true, hlc = stamp), exclusive = true)
            }
            if (applied) queue(OutboxKind.REACTION, chatId, messageId, recipients, body.toByteArray(), id)
            applied
        }.also { outbox.wake() }
    }

    suspend fun edit(chatId: Ulid, messageId: Ulid, newText: String, recipients: List<String>): Boolean {
        val id = hlc.nextOperationId()
        val stamp = HybridLogicalClock.of(id)
        val body = content {
            edit = edit {
                targetId = messageId.toByteString()
                text = newText
            }
        }
        return transaction {
            val applied = messages.applyEdit(messageId, newText, at(stamp), stamp)
            if (applied) queue(OutboxKind.EDIT, chatId, messageId, recipients, body.toByteArray(), id)
            applied
        }.also { outbox.wake() }
    }

    suspend fun revoke(chatId: Ulid, messageId: Ulid, recipients: List<String>): Boolean {
        val id = hlc.nextOperationId()
        val stamp = HybridLogicalClock.of(id)
        val body = content { revoke = revoke { targetId = messageId.toByteString() } }
        return transaction {
            val current = messages.get(messageId) ?: return@transaction false
            if (current.isRevoked) return@transaction false
            messages.revoke(messageId, at(stamp), stamp)
            queue(OutboxKind.REVOKE, chatId, messageId, recipients, body.toByteArray(), id)
            true
        }.also { outbox.wake() }
    }

    /** Pins are per-device state (no wire operation); returns pins evicted by the 5-per-chat cap. */
    suspend fun pin(chatId: Ulid, messageId: Ulid): List<Ulid> {
        val stamp = hlc.now()
        val pin = PinnedMessageEntity(chatId = chatId, messageId = messageId, pinnedBy = selfUserId(), pinnedAt = at(stamp), hlc = stamp)
        return pins.pin(pin)
    }

    suspend fun unpin(chatId: Ulid, messageId: Ulid): Boolean = pins.unpin(chatId, messageId, hlc.now()) > 0

    private suspend fun queue(kind: OutboxKind, chatId: Ulid, target: Ulid, recipients: List<String>, body: ByteArray, id: Ulid) {
        outbox.enqueue(outbox.newOperation(kind, chatId, target, recipients, body, operationId = id))
    }

    private fun at(stamp: Long): Instant = Instant.ofEpochMilli(HybridLogicalClock.physicalMillis(stamp))
}
