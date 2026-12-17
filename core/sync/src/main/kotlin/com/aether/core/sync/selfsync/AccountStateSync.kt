package com.aether.core.sync.selfsync

import com.aether.core.common.id.Ulid
import com.aether.core.database.DatabaseTransactionRunner
import com.aether.core.database.dao.ChatDao
import com.aether.core.database.dao.DraftDao
import com.aether.core.database.dao.FolderDao
import com.aether.core.database.dao.StarDao
import com.aether.core.database.entity.ChatEntity
import com.aether.core.database.entity.ChatFolderEntity
import com.aether.core.database.entity.DraftEntity
import com.aether.core.database.entity.StarredMessageEntity
import com.aether.core.database.model.OutboxKind
import com.aether.core.proto.WireIds
import com.aether.core.proto.WireIds.toByteString
import com.aether.core.proto.wire.SelfSync
import com.aether.core.proto.wire.content
import com.aether.core.sync.crdt.HybridLogicalClock
import com.aether.core.sync.outbox.OutboxProcessor
import java.time.Instant

/** One change to a chat's per-account state (Phase 166). */
sealed interface ChatStateChange {
    data class Pin(val pinnedAt: Instant?) : ChatStateChange

    data class Archive(val archived: Boolean) : ChatStateChange

    data class Mute(val until: Instant?, val notifyOnMentions: Boolean = false) : ChatStateChange

    data class MarkUnread(val markedUnread: Boolean) : ChatStateChange
}

/**
 * The single writer of account-private state that follows the user across linked devices (Phase 166): read
 * positions, pin/archive/mute/marked-unread, stars, delete-for-me, drafts and custom folders. Every write lands in
 * Room first (the UI observes it) and, in the same transaction, queues a `SelfSync` envelope with no recipients, which
 * the sealer fans out pairwise-encrypted to the user's other devices only. Each op carries the HLC minted for it, so
 * [SelfSyncApplier] on the other devices resolves concurrent edits last-writer-wins.
 */
@Suppress("LongParameterList")
class AccountStateSync(
    private val transaction: DatabaseTransactionRunner,
    private val hlc: HybridLogicalClock,
    private val outbox: OutboxProcessor,
    private val chats: ChatDao,
    private val refs: ChatRefs,
    private val drafts: DraftDao,
    private val stars: StarDao,
    private val folders: FolderDao,
) {
    /** Applies [change] to [chatId] and mirrors the chat's resulting state; false if the chat does not exist. */
    suspend fun updateChat(chatId: Ulid, change: ChatStateChange): Boolean {
        val id = hlc.nextOperationId()
        val stamp = HybridLogicalClock.of(id)
        val at = at(stamp)
        return transaction {
            val applied = when (change) {
                is ChatStateChange.Pin -> chats.setPinned(chatId, change.pinnedAt, at, stamp)
                is ChatStateChange.Archive -> chats.setArchived(chatId, change.archived, at, stamp)
                is ChatStateChange.Mute -> chats.setMuted(chatId, change.until, change.notifyOnMentions, at, stamp)
                is ChatStateChange.MarkUnread -> chats.setMarkedUnread(chatId, change.markedUnread, at, stamp)
            } > 0
            val chat = if (applied) chats.get(chatId) else null
            val ref = chat?.let { refs.refOf(it) }
            if (chat != null && ref != null) {
                queue(id, chatId, stamp) { chatState = chat.stateOf(ref) }
            }
            applied
        }
    }

    /** Marks [chatId] read up to [lastMessageId] here and on the user's other devices. */
    suspend fun markRead(chatId: Ulid, lastMessageId: Ulid?, at: Instant): Boolean {
        val id = hlc.nextOperationId()
        val stamp = HybridLogicalClock.of(id)
        return transaction {
            val applied = chats.markRead(chatId, lastMessageId, at, stamp) > 0
            val ref = if (applied && lastMessageId != null) chats.get(chatId)?.let { refs.refOf(it) } else null
            if (ref != null && lastMessageId != null) {
                queue(id, chatId, stamp) {
                    read = SelfSync.ReadUpTo.newBuilder()
                        .setChat(ref)
                        .setMessageId(lastMessageId.toByteString())
                        .setReadAt(at.toEpochMilli())
                        .build()
                }
            }
            applied
        }
    }

    /** Saves (or, when [text] is blank and there is no reply, clears) the draft of [chatId] on every device. */
    suspend fun saveDraft(chatId: Ulid, text: String, replyToMessageId: Ulid?, at: Instant) {
        val id = hlc.nextOperationId()
        val stamp = HybridLogicalClock.of(id)
        val clear = text.isBlank() && replyToMessageId == null
        transaction {
            val current = drafts.get(chatId)
            val unchanged = if (clear) current == null else current?.text == text && current.replyToMessageId == replyToMessageId
            if (unchanged) return@transaction
            if (clear) {
                drafts.delete(chatId)
            } else {
                drafts.upsert(DraftEntity(chatId, text, replyToMessageId, updatedAt = at, hlc = stamp))
            }
            val ref = chats.get(chatId)?.let { refs.refOf(it) } ?: return@transaction
            queue(id, chatId, stamp) {
                draft = SelfSync.Draft.newBuilder()
                    .setChat(ref)
                    .setText(if (clear) "" else text)
                    .apply { if (!clear) replyToMessageId?.let { replyTo = it.toByteString() } }
                    .build()
            }
        }
    }

    /** Stars or unstars [ids] on every device. */
    suspend fun setStarred(ids: List<Ulid>, starred: Boolean, at: Instant) {
        if (ids.isEmpty()) return
        val id = hlc.nextOperationId()
        val stamp = HybridLogicalClock.of(id)
        transaction {
            ids.forEach { message -> if (starred) stars.star(StarredMessageEntity(message, at, stamp)) else stars.unstar(message) }
            queue(id, null, stamp) {
                star = SelfSync.Star.newBuilder().setMessageIds(WireIds.packIds(ids)).setStarred(starred).build()
            }
        }
    }

    /**
     * Queues the delete-for-me of [ids] for the user's other devices. Call it inside the transaction that deletes them
     * locally, so the local purge and the sync land together.
     */
    suspend fun queueDeleteForMe(ids: List<Ulid>) {
        if (ids.isEmpty()) return
        val id = hlc.nextOperationId()
        queue(id, null, HybridLogicalClock.of(id)) {
            deleteForMe = SelfSync.DeleteForMe.newBuilder().setMessageIds(WireIds.packIds(ids)).build()
        }
    }

    /** Creates or updates a custom folder; it is stamped with a fresh HLC and mirrored. */
    suspend fun saveFolder(folder: ChatFolderEntity) {
        require(!folder.isSystem) { "system folders stay on this device" }
        val id = hlc.nextOperationId()
        val stamp = HybridLogicalClock.of(id)
        val stamped = folder.copy(hlc = stamp)
        transaction {
            folders.upsert(stamped)
            queue(id, null, stamp) { this.folder = stamped.toWire(deleted = false) }
        }
    }

    /** Deletes a custom folder on every device; false for system folders and unknown ids. */
    suspend fun deleteFolder(folderId: Ulid): Boolean {
        val id = hlc.nextOperationId()
        val stamp = HybridLogicalClock.of(id)
        return transaction {
            val existing = folders.get(folderId)?.takeIf { !it.isSystem } ?: return@transaction false
            folders.delete(folderId)
            queue(id, null, stamp) { folder = existing.copy(hlc = stamp).toWire(deleted = true) }
            true
        }
    }

    private suspend fun queue(id: Ulid, chatId: Ulid?, stamp: Long, op: SelfSync.Builder.() -> Unit) {
        val body = content { selfSync = SelfSync.newBuilder().setHlc(stamp).apply(op).build() }
        val row = outbox.newOperation(
            kind = OutboxKind.SELF_SYNC,
            chatId = chatId,
            targetMessageId = null,
            recipients = emptyList(),
            content = body.toByteArray(),
            operationId = id,
        )
        outbox.enqueue(row)
    }

    private fun ChatEntity.stateOf(ref: SelfSync.ChatRef): SelfSync.ChatState = SelfSync.ChatState.newBuilder()
        .setChat(ref)
        .setPinnedAt(pinnedAt?.toEpochMilli() ?: 0)
        .setArchived(isArchived)
        .setMutedUntil(mutedUntil?.toEpochMilli() ?: 0)
        .setNotifyOnMentions(muteMentionsOverride)
        .setMarkedUnread(isMarkedUnread)
        .build()

    private fun ChatFolderEntity.toWire(deleted: Boolean): SelfSync.Folder = SelfSync.Folder.newBuilder()
        .setFolderId(id.toByteString())
        .setName(name)
        .setEmoji(emoji.orEmpty())
        .setPosition(position)
        .setIncludeRules(includeRules)
        .setExcludeRules(excludeRules)
        .setDeleted(deleted)
        .build()

    private fun at(stamp: Long): Instant = Instant.ofEpochMilli(HybridLogicalClock.physicalMillis(stamp))
}
