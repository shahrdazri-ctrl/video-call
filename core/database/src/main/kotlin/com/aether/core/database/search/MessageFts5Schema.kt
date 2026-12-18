package com.aether.core.database.search

import android.database.SQLException
import androidx.sqlite.db.SupportSQLiteDatabase
import com.aether.core.common.log.SafeLogger

/**
 * FTS5 full-text index `messages_fts5` (SQLCipher 4 is compiled with FTS5; stock Android SQLite is not).
 *
 * - External-content table over `messages` keyed by `local_id` (an `INTEGER PRIMARY KEY`, so `VACUUM` never
 *   renumbers it), so message text is stored once.
 * - `unicode61 remove_diacritics 2` folds case and accents for every script. Direct lookups for two through
 *   five characters avoid expanding common prefixes during typing. Existing indexes work until a full rebuild.
 * - Triggers keep the index in sync on insert/update/delete. Only searchable rows are indexed: non-null body,
 *   not revoked (delete-for-everyone), not view-once. The `'delete'` commands replay exactly the old values
 *   that were indexed, as external-content FTS5 requires.
 *
 * Created idempotently on every open (it is not part of Room's schema); when it is created for a database
 * that already holds messages, the index is populated from the content table.
 */
object MessageFts5Schema {
    const val TABLE = "messages_fts5"
    private const val TAG = "MessageFts5"

    /** Predicate selecting rows that belong in the index, for a row alias (`new`, `old`, or a table alias). */
    fun indexable(alias: String): String = "$alias.body IS NOT NULL AND $alias.is_revoked = 0 AND $alias.is_view_once = 0"

    /** DDL creating the virtual table (first) and its three sync triggers; every statement is idempotent. */
    val createStatements: List<String> get() = listOf(createTable) + triggers

    val dropStatements: List<String>
        get() = listOf("insert", "delete", "update").map { "DROP TRIGGER IF EXISTS ${TABLE}_after_$it" } +
            "DROP TABLE IF EXISTS $TABLE"

    val repopulateStatements: List<String>
        get() = listOf(
            "INSERT INTO $TABLE($TABLE) VALUES ('delete-all')",
            "INSERT INTO $TABLE(rowid, body) SELECT local_id, body FROM messages m WHERE ${indexable("m")}",
        )

    val optimizeStatement: String get() = "INSERT INTO $TABLE($TABLE) VALUES ('optimize')"

    /**
     * FTS5 `integrity-check` of the index structure itself. The content-table variant (rank 1) is not usable here:
     * it expects *every* `messages` row to be indexed, while revoked/view-once/body-less rows are excluded on purpose.
     * Drift against `messages` is detected by [driftQuery] instead.
     */
    val integrityCheckStatement: String get() = "INSERT INTO $TABLE($TABLE) VALUES ('integrity-check')"

    /**
     * Single-row count of index/content disagreements: indexable messages missing from the index plus indexed
     * rowids that are absent from `messages` or no longer indexable. Zero means the triggers kept the index exact.
     */
    val driftQuery: String
        get() = """
            SELECT
                (SELECT COUNT(*) FROM messages m
                    WHERE ${indexable("m")} AND NOT EXISTS (SELECT 1 FROM ${TABLE}_docsize d WHERE d.id = m.local_id))
              + (SELECT COUNT(*) FROM ${TABLE}_docsize d LEFT JOIN messages m ON m.local_id = d.id
                    WHERE m.local_id IS NULL OR NOT (${indexable("m")}))
        """.trimIndent()

    private val createTable = """
        CREATE VIRTUAL TABLE IF NOT EXISTS $TABLE USING fts5(
            body,
            content='messages',
            content_rowid='local_id',
            tokenize='unicode61 remove_diacritics 2',
            prefix='2 3 4 5'
        )
    """.trimIndent()

    private val triggers = listOf(
        """
        CREATE TRIGGER IF NOT EXISTS ${TABLE}_after_insert AFTER INSERT ON messages
        WHEN ${indexable("new")}
        BEGIN
            INSERT INTO $TABLE(rowid, body) VALUES (new.local_id, new.body);
        END
        """.trimIndent(),
        """
        CREATE TRIGGER IF NOT EXISTS ${TABLE}_after_delete AFTER DELETE ON messages
        WHEN ${indexable("old")}
        BEGIN
            INSERT INTO $TABLE($TABLE, rowid, body) VALUES ('delete', old.local_id, old.body);
        END
        """.trimIndent(),
        """
        CREATE TRIGGER IF NOT EXISTS ${TABLE}_after_update AFTER UPDATE OF body, is_revoked, is_view_once ON messages
        BEGIN
            INSERT INTO $TABLE($TABLE, rowid, body) SELECT 'delete', old.local_id, old.body WHERE ${indexable("old")};
            INSERT INTO $TABLE(rowid, body) SELECT new.local_id, new.body WHERE ${indexable("new")};
        END
        """.trimIndent(),
    )

    /**
     * Ensures the table and triggers exist. Returns `false` (leaving the database untouched) when this SQLite
     * build has no FTS5 module; search then falls back to the FTS4 index.
     */
    fun install(db: SupportSQLiteDatabase): Boolean {
        val existed = exists(db)
        try {
            db.execSQL(createTable)
        } catch (e: SQLException) {
            SafeLogger.i(TAG) { "FTS5 unavailable in this SQLite build; using FTS4 (${e.javaClass.simpleName})" }
            return false
        }
        createStatements.drop(1).forEach(db::execSQL)
        if (!existed) repopulate(db)
        return true
    }

    /** Drops the index and its triggers (destructive migrations, or before a full rebuild). */
    fun drop(db: SupportSQLiteDatabase) {
        dropStatements.forEach(db::execSQL)
    }

    /** Re-derives the whole index from `messages` (backup restore, corruption recovery). */
    fun repopulate(db: SupportSQLiteDatabase) {
        repopulateStatements.forEach(db::execSQL)
    }

    /** Merges b-tree segments; run from an idle maintenance worker. */
    fun optimize(db: SupportSQLiteDatabase) {
        db.execSQL(optimizeStatement)
    }

    /** Returns `true` when the index exactly matches the indexable rows of `messages`. */
    fun verify(db: SupportSQLiteDatabase): Boolean = try {
        db.execSQL(integrityCheckStatement)
        val drift = db.query(driftQuery).use { if (it.moveToFirst()) it.getLong(0) else 0L }
        if (drift != 0L) SafeLogger.w(TAG) { "FTS5 index drifted from messages by $drift rows; rebuild required" }
        drift == 0L
    } catch (e: SQLException) {
        SafeLogger.w(TAG) { "FTS5 integrity check failed (${e.javaClass.simpleName}); rebuild required" }
        false
    }

    fun exists(db: SupportSQLiteDatabase): Boolean =
        db.query("SELECT 1 FROM sqlite_master WHERE type = 'table' AND name = ?", arrayOf(TABLE)).use { it.moveToFirst() }
}
