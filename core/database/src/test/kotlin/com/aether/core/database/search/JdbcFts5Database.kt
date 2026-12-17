package com.aether.core.database.search

import com.aether.core.common.id.Ulid
import com.aether.core.database.AetherDatabase
import java.io.File
import java.sql.Connection
import java.sql.DriverManager

/**
 * Host-JVM SQLite (xerial, compiled with FTS5) carrying the exact exported Room DDL for `users`/`chats`/`messages` plus
 * [MessageFts5Schema]. Lets the FTS5 triggers and queries run in plain unit tests, since the Robolectric and
 * stock Android SQLite builds ship without the FTS5 module.
 */
class JdbcFts5Database : AutoCloseable {
    val connection: Connection = DriverManager.getConnection("jdbc:sqlite::memory:")

    init {
        connection.createStatement().use { it.execute("PRAGMA foreign_keys = ON") }
        exportedDdl(listOf("users", "chats", "messages")).forEach(::exec)
        MessageFts5Schema.createStatements.forEach(::exec)
    }

    fun exec(sql: String, vararg args: Any?) {
        connection.prepareStatement(sql).use { st ->
            args.forEachIndexed { i, a -> st.setObject(i + 1, a) }
            st.execute()
        }
    }

    fun insertChat(id: Ulid) = exec(
        "INSERT INTO chats (id, type, unread_count, unread_mention_count, is_marked_unread, is_archived, is_locked, " +
            "mute_mentions_override, is_screen_secure, created_at, updated_at, hlc) VALUES (?, 1, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0)",
        id.toString(),
    )

    fun insertMessage(id: Ulid, chat: Ulid, body: String?, timestamp: Long, viewOnce: Boolean = false) = exec(
        "INSERT INTO messages (id, chat_id, sender_user_id, is_outgoing, type, body, status, timestamp, thread_reply_count, " +
            "forward_count, edit_version, is_revoked, is_view_once, is_silent, mentions_everyone, view_count, hlc) " +
            "VALUES (?, ?, 'alice', 0, 1, ?, 9, ?, 0, 0, 0, 0, ?, 0, 0, 0, 0)",
        id.toString(),
        chat.toString(),
        body,
        timestamp,
        if (viewOnce) 1 else 0,
    )

    /** Runs the production FTS5 search statement; returns `(messageId, snippet, highlighted)` rows. */
    fun search(query: MessageSearchQuery): List<Triple<String, String, String>> {
        val match = FtsMatchExpression.build(query.text, FtsMatchExpression.Dialect.FTS5) ?: return emptyList()
        val (sql, args) = MessageSearchEngine.fts5Statement(match, query)
        return connection.prepareStatement(sql).use { st ->
            args.forEachIndexed { i, a -> st.setObject(i + 1, a) }
            st.executeQuery().use { rs ->
                buildList {
                    while (rs.next()) add(Triple(rs.getString("message_id"), rs.getString("snippet"), rs.getString("highlighted")))
                }
            }
        }
    }

    fun indexedRowCount(): Int = connection.createStatement().use { st ->
        st.executeQuery("SELECT COUNT(*) FROM ${MessageFts5Schema.TABLE}_docsize").use { rs ->
            rs.next()
            rs.getInt(1)
        }
    }

    /** Rows on which the FTS5 index and the indexable `messages` rows disagree (see [MessageFts5Schema.driftQuery]). */
    fun drift(): Long = connection.createStatement().use { st ->
        st.executeQuery(MessageFts5Schema.driftQuery).use { rs ->
            rs.next()
            rs.getLong(1)
        }
    }

    override fun close() = connection.close()

    companion object {
        private val schemaFile = File("schemas/${AetherDatabase::class.java.name}/${AetherDatabase.VERSION}.json")
        private val createSql = Regex("\"createSql\":\\s*\"((?:[^\"\\\\]|\\\\.)*)\"")

        /** Table + index DDL for [tables] taken verbatim from the exported Room schema. */
        fun exportedDdl(tables: List<String>): List<String> {
            val json = schemaFile.readText()
            return tables.flatMap { table ->
                val start = json.indexOf("\"tableName\": \"$table\"")
                require(start >= 0) { "table $table missing from exported schema" }
                val end = json.indexOf("\"tableName\":", start + 1).let { if (it < 0) json.length else it }
                createSql.findAll(json.substring(start, end)).map { unescape(it.groupValues[1]).replace("\${TABLE_NAME}", table) }
            }
        }

        private fun unescape(s: String): String = s.replace("\\\"", "\"").replace("\\\\", "\\")
    }
}
