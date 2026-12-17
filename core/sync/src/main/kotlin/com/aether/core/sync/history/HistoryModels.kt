package com.aether.core.sync.history

import com.aether.core.common.id.Ulid
import com.aether.core.database.entity.ChatEntity
import com.aether.core.database.entity.MessageEntity
import com.aether.core.database.entity.UserEntity
import com.aether.core.database.model.ChatType
import com.aether.core.database.model.MessageStatus
import com.aether.core.database.model.MessageType
import java.time.Instant
import kotlinx.serialization.Serializable

/** Phase 165 wire model: one decrypted, decompressed chunk of history. Times are epoch millis. */
@Serializable
internal class HistoryBatch(
    val users: List<HistoryUser> = emptyList(),
    val chats: List<HistoryChat> = emptyList(),
    val messages: List<HistoryMessage> = emptyList(),
)

/** Where and how much: sealed like a chunk, at index [HistoryCodec.MANIFEST]. */
@Serializable
internal class HistoryManifest(val chunks: Int, val lanEndpoints: List<String>, val createdAtMillis: Long)

@Serializable
internal class HistoryUser(
    val id: String,
    val displayName: String,
    val username: String? = null,
    val about: String? = null,
    val isContact: Boolean = false,
    val createdAt: Long,
) {
    fun toEntity(now: Instant) = UserEntity(
        id = id,
        displayName = displayName,
        username = username,
        about = about,
        isContact = isContact,
        createdAt = Instant.ofEpochMilli(createdAt),
        updatedAt = now,
    )

    companion object {
        fun of(u: UserEntity) = HistoryUser(u.id, u.displayName, u.username, u.about, u.isContact, u.createdAt.toEpochMilli())
    }
}

@Serializable
internal class HistoryChat(
    val id: String,
    val type: String,
    val peerUserId: String? = null,
    val title: String? = null,
    val pinnedAt: Long? = null,
    val isArchived: Boolean = false,
    val mutedUntil: Long? = null,
    val lastReadAt: Long? = null,
    val createdAt: Long,
    val updatedAt: Long,
    val hlc: Long = 0,
) {
    fun toEntity() = ChatEntity(
        id = Ulid.parse(id),
        type = ChatType.valueOf(type),
        peerUserId = peerUserId,
        title = title,
        pinnedAt = pinnedAt?.let(Instant::ofEpochMilli),
        isArchived = isArchived,
        mutedUntil = mutedUntil?.let(Instant::ofEpochMilli),
        lastReadAt = lastReadAt?.let(Instant::ofEpochMilli),
        createdAt = Instant.ofEpochMilli(createdAt),
        updatedAt = Instant.ofEpochMilli(updatedAt),
        hlc = hlc,
    )

    companion object {
        fun of(c: ChatEntity) = HistoryChat(
            c.id.toString(),
            c.type.name,
            c.peerUserId,
            c.title,
            c.pinnedAt?.toEpochMilli(),
            c.isArchived,
            c.mutedUntil?.toEpochMilli(),
            c.lastReadAt?.toEpochMilli(),
            c.createdAt.toEpochMilli(),
            c.updatedAt.toEpochMilli(),
            c.hlc,
        )
    }
}

@Serializable
internal class HistoryMessage(
    val id: String,
    val chatId: String,
    val senderUserId: String? = null,
    val senderDeviceId: Int? = null,
    val isOutgoing: Boolean,
    val type: String,
    val body: String? = null,
    val status: String,
    val timestamp: Long,
    val serverTimestamp: Long? = null,
    val replyToMessageId: String? = null,
    val editedAt: Long? = null,
    val editVersion: Int = 0,
    val hlc: Long = 0,
) {
    fun toEntity() = MessageEntity(
        id = Ulid.parse(id),
        chatId = Ulid.parse(chatId),
        senderUserId = senderUserId,
        senderDeviceId = senderDeviceId,
        isOutgoing = isOutgoing,
        type = MessageType.valueOf(type),
        body = body,
        status = MessageStatus.valueOf(status),
        timestamp = Instant.ofEpochMilli(timestamp),
        serverTimestamp = serverTimestamp?.let(Instant::ofEpochMilli),
        replyToMessageId = replyToMessageId?.let(Ulid::parse),
        editedAt = editedAt?.let(Instant::ofEpochMilli),
        editVersion = editVersion,
        hlc = hlc,
    )

    companion object {
        fun of(m: MessageEntity) = HistoryMessage(
            m.id.toString(),
            m.chatId.toString(),
            m.senderUserId,
            m.senderDeviceId,
            m.isOutgoing,
            m.type.name,
            m.body,
            m.status.name,
            m.timestamp.toEpochMilli(),
            m.serverTimestamp?.toEpochMilli(),
            m.replyToMessageId?.toString(),
            m.editedAt?.toEpochMilli(),
            m.editVersion,
            m.hlc,
        )
    }
}
