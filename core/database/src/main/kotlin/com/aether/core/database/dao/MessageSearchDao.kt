package com.aether.core.database.dao

import androidx.room.Dao
import androidx.room.Query
import androidx.room.RawQuery
import androidx.sqlite.db.SupportSQLiteQuery
import com.aether.core.common.id.Ulid
import com.aether.core.database.entity.MessageEntity
import com.aether.core.database.model.MessageType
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

    /**
     * Global search browse mode (Phase 088): the newest messages of [types] (all types when [anyType]) outside the
     * Vault, optionally only unread incoming ones. The body stands in for a snippet.
     */
    @Query(
        """
        SELECT m.id AS message_id, m.chat_id AS chat_id, m.local_id AS local_id, m.sender_user_id AS sender_user_id,
               m.type AS type, m.timestamp AS timestamp, COALESCE(m.body, '') AS snippet, COALESCE(m.body, '') AS highlighted
        FROM messages m JOIN chats c ON c.id = m.chat_id
        WHERE c.is_locked = 0 AND m.is_revoked = 0 AND m.is_view_once = 0 AND m.scheduled_at IS NULL
          AND (:anyType OR m.type IN (:types))
          AND (:chatId IS NULL OR m.chat_id = :chatId)
          AND (NOT :unreadOnly OR (m.is_outgoing = 0 AND c.unread_count > 0 AND (c.last_read_at IS NULL OR m.timestamp > c.last_read_at)))
        ORDER BY m.timestamp DESC, m.local_id DESC
        LIMIT :limit
        """,
    )
    suspend fun browse(types: List<MessageType>, anyType: Boolean, unreadOnly: Boolean, chatId: Ulid?, limit: Int): List<MessageSearchHit>

    /** Messages carrying a link preview whose URL, title or site matches [pattern] (a `LIKE` pattern; null = all). */
    @Query(
        """
        SELECT m.id AS message_id, m.chat_id AS chat_id, m.local_id AS local_id, m.sender_user_id AS sender_user_id,
               m.type AS type, m.timestamp AS timestamp, COALESCE(lp.title, lp.url) AS snippet, lp.url AS highlighted
        FROM link_previews lp JOIN messages m ON m.id = lp.message_id JOIN chats c ON c.id = m.chat_id
        WHERE c.is_locked = 0 AND m.is_revoked = 0 AND m.is_view_once = 0
          AND (:chatId IS NULL OR m.chat_id = :chatId)
          AND (:pattern IS NULL OR lp.url LIKE :pattern ESCAPE '\' OR lp.title LIKE :pattern ESCAPE '\'
               OR lp.site_name LIKE :pattern ESCAPE '\')
        ORDER BY m.timestamp DESC
        LIMIT :limit
        """,
    )
    suspend fun searchLinks(pattern: String?, chatId: Ulid?, limit: Int): List<MessageSearchHit>

    /** Document messages whose attachment file name matches [pattern] (null = all documents). */
    @Query(
        """
        SELECT m.id AS message_id, m.chat_id AS chat_id, m.local_id AS local_id, m.sender_user_id AS sender_user_id,
               m.type AS type, m.timestamp AS timestamp, a.file_name AS snippet, a.file_name AS highlighted
        FROM attachments a JOIN messages m ON m.id = a.message_id JOIN chats c ON c.id = m.chat_id
        WHERE c.is_locked = 0 AND m.is_revoked = 0 AND m.is_view_once = 0 AND a.kind = 6 AND a.file_name IS NOT NULL
          AND (:chatId IS NULL OR m.chat_id = :chatId)
          AND (:pattern IS NULL OR a.file_name LIKE :pattern ESCAPE '\')
        GROUP BY m.id
        ORDER BY m.timestamp DESC
        LIMIT :limit
        """,
    )
    suspend fun searchDocuments(pattern: String?, chatId: Ulid?, limit: Int): List<MessageSearchHit>

    /** Which of [ids] are unread incoming messages. */
    @Query(
        """
        SELECT m.id FROM messages m JOIN chats c ON c.id = m.chat_id
        WHERE m.id IN (:ids) AND m.is_outgoing = 0 AND c.unread_count > 0
          AND (c.last_read_at IS NULL OR m.timestamp > c.last_read_at)
        """,
    )
    suspend fun unreadAmong(ids: List<Ulid>): List<Ulid>

    /** Which of [ids] contain a link (a stored preview or a URL in the text). */
    @Query(
        """
        SELECT m.id FROM messages m LEFT JOIN link_previews lp ON lp.message_id = m.id
        WHERE m.id IN (:ids) AND (lp.message_id IS NOT NULL OR m.body LIKE '%http://%' OR m.body LIKE '%https://%'
              OR m.body LIKE '%www.%')
        """,
    )
    suspend fun withLinksAmong(ids: List<Ulid>): List<Ulid>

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
            ORDER BY messages_fts.rowid DESC
            LIMIT :limit
        """
    }
}
