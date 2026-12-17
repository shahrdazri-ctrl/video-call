package com.aether.core.database.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.ForeignKey
import com.aether.core.common.id.Ulid
import java.time.Instant

/** An emoji reaction by one user on one message. A user may add several distinct emojis to the same message. */
@Entity(
    tableName = "reactions",
    primaryKeys = ["message_id", "reactor_user_id", "emoji"],
    foreignKeys = [
        ForeignKey(
            entity = MessageEntity::class,
            parentColumns = ["id"],
            childColumns = ["message_id"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
)
data class ReactionEntity(
    @ColumnInfo(name = "message_id") val messageId: Ulid,
    @ColumnInfo(name = "reactor_user_id") val reactorUserId: String,
    @ColumnInfo(name = "emoji") val emoji: String,
    @ColumnInfo(name = "reacted_at") val reactedAt: Instant,
    /** `true` while our own reaction is still in the outbox (rendered with a pending shimmer). */
    @ColumnInfo(name = "is_pending") val isPending: Boolean = false,
    @ColumnInfo(name = "hlc") val hlc: Long = 0,
)
