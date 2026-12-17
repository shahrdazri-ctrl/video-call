package com.aether.core.database.dao

import androidx.room.Dao
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Upsert
import com.aether.core.common.id.Ulid
import com.aether.core.database.entity.ReactionEntity
import com.aether.core.database.entity.ReactionTombstoneEntity
import com.aether.core.database.relation.ReactionSummary
import kotlinx.coroutines.flow.Flow

@Dao
abstract class ReactionDao {
    @Upsert
    abstract suspend fun upsert(reaction: ReactionEntity)

    @Query("SELECT * FROM reactions WHERE message_id = :messageId ORDER BY reacted_at ASC")
    abstract fun observeForMessage(messageId: Ulid): Flow<List<ReactionEntity>>

    /** Pill clusters under a bubble: count per emoji, most popular first, flagging the local user's own. */
    @Query(
        """
        SELECT emoji, COUNT(*) AS count, MAX(reactor_user_id = :selfUserId) AS includes_self
        FROM reactions WHERE message_id = :messageId
        GROUP BY emoji ORDER BY count DESC, MIN(reacted_at) ASC
        """,
    )
    abstract fun observeSummary(messageId: Ulid, selfUserId: String): Flow<List<ReactionSummary>>

    @Query("SELECT * FROM reactions WHERE message_id = :messageId AND reactor_user_id = :userId")
    abstract suspend fun reactionsOf(messageId: Ulid, userId: String): List<ReactionEntity>

    @Query("DELETE FROM reactions WHERE message_id = :messageId AND reactor_user_id = :userId AND emoji = :emoji AND hlc <= :hlc")
    protected abstract suspend fun deleteEmoji(messageId: Ulid, userId: String, emoji: String, hlc: Long): Int

    @Query("SELECT * FROM reaction_tombstones WHERE message_id = :messageId AND reactor_user_id = :userId")
    abstract suspend fun tombstoneOf(messageId: Ulid, userId: String): ReactionTombstoneEntity?

    @Upsert
    protected abstract suspend fun upsertTombstone(tombstone: ReactionTombstoneEntity)

    /**
     * Removes [userId]'s [emoji] reaction as of [hlc] (gap G6). The removal is recorded as a tombstone on the user's
     * reaction register so that an add with an older HLC delivered afterwards is ignored. Returns the number of
     * reaction rows deleted (0 when the removal is stale or the reaction was never seen; the tombstone is still kept).
     */
    @Transaction
    open suspend fun remove(messageId: Ulid, userId: String, emoji: String, hlc: Long): Int {
        if (reactionsOf(messageId, userId).any { it.hlc > hlc }) return 0
        val deleted = deleteEmoji(messageId, userId, emoji, hlc)
        val current = tombstoneOf(messageId, userId)
        if (current == null || current.hlc < hlc) upsertTombstone(ReactionTombstoneEntity(messageId, userId, hlc))
        return deleted
    }

    @Query("DELETE FROM reactions WHERE message_id = :messageId AND reactor_user_id = :userId AND hlc <= :hlc")
    protected abstract suspend fun removeAllOf(messageId: Ulid, userId: String, hlc: Long): Int

    @Query("UPDATE reactions SET is_pending = 0 WHERE message_id = :messageId AND reactor_user_id = :userId AND emoji = :emoji")
    abstract suspend fun markSent(messageId: Ulid, userId: String, emoji: String): Int

    /**
     * Applies a reaction last-writer-wins: ignored when the user already has a newer reaction state on this message.
     * With [exclusive] (one reaction per user, the default UX) the user's other emojis are replaced. A newer removal
     * tombstone ([remove]) also wins over the add.
     */
    @Transaction
    open suspend fun react(reaction: ReactionEntity, exclusive: Boolean): Boolean {
        val existing = reactionsOf(reaction.messageId, reaction.reactorUserId)
        if (existing.any { it.hlc > reaction.hlc }) return false
        val tombstone = tombstoneOf(reaction.messageId, reaction.reactorUserId)
        if (tombstone != null && tombstone.hlc >= reaction.hlc) return false
        if (exclusive) removeAllOf(reaction.messageId, reaction.reactorUserId, reaction.hlc)
        upsert(reaction)
        return true
    }
}
