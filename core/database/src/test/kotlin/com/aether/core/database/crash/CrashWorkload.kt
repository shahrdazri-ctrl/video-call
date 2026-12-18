package com.aether.core.database.crash

import com.aether.core.database.model.MessageStatus
import com.aether.core.database.model.MessageType
import com.aether.core.database.model.OutboxKind
import com.aether.core.database.model.OutboxPriority
import com.aether.core.database.model.OutboxState
import com.aether.core.database.search.JdbcFts5Database
import java.io.File
import java.security.MessageDigest
import java.sql.Connection
import java.sql.DriverManager

/**
 * The send path's write pattern on the exported Room schema (`chats`, `messages`, `outbox`), driven over host SQLite in
 * WAL mode: a send inserts the message and its outbox entry in one transaction, and an acknowledgement moves both to
 * SENT in one transaction. [Invariants] checks what must survive any crash: no lost acknowledged write, no message
 * without its outbox entry (or the reverse), no half-applied state transition and no corrupted payload.
 */
object CrashWorkload {
    const val CHAT_ID = "01CRASH0000000000000000CHAT"

    /** Creates the schema once; returns the database file. */
    fun create(file: File): File {
        file.absoluteFile.parentFile?.mkdirs()
        open(file).use { c ->
            JdbcFts5Database.exportedDdl(listOf("users", "chats", "messages", "outbox")).forEach { sql ->
                c.createStatement().use { it.execute(sql) }
            }
            c.prepareStatement(
                "INSERT INTO chats (id, type, unread_count, unread_mention_count, is_marked_unread, is_archived, is_locked, " +
                    "mute_mentions_override, is_screen_secure, created_at, updated_at, hlc) VALUES (?, 1, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0)",
            ).use {
                it.setString(1, CHAT_ID)
                it.execute()
            }
            c.commit()
        }
        return file
    }

    /** A connection configured like Room's on Android: WAL, `synchronous=NORMAL`, foreign keys on, manual commits. */
    fun open(file: File): Connection = DriverManager.getConnection("jdbc:sqlite:${file.absolutePath}").also { c ->
        c.createStatement().use { st ->
            st.execute("PRAGMA journal_mode = WAL")
            st.execute("PRAGMA synchronous = NORMAL")
            st.execute("PRAGMA foreign_keys = ON")
            st.execute("PRAGMA busy_timeout = 5000")
        }
        c.autoCommit = false
    }

    /** Deterministic payload for [messageId]: a corrupted or truncated outbox payload no longer matches it. */
    fun payloadFor(messageId: String, size: Int): ByteArray {
        val out = ByteArray(size)
        var block = MessageDigest.getInstance("SHA-256").digest(messageId.toByteArray())
        var i = 0
        while (i < size) {
            block.copyInto(out, i, 0, minOf(block.size, size - i))
            i += block.size
            block = MessageDigest.getInstance("SHA-256").digest(block)
        }
        return out
    }

    /** Inserts one message plus its outbox entry; the caller owns the transaction. */
    fun insertSend(c: Connection, messageId: String, timestamp: Long, payloadSize: Int) {
        c.prepareStatement(
            "INSERT INTO messages (id, chat_id, sender_user_id, is_outgoing, type, body, status, timestamp, thread_reply_count, " +
                "forward_count, edit_version, is_revoked, is_view_once, is_silent, mentions_everyone, view_count, hlc) " +
                "VALUES (?, ?, 'self', 1, ?, ?, ?, ?, 0, 0, 0, 0, 0, 0, 0, 0, ?)",
        ).use {
            it.setString(1, messageId)
            it.setString(2, CHAT_ID)
            it.setInt(3, MessageType.TEXT.code)
            it.setString(4, "message $messageId")
            it.setInt(5, MessageStatus.QUEUED.code)
            it.setLong(6, timestamp)
            it.setLong(7, timestamp)
            it.execute()
        }
        c.prepareStatement(
            "INSERT INTO outbox (id, kind, priority, state, chat_id, target_message_id, payload, idempotency_key, attempts, " +
                "next_attempt_at, created_at, updated_at) VALUES (?, ?, ?, ?, ?, ?, ?, ?, 0, ?, ?, ?)",
        ).use {
            it.setString(1, "ob-$messageId")
            it.setInt(2, OutboxKind.MESSAGE.code)
            it.setInt(3, OutboxPriority.P1_TEXT_MESSAGES.code)
            it.setInt(4, OutboxState.PENDING.code)
            it.setString(5, CHAT_ID)
            it.setString(6, messageId)
            it.setBytes(7, payloadFor(messageId, payloadSize))
            it.setString(8, "idem-$messageId")
            it.setLong(9, timestamp)
            it.setLong(10, timestamp)
            it.setLong(11, timestamp)
            it.execute()
        }
    }

    /** Moves the oldest pending entry and its message to SENT; returns the message id, or null if none is pending. */
    fun acknowledgeOldest(c: Connection, now: Long): String? {
        val target = c.prepareStatement(
            "SELECT target_message_id FROM outbox WHERE state = ? ORDER BY id LIMIT 1",
        ).use {
            it.setInt(1, OutboxState.PENDING.code)
            it.executeQuery().use { rs -> if (rs.next()) rs.getString(1) else null }
        } ?: return null
        c.prepareStatement("UPDATE outbox SET state = ?, attempts = attempts + 1, updated_at = ? WHERE target_message_id = ?").use {
            it.setInt(1, OutboxState.SENT.code)
            it.setLong(2, now)
            it.setString(3, target)
            it.execute()
        }
        c.prepareStatement("UPDATE messages SET status = ?, server_timestamp = ? WHERE id = ?").use {
            it.setInt(1, MessageStatus.SENT.code)
            it.setLong(2, now)
            it.setString(3, target)
            it.execute()
        }
        return target
    }

    /** What the database must still prove after a crash. */
    data class Invariants(
        val integrity: List<String>,
        val foreignKeyViolations: Int,
        val messages: Int,
        val outbox: Int,
        val unpaired: Int,
        val halfApplied: Int,
        val corruptPayloads: Int,
        val sentIds: Set<String>,
        val messageIds: Set<String>,
    ) {
        val intact: Boolean
            get() = integrity == listOf("ok") && foreignKeyViolations == 0 && unpaired == 0 && halfApplied == 0 &&
                corruptPayloads == 0 && messages == outbox
    }

    fun check(file: File): Invariants = open(file).use { c ->
        fun strings(sql: String): List<String> = c.createStatement().use { st ->
            st.executeQuery(sql).use { rs -> buildList { while (rs.next()) add(rs.getString(1)) } }
        }
        fun count(sql: String): Int = c.createStatement().use { st -> st.executeQuery(sql).use { rs -> rs.next(); rs.getInt(1) } }

        var corrupt = 0
        c.createStatement().use { st ->
            st.executeQuery("SELECT target_message_id, payload FROM outbox").use { rs ->
                while (rs.next()) {
                    val bytes = rs.getBytes(2)
                    if (!bytes.contentEquals(payloadFor(rs.getString(1), bytes.size))) corrupt++
                }
            }
        }
        Invariants(
            integrity = strings("PRAGMA integrity_check"),
            foreignKeyViolations = strings("PRAGMA foreign_key_check").size,
            messages = count("SELECT COUNT(*) FROM messages"),
            outbox = count("SELECT COUNT(*) FROM outbox"),
            unpaired = count(
                "SELECT (SELECT COUNT(*) FROM messages m WHERE NOT EXISTS (SELECT 1 FROM outbox o WHERE o.target_message_id = m.id)) + " +
                    "(SELECT COUNT(*) FROM outbox o WHERE NOT EXISTS (SELECT 1 FROM messages m WHERE m.id = o.target_message_id))",
            ),
            halfApplied = count(
                "SELECT COUNT(*) FROM messages m JOIN outbox o ON o.target_message_id = m.id " +
                    "WHERE (m.status = ${MessageStatus.SENT.code}) != (o.state = ${OutboxState.SENT.code}) " +
                    "OR (o.state = ${OutboxState.SENT.code}) != (o.attempts = 1)",
            ),
            corruptPayloads = corrupt,
            sentIds = strings("SELECT target_message_id FROM outbox WHERE state = ${OutboxState.SENT.code}").toSet(),
            messageIds = strings("SELECT id FROM messages").toSet(),
        ).also { c.rollback() }
    }
}
