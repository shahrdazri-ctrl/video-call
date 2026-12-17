package com.aether.core.database.search

import androidx.room.withTransaction
import androidx.sqlite.db.SimpleSQLiteQuery
import androidx.sqlite.db.SupportSQLiteQuery
import com.aether.core.database.AetherDatabase
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf

/**
 * Offline full-text message search (Phase 016/088).
 *
 * Uses the FTS5 index (`MATCH` + `snippet()` + `highlight()` + BM25) when the SQLite build provides it — always
 * the case for SQLCipher 4 — and transparently falls back to the Room-managed FTS4 index otherwise. Every query
 * token is a prefix term, so results update as the user types. Revoked and view-once messages never match.
 */
@Singleton
class MessageSearchEngine @Inject constructor(private val database: AetherDatabase) {
    private val dao = database.messageSearchDao()

    @Volatile
    private var engine: SearchEngineKind? = null

    /** Which index serves queries on this database (resolved once, after the schema callback ran). */
    suspend fun engine(): SearchEngineKind = engine ?: resolveEngine().also { engine = it }

    suspend fun search(query: MessageSearchQuery): List<MessageSearchHit> = when (engine()) {
        SearchEngineKind.FTS5 -> {
            val match = FtsMatchExpression.build(query.text, FtsMatchExpression.Dialect.FTS5) ?: return emptyList()
            dao.searchRaw(fts5Query(match, query))
        }
        SearchEngineKind.FTS4 -> {
            val match = FtsMatchExpression.build(query.text, FtsMatchExpression.Dialect.FTS4) ?: return emptyList()
            dao.searchFts4(
                match = match,
                chatId = query.chatId,
                limit = query.limit,
                start = SearchHighlight.START,
                end = SearchHighlight.END,
                ellipsis = SearchHighlight.ELLIPSIS,
                tokens = SearchHighlight.SNIPPET_TOKENS,
            )
        }
    }

    /** Live results that re-run whenever messages change (new arrivals, edits, revokes). */
    fun observe(query: MessageSearchQuery): Flow<List<MessageSearchHit>> = flow { emit(engine()) }.flatMapLatest { kind ->
        when (kind) {
            SearchEngineKind.FTS5 -> FtsMatchExpression.build(query.text, FtsMatchExpression.Dialect.FTS5)
                ?.let { dao.observeRaw(fts5Query(it, query)) }
                ?: flowOf(emptyList())
            SearchEngineKind.FTS4 -> FtsMatchExpression.build(query.text, FtsMatchExpression.Dialect.FTS4)
                ?.let {
                    dao.observeFts4(
                        match = it,
                        chatId = query.chatId,
                        limit = query.limit,
                        start = SearchHighlight.START,
                        end = SearchHighlight.END,
                        ellipsis = SearchHighlight.ELLIPSIS,
                        tokens = SearchHighlight.SNIPPET_TOKENS,
                    )
                }
                ?: flowOf(emptyList())
        }
    }

    /** Rebuilds both indexes from `messages` (after a backup restore or detected corruption). */
    suspend fun rebuild() = database.withTransaction {
        dao.rebuildFts4()
        if (engine() == SearchEngineKind.FTS5) MessageFts5Schema.repopulate(database.openHelper.writableDatabase)
    }

    /** Merges index segments; intended for an idle/charging maintenance worker. */
    suspend fun optimize() = database.withTransaction {
        dao.optimizeFts4()
        if (engine() == SearchEngineKind.FTS5) MessageFts5Schema.optimize(database.openHelper.writableDatabase)
    }

    /**
     * Verifies the FTS5 index against `messages` (maintenance worker); on mismatch it is rebuilt. Returns whether the
     * index was consistent. The FTS4 fallback is Room-managed and always rebuilt by [rebuild].
     */
    suspend fun verifyOrRepair(): Boolean = database.withTransaction {
        if (engine() != SearchEngineKind.FTS5) return@withTransaction true
        val sql = database.openHelper.writableDatabase
        MessageFts5Schema.verify(sql).also { consistent -> if (!consistent) MessageFts5Schema.repopulate(sql) }
    }

    private suspend fun resolveEngine(): SearchEngineKind =
        if (dao.fts5TableCount() > 0) SearchEngineKind.FTS5 else SearchEngineKind.FTS4

    internal companion object {
        fun fts5Query(match: String, query: MessageSearchQuery): SupportSQLiteQuery {
            val (sql, args) = fts5Statement(match, query)
            return SimpleSQLiteQuery(sql, args.toTypedArray())
        }

        /** The FTS5 search statement and its positional bind arguments (shared with the JDBC FTS5 tests). */
        fun fts5Statement(match: String, query: MessageSearchQuery): Pair<String, List<Any>> {
            val table = MessageFts5Schema.TABLE
            val args = mutableListOf<Any>(
                SearchHighlight.START,
                SearchHighlight.END,
                SearchHighlight.ELLIPSIS,
                SearchHighlight.SNIPPET_TOKENS,
                SearchHighlight.START,
                SearchHighlight.END,
                match,
            )
            val sql = StringBuilder(
                """
                SELECT m.id AS message_id, m.chat_id AS chat_id, m.local_id AS local_id, m.sender_user_id AS sender_user_id,
                       m.type AS type, m.timestamp AS timestamp,
                       snippet($table, 0, ?, ?, ?, ?) AS snippet,
                       highlight($table, 0, ?, ?) AS highlighted
                FROM $table
                JOIN messages m ON m.local_id = $table.rowid
                WHERE $table MATCH ? AND m.is_revoked = 0 AND m.is_view_once = 0
                """.trimIndent(),
            )
            query.chatId?.let {
                sql.append(" AND m.chat_id = ?")
                args += it.toString()
            }
            sql.append(
                when (query.order) {
                    SearchOrder.RELEVANCE -> " ORDER BY $table.rank, m.local_id DESC"
                    SearchOrder.NEWEST_FIRST -> " ORDER BY $table.rowid DESC"
                },
            )
            sql.append(" LIMIT ?")
            args += query.limit
            return sql.toString() to args
        }
    }
}
