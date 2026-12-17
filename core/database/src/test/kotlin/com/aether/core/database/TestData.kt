package com.aether.core.database

import com.aether.core.common.id.Ulid
import com.aether.core.common.id.UlidGenerator
import com.aether.core.common.time.FakeClock
import com.aether.core.database.entity.AttachmentEntity
import com.aether.core.database.entity.ChatEntity
import com.aether.core.database.entity.MessageEntity
import com.aether.core.database.entity.OutboxEntity
import com.aether.core.database.entity.UserEntity
import com.aether.core.database.model.AttachmentKind
import com.aether.core.database.model.ChatType
import com.aether.core.database.model.MessageStatus
import com.aether.core.database.model.MessageType
import com.aether.core.database.model.OutboxKind
import com.aether.core.database.model.OutboxPriority
import com.aether.core.database.model.TransferState
import com.aether.core.database.model.toImmutableBytes
import java.time.Instant

/** Deterministic entity builders shared by the JVM tests. */
class TestData(val clock: FakeClock = FakeClock()) {
    private val ulids = UlidGenerator(clock)

    fun ulid(): Ulid = ulids.next()

    fun now(): Instant = Instant.ofEpochMilli(clock.nowMillis())

    fun user(id: String, name: String = id, isContact: Boolean = true) =
        UserEntity(id = id, displayName = name, isContact = isContact, createdAt = now(), updatedAt = now())

    fun chat(type: ChatType = ChatType.DIRECT, peer: String? = null, id: Ulid = ulid()) =
        ChatEntity(id = id, type = type, peerUserId = peer, createdAt = now(), updatedAt = now())

    fun message(
        chatId: Ulid,
        body: String?,
        timestamp: Instant = now(),
        sender: String? = "alice",
        outgoing: Boolean = false,
        type: MessageType = MessageType.TEXT,
        id: Ulid = ulid(),
    ) = MessageEntity(
        id = id,
        chatId = chatId,
        senderUserId = sender,
        isOutgoing = outgoing,
        type = type,
        body = body,
        status = if (outgoing) MessageStatus.SENT else MessageStatus.RECEIVED,
        timestamp = timestamp,
    )

    fun attachment(messageId: Ulid, position: Int = 0, sizeBytes: Long = 200_000, localPath: String? = null) = AttachmentEntity(
        id = ulid(),
        messageId = messageId,
        position = position,
        kind = AttachmentKind.IMAGE,
        mimeType = "image/webp",
        sizeBytes = sizeBytes,
        thumbHash = ByteArray(25) { it.toByte() }.toImmutableBytes(),
        localPath = localPath,
        transferState = TransferState.DOWNLOADED,
        createdAt = now(),
        updatedAt = now(),
    )

    fun outbox(
        chatId: Ulid?,
        priority: OutboxPriority = OutboxPriority.P1_TEXT_MESSAGES,
        kind: OutboxKind = OutboxKind.MESSAGE,
        target: Ulid? = null,
        id: Ulid = ulid(),
    ) = OutboxEntity(
        id = id,
        kind = kind,
        priority = priority,
        chatId = chatId,
        targetMessageId = target,
        payload = byteArrayOf(1, 2, 3).toImmutableBytes(),
        idempotencyKey = "idem-$id",
        nextAttemptAt = now(),
        createdAt = now(),
        updatedAt = now(),
    )
}
