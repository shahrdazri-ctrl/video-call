package com.aether.core.sync.history

import com.aether.core.common.id.Ulid
import com.aether.core.database.DatabaseTransactionRunner
import com.aether.core.database.dao.ChatDao
import com.aether.core.database.dao.MessageDao
import com.aether.core.database.dao.UserDao
import com.aether.core.database.entity.MessageEntity
import java.time.Duration
import java.time.Instant

/** Reads and writes the transferable slice of the encrypted database (Phase 165). */
internal class HistoryStore(
    private val chats: ChatDao,
    private val messages: MessageDao,
    private val users: UserDao,
    private val transaction: DatabaseTransactionRunner,
) {
    /** Batch 0 holds the chats and every user they reference; the following batches hold messages, oldest first. */
    suspend fun export(now: Instant, window: Duration = WINDOW, batchSize: Int = BATCH): List<HistoryBatch> {
        val chatRows = chats.transferable()
        val since = now.minus(window)
        val messageBatches = mutableListOf<List<MessageEntity>>()
        var after = 0L
        while (true) {
            val page = messages.transferable(since, after, batchSize)
            if (page.isEmpty()) break
            messageBatches += page
            after = page.last().localId
        }
        val userIds = (chatRows.mapNotNull { it.peerUserId } + messageBatches.flatten().mapNotNull { it.senderUserId }).distinct()
        val head = HistoryBatch(
            users = users.getAll(userIds).filterNot { it.isSelf }.map(HistoryUser::of),
            chats = chatRows.map(HistoryChat::of),
        )
        return listOf(head) + messageBatches.map { page -> HistoryBatch(messages = page.map(HistoryMessage::of)) }
    }

    /** Merges one batch: rows this device already has win; returns the number of new messages. */
    suspend fun import(batch: HistoryBatch, now: Instant): Int = transaction {
        batch.users.forEach { if (users.get(it.id) == null) users.upsert(it.toEntity(now)) }
        batch.chats.forEach { if (chats.get(Ulid.parse(it.id)) == null) chats.upsert(it.toEntity()) }
        val entities = batch.messages.map(HistoryMessage::toEntity)
        val inserted = messages.insertAll(entities).count { it != -1L }
        entities.groupBy { it.chatId }.forEach { (chat, rows) ->
            val latest = rows.maxBy { it.timestamp }
            messages.updateChatSummary(chat, latest.id, latest.timestamp)
        }
        inserted
    }

    companion object {
        val WINDOW: Duration = Duration.ofDays(90)
        const val BATCH = 500
    }
}
