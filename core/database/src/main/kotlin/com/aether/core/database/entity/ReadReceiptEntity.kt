package com.aether.core.database.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import com.aether.core.common.id.Ulid
import java.time.Instant

/** Per-recipient delivery/read/played timestamps for an outgoing message (group "Message info" sheet). */
@Entity(
    tableName = "read_receipts",
    primaryKeys = ["message_id", "user_id"],
    foreignKeys = [
        ForeignKey(
            entity = MessageEntity::class,
            parentColumns = ["id"],
            childColumns = ["message_id"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [Index(value = ["user_id"])],
)
data class ReadReceiptEntity(
    @ColumnInfo(name = "message_id") val messageId: Ulid,
    @ColumnInfo(name = "user_id") val userId: String,
    @ColumnInfo(name = "delivered_at") val deliveredAt: Instant? = null,
    @ColumnInfo(name = "read_at") val readAt: Instant? = null,
    @ColumnInfo(name = "played_at") val playedAt: Instant? = null,
)
