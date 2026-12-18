package com.aether.core.database.crash

import androidx.sqlite.db.SupportSQLiteDatabase
import com.aether.core.common.id.Ulid
import com.aether.core.database.model.MessageStatus
import java.security.MessageDigest

/** Shared by [CrashWriterService] and [SqlCipherCrashRecoveryTest]: the chat, the payload rule and the invariants. */
object CrashFixture {
    val chatId: Ulid = Ulid.parse("01CRASH000000000000000CHAT")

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

    data class State(
        val cipherErrors: List<String>,
        val integrity: List<String>,
        val foreignKeyViolations: Int,
        val queuedWithoutOutbox: Int,
        val outboxWithoutQueuedMessage: Int,
        val sentWithOutbox: Int,
        val corruptPayloads: Int,
        val messageIds: Set<String>,
        val sentIds: Set<String>,
    ) {
        val intact: Boolean
            get() = cipherErrors.isEmpty() && integrity == listOf("ok") && foreignKeyViolations == 0 &&
                queuedWithoutOutbox == 0 && outboxWithoutQueuedMessage == 0 && sentWithOutbox == 0 && corruptPayloads == 0
    }

    fun inspect(db: SupportSQLiteDatabase): State {
        fun strings(sql: String): List<String> = db.query(sql).use { c -> buildList { while (c.moveToNext()) add(c.getString(0)) } }
        fun count(sql: String): Int = db.query(sql).use { c -> c.moveToFirst(); c.getInt(0) }
        val queued = MessageStatus.QUEUED.code
        val sent = MessageStatus.SENT.code
        var corrupt = 0
        db.query("SELECT target_message_id, payload FROM outbox").use { c ->
            while (c.moveToNext()) {
                val bytes = c.getBlob(1)
                if (!bytes.contentEquals(payloadFor(c.getString(0), bytes.size))) corrupt++
            }
        }
        return State(
            // SQLCipher reports HMAC failures per page; an intact database returns no rows.
            cipherErrors = strings("PRAGMA cipher_integrity_check"),
            integrity = strings("PRAGMA integrity_check"),
            foreignKeyViolations = strings("PRAGMA foreign_key_check").size,
            queuedWithoutOutbox = count(
                "SELECT COUNT(*) FROM messages m WHERE m.status = $queued AND NOT EXISTS " +
                    "(SELECT 1 FROM outbox o WHERE o.target_message_id = m.id)",
            ),
            outboxWithoutQueuedMessage = count(
                "SELECT COUNT(*) FROM outbox o WHERE NOT EXISTS " +
                    "(SELECT 1 FROM messages m WHERE m.id = o.target_message_id AND m.status = $queued)",
            ),
            sentWithOutbox = count(
                "SELECT COUNT(*) FROM messages m WHERE m.status = $sent AND EXISTS " +
                    "(SELECT 1 FROM outbox o WHERE o.target_message_id = m.id)",
            ),
            corruptPayloads = corrupt,
            messageIds = strings("SELECT id FROM messages").toSet(),
            sentIds = strings("SELECT id FROM messages WHERE status = $sent").toSet(),
        )
    }
}
