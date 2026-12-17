package com.aether.core.database.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import com.aether.core.common.id.Ulid
import com.aether.core.database.entity.ReadReceiptEntity
import java.time.Instant
import kotlinx.coroutines.flow.Flow

/** Per-recipient receipts. Timestamps only ever move from null to a value (first receipt wins). */
@Dao
abstract class ReadReceiptDao {
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    protected abstract suspend fun insertIgnoring(receipt: ReadReceiptEntity): Long

    @Query(
        """
        UPDATE read_receipts SET
            delivered_at = COALESCE(delivered_at, :deliveredAt),
            read_at = COALESCE(read_at, :readAt),
            played_at = COALESCE(played_at, :playedAt)
        WHERE message_id = :messageId AND user_id = :userId
        """,
    )
    protected abstract suspend fun merge(messageId: Ulid, userId: String, deliveredAt: Instant?, readAt: Instant?, playedAt: Instant?)

    @Transaction
    open suspend fun record(messageId: Ulid, userId: String, deliveredAt: Instant?, readAt: Instant?, playedAt: Instant?) {
        // A read (or played) receipt implies delivery.
        val delivered = deliveredAt ?: readAt ?: playedAt
        val read = readAt ?: playedAt
        if (insertIgnoring(ReadReceiptEntity(messageId, userId, delivered, read, playedAt)) == -1L) {
            merge(messageId, userId, delivered, read, playedAt)
        }
    }

    /** Batched receipts (2G receipt batching delivers many at once). */
    @Transaction
    open suspend fun recordAll(receipts: List<ReadReceiptEntity>) {
        receipts.forEach { record(it.messageId, it.userId, it.deliveredAt, it.readAt, it.playedAt) }
    }

    @Query("SELECT * FROM read_receipts WHERE message_id = :messageId ORDER BY read_at IS NULL, read_at, delivered_at")
    abstract fun observeForMessage(messageId: Ulid): Flow<List<ReadReceiptEntity>>

    @Query("SELECT COUNT(*) FROM read_receipts WHERE message_id = :messageId AND read_at IS NOT NULL")
    abstract suspend fun readCount(messageId: Ulid): Int
}
