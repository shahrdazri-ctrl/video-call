package com.aether.core.database.dao

import androidx.room.Dao
import androidx.room.Query
import androidx.room.RawQuery
import androidx.sqlite.db.SupportSQLiteQuery
import com.aether.core.common.id.Ulid
import com.aether.core.database.entity.MessageEntity
import com.aether.core.database.search.MessageSearchHit
import kotlinx.coroutines.flow.Flow

/**
 * Low-level full-text queries. Use [com.aether.core.database.search.MessageSearchEngine], which sanitizes input
 * and picks FTS5 or the FTS4 fallback.
 */
@Dao
interface MessageSearchDao {
    @Query(FTS4_SEARCH)
    suspend fun searchFts4(
        match: String,
        chatId: Ulid?,
        limit: Int,
        start: String,
        end: String,
        ellipsis: String,
        tokens: Int,
    ): List<MessageSearchHit>

    @Query(FTS4_SEARCH)
    fun observeFts4(
        match: String,
        chatId: Ulid?,
        limit: Int,
        start: String,
        end: String,
        ellipsis: String,
        tokens: Int,
    ): Flow<List<MessageSearchHit>>

    /** FTS5 queries are not part of Room's schema, so they are built at runtime and run as raw queries. */
    @RawQuery
    suspend fun searchRaw(query: SupportSQLiteQuery): List<MessageSearchHit>

    @RawQuery(observedEntities = [MessageEntity::class])
    fun observeRaw(query: SupportSQLiteQuery): Flow<List<MessageSearchHit>>

    @Query("SELECT COUNT(*) FROM sqlite_master WHERE type = 'table' AND name = 'messages_fts5'")
    suspend fun fts5TableCount(): Int

    @Query("INSERT INTO messages_fts(messages_fts) VALUES ('rebuild')")
    suspend fun rebuildFts4()

    @Query("INSERT INTO messages_fts(messages_fts) VALUES ('optimize')")
    suspend fun optimizeFts4()

    private companion object {
        const val FTS4_SEARCH = """
            SELECT m.id AS message_id, m.chat_id AS chat_id, m.local_id AS local_id, m.sender_user_id AS sender_user_id,
                   m.type AS type, m.timestamp AS timestamp,
                   snippet(messages_fts, :start, :end, :ellipsis, -1, :tokens) AS snippet,
                   snippet(messages_fts, :start, :end, :ellipsis, -1, 64) AS highlighted
            FROM messages_fts
            JOIN messages m ON m.local_id = messages_fts.rowid
            WHERE messages_fts MATCH :match
              AND (:chatId IS NULL OR m.chat_id = :chatId)
              AND m.is_revoked = 0 AND m.is_view_once = 0
            ORDER BY m.timestamp DESC, m.local_id DESC
            LIMIT :limit
        """
    }
}
