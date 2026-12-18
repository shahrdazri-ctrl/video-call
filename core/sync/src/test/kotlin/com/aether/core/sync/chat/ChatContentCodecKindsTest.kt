package com.aether.core.sync.chat

import com.aether.core.common.id.Ulid
import com.aether.core.database.entity.AttachmentEntity
import com.aether.core.database.entity.MentionEntity
import com.aether.core.database.entity.MessageEntity
import com.aether.core.database.model.AttachmentKind
import com.aether.core.database.model.MessageStatus
import com.aether.core.database.model.MessageType
import com.aether.core.database.model.TransferState
import com.aether.core.proto.WireIds.toUlid
import com.aether.core.proto.wire.Content
import com.aether.core.proto.wire.MediaAttachment
import java.time.Instant
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class ChatContentCodecKindsTest {
    private val now = Instant.ofEpochMilli(1_700_000_000_000L)
    private val messageId = Ulid.parse("01HZZZZZZZZZZZZZZZZZZZZZZC")
    private val chatId = Ulid.parse("01HZZZZZZZZZZZZZZZZZZZZZZD")
    private val user = "01HZZZZZZZZZZZZZZZZZZZZZZB"

    private fun attachment(kind: AttachmentKind) = AttachmentEntity(
        id = Ulid.parse("01HZZZZZZZZZZZZZZZZZZZZZZE"),
        messageId = messageId,
        kind = kind,
        mimeType = "application/octet-stream",
        sizeBytes = 1,
        transferState = TransferState.PENDING_UPLOAD,
        createdAt = now,
        updatedAt = now,
    )

    @Test
    fun `every attachment kind maps to a wire kind`() {
        val expected = mapOf(
            AttachmentKind.IMAGE to MediaAttachment.Kind.IMAGE,
            AttachmentKind.VIDEO to MediaAttachment.Kind.VIDEO,
            AttachmentKind.VOICE_NOTE to MediaAttachment.Kind.VOICE_NOTE,
            AttachmentKind.VIDEO_CIRCLE to MediaAttachment.Kind.VIDEO_CIRCLE,
            AttachmentKind.AUDIO to MediaAttachment.Kind.AUDIO,
            AttachmentKind.STICKER to MediaAttachment.Kind.STICKER,
            AttachmentKind.GIF to MediaAttachment.Kind.GIF,
            AttachmentKind.DOCUMENT to MediaAttachment.Kind.FILE,
            AttachmentKind.UNKNOWN to MediaAttachment.Kind.FILE,
        )
        assertEquals(AttachmentKind.entries.toSet(), expected.keys)
        expected.forEach { (kind, wire) -> assertEquals(wire, ChatContentCodec.attachmentKind(kind), kind.name) }
    }

    @Test
    fun `message type follows the attachment set`() {
        assertEquals(MessageType.TEXT, ChatContentCodec.messageTypeFor(emptyList()))
        val mixed = listOf(attachment(AttachmentKind.IMAGE), attachment(AttachmentKind.VIDEO))
        assertEquals(MessageType.ALBUM, ChatContentCodec.messageTypeFor(mixed))
        val single = mapOf(
            AttachmentKind.IMAGE to MessageType.IMAGE,
            AttachmentKind.VIDEO to MessageType.VIDEO,
            AttachmentKind.VOICE_NOTE to MessageType.VOICE_NOTE,
            AttachmentKind.AUDIO to MessageType.VOICE_NOTE,
            AttachmentKind.VIDEO_CIRCLE to MessageType.VIDEO_CIRCLE,
            AttachmentKind.STICKER to MessageType.STICKER,
            AttachmentKind.GIF to MessageType.GIF,
            AttachmentKind.DOCUMENT to MessageType.DOCUMENT,
            AttachmentKind.UNKNOWN to MessageType.DOCUMENT,
        )
        single.forEach { (kind, type) -> assertEquals(type, ChatContentCodec.messageTypeFor(listOf(attachment(kind))), kind.name) }
    }

    @Test
    fun `mentions are sorted, everyone has no user and malformed ids are dropped`() {
        val message = MessageEntity(
            id = messageId,
            chatId = chatId,
            senderUserId = user,
            isOutgoing = true,
            type = MessageType.TEXT,
            body = "@everyone hi @bob",
            status = MessageStatus.QUEUED,
            timestamp = now,
            isSilent = true,
            forwardCount = 6,
        )
        val mentions = listOf(
            MentionEntity(messageId, user, 13, 4),
            MentionEntity(messageId, Mentions.EVERYONE, 0, 9),
            MentionEntity(messageId, "garbage", 5, 2),
        )
        val content = Content.parseFrom(ChatContentCodec.message(message, mentions = mentions))
        assertEquals(listOf(0, 13), content.mentionsList.map { it.start })
        assertTrue(content.mentionsList[0].userId.isEmpty)
        assertEquals(user, content.mentionsList[1].userId.toUlid().toString())
        assertEquals(4, content.mentionsList[1].length)
        val flags = content.flags
        assertTrue(flags and Content.Flag.SILENT_CONTENT_VALUE != 0)
        assertTrue(flags and Content.Flag.FORWARDED_VALUE != 0)
        assertTrue(flags and Content.Flag.FREQUENTLY_FORWARDED_VALUE != 0)
        assertEquals(0, flags and Content.Flag.VIEW_ONCE_VALUE)
    }
}
