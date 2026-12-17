package com.aether.core.database.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey
import com.aether.core.common.id.Ulid
import com.aether.core.database.model.ImmutableBytes
import com.aether.core.database.model.OutboxKind
import com.aether.core.database.model.OutboxPriority
import com.aether.core.database.model.OutboxState
import java.time.Instant

/**
 * Durable outgoing operation (Phase 068). Every send, reaction, edit, revoke, vote and receipt is written here
 * in the same transaction as its local effect, before any network I/O.
 *
 * [id] is a monotonic ULID, so `ORDER BY priority, id` yields lane-then-FIFO order; [idempotencyKey] lets the
 * server deduplicate retries for exactly-once processing. [payload] is the serialized (pre-encryption)
 * protobuf operation.
 */
@Entity(
    tableName = "outbox",
    foreignKeys = [
        ForeignKey(
            entity = ChatEntity::class,
            parentColumns = ["id"],
            childColumns = ["chat_id"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [
        Index(value = ["idempotency_key"], unique = true),
        Index(value = ["state", "priority", "next_attempt_at", "id"]),
        Index(value = ["chat_id"]),
        Index(value = ["target_message_id"]),
    ],
)
data class OutboxEntity(
    @PrimaryKey @ColumnInfo(name = "id") val id: Ulid,
    @ColumnInfo(name = "kind") val kind: OutboxKind,
    @ColumnInfo(name = "priority") val priority: OutboxPriority,
    @ColumnInfo(name = "state") val state: OutboxState = OutboxState.PENDING,
    @ColumnInfo(name = "chat_id") val chatId: Ulid? = null,
    @ColumnInfo(name = "target_message_id") val targetMessageId: Ulid? = null,
    @ColumnInfo(name = "payload") val payload: ImmutableBytes,
    @ColumnInfo(name = "idempotency_key") val idempotencyKey: String,
    @ColumnInfo(name = "attempts") val attempts: Int = 0,
    /** Earliest time the processor may (re)try; also implements scheduled sends. */
    @ColumnInfo(name = "next_attempt_at") val nextAttemptAt: Instant,
    /** Machine-readable failure code only — never message content (law 5). */
    @ColumnInfo(name = "last_error_code") val lastErrorCode: String? = null,
    @ColumnInfo(name = "created_at") val createdAt: Instant,
    @ColumnInfo(name = "updated_at") val updatedAt: Instant,
)
