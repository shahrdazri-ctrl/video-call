package com.aether.core.database.converter

import androidx.room.TypeConverter
import com.aether.core.database.model.AttachmentKind
import com.aether.core.database.model.ChatType
import com.aether.core.database.model.DevicePlatform
import com.aether.core.database.model.MessageStatus
import com.aether.core.database.model.MessageType
import com.aether.core.database.model.OutboxKind
import com.aether.core.database.model.OutboxPriority
import com.aether.core.database.model.OutboxState
import com.aether.core.database.model.TransferState

/** Enum ⇄ stable integer code converters for the messaging core tables. */
object EnumConverters {
    private val chatType = EnumCodec(ChatType.entries, ChatType.UNKNOWN)
    private val messageType = EnumCodec(MessageType.entries, MessageType.UNKNOWN)
    private val messageStatus = EnumCodec(MessageStatus.entries, MessageStatus.UNKNOWN)
    private val attachmentKind = EnumCodec(AttachmentKind.entries, AttachmentKind.UNKNOWN)
    private val transferState = EnumCodec(TransferState.entries, TransferState.UNKNOWN)
    private val outboxKind = EnumCodec(OutboxKind.entries, OutboxKind.UNKNOWN)
    private val outboxPriority = EnumCodec(OutboxPriority.entries, OutboxPriority.P3_MEDIA_AND_BACKUP)
    private val outboxState = EnumCodec(OutboxState.entries, OutboxState.UNKNOWN)
    private val devicePlatform = EnumCodec(DevicePlatform.entries, DevicePlatform.UNKNOWN)

    @TypeConverter @JvmStatic fun fromChatType(v: ChatType): Int = v.code

    @TypeConverter @JvmStatic fun toChatType(v: Int): ChatType = chatType.decode(v)

    @TypeConverter @JvmStatic fun fromMessageType(v: MessageType): Int = v.code

    @TypeConverter @JvmStatic fun toMessageType(v: Int): MessageType = messageType.decode(v)

    @TypeConverter @JvmStatic fun fromMessageStatus(v: MessageStatus): Int = v.code

    @TypeConverter @JvmStatic fun toMessageStatus(v: Int): MessageStatus = messageStatus.decode(v)

    @TypeConverter @JvmStatic fun fromAttachmentKind(v: AttachmentKind): Int = v.code

    @TypeConverter @JvmStatic fun toAttachmentKind(v: Int): AttachmentKind = attachmentKind.decode(v)

    @TypeConverter @JvmStatic fun fromTransferState(v: TransferState): Int = v.code

    @TypeConverter @JvmStatic fun toTransferState(v: Int): TransferState = transferState.decode(v)

    @TypeConverter @JvmStatic fun fromOutboxKind(v: OutboxKind): Int = v.code

    @TypeConverter @JvmStatic fun toOutboxKind(v: Int): OutboxKind = outboxKind.decode(v)

    @TypeConverter @JvmStatic fun fromOutboxPriority(v: OutboxPriority): Int = v.code

    @TypeConverter @JvmStatic fun toOutboxPriority(v: Int): OutboxPriority = outboxPriority.decode(v)

    @TypeConverter @JvmStatic fun fromOutboxState(v: OutboxState): Int = v.code

    @TypeConverter @JvmStatic fun toOutboxState(v: Int): OutboxState = outboxState.decode(v)

    @TypeConverter @JvmStatic fun fromDevicePlatform(v: DevicePlatform): Int = v.code

    @TypeConverter @JvmStatic fun toDevicePlatform(v: Int): DevicePlatform = devicePlatform.decode(v)
}
