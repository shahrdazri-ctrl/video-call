package com.aether.core.database

import android.database.sqlite.SQLiteConstraintException
import androidx.sqlite.db.SupportSQLiteDatabase
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** Schema-level guarantees of the Phase 014 tables, checked with raw SQL independent of the DAOs. */
@RunWith(RobolectricTestRunner::class)
class MessagingSchemaTest {
    private val db = TestDatabases.inMemory()
    private val sql: SupportSQLiteDatabase = db.openHelper.writableDatabase

    @After
    fun tearDown() = db.close()

    private fun queryPlan(query: String, vararg args: Any): String =
        sql.query("EXPLAIN QUERY PLAN $query", args).use { c ->
            buildString { while (c.moveToNext()) appendLine(c.getString(c.getColumnIndexOrThrow("detail"))) }
        }

    private fun count(table: String): Int = sql.query("SELECT COUNT(*) FROM $table").use { c ->
        c.moveToFirst()
        c.getInt(0)
    }

    private fun insertChat(id: String) = sql.execSQL(
        "INSERT INTO chats (id, type, unread_count, unread_mention_count, is_marked_unread, is_archived, is_locked, " +
            "mute_mentions_override, is_screen_secure, created_at, updated_at, hlc) VALUES (?, 1, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0)",
        arrayOf(id),
    )

    private fun insertMessage(id: String, chatId: String, timestamp: Long) = sql.execSQL(
        "INSERT INTO messages (id, chat_id, is_outgoing, type, body, status, timestamp, thread_reply_count, forward_count, " +
            "edit_version, is_revoked, is_view_once, is_silent, mentions_everyone, view_count, hlc) " +
            "VALUES (?, ?, 0, 1, 'hello', 9, ?, 0, 0, 0, 0, 0, 0, 0, 0, 0)",
        arrayOf<Any>(id, chatId, timestamp),
    )

    @Test
    fun conversationPagingQueryIsAPureIndexScan() {
        val plan = queryPlan(
            "SELECT * FROM messages WHERE chat_id = ? ORDER BY timestamp DESC, local_id DESC LIMIT 50 OFFSET 100",
            CHAT,
        )
        assertTrue(plan, plan.contains("index_messages_chat_timeline"))
        assertFalse("paging must not sort in a temp b-tree:\n$plan", plan.contains("TEMP B-TREE"))
    }

    @Test
    fun outboxDrainQueryUsesTheLaneIndex() {
        val plan = queryPlan(
            "SELECT * FROM outbox WHERE state = 1 AND next_attempt_at <= ? ORDER BY priority, id LIMIT 20",
            0L,
        )
        assertTrue(plan, plan.contains("index_outbox_state_priority_next_attempt_at_id"))
    }

    @Test
    fun deletingAChatCascadesToMessagesAndTheirChildren() {
        insertChat(CHAT)
        insertMessage(MESSAGE, CHAT, 1_000)
        sql.execSQL(
            "INSERT INTO reactions (message_id, reactor_user_id, emoji, reacted_at, is_pending, hlc) VALUES (?, 'u1', '👍', 0, 0, 0)",
            arrayOf(MESSAGE),
        )
        sql.execSQL("INSERT INTO read_receipts (message_id, user_id, read_at) VALUES (?, 'u1', 5)", arrayOf(MESSAGE))
        assertEquals(1, count("reactions"))

        sql.execSQL("DELETE FROM chats WHERE id = ?", arrayOf(CHAT))

        assertEquals(0, count("messages"))
        assertEquals(0, count("reactions"))
        assertEquals(0, count("read_receipts"))
    }

    @Test(expected = SQLiteConstraintException::class)
    fun orphanMessagesAreRejected() {
        insertMessage(MESSAGE, "01HZZZZZZZZZZZZZZZZZZZZZZZ", 1_000)
    }

    @Test(expected = SQLiteConstraintException::class)
    fun messageIdsAreUnique() {
        insertChat(CHAT)
        insertMessage(MESSAGE, CHAT, 1_000)
        insertMessage(MESSAGE, CHAT, 2_000)
    }

    @Test
    fun localIdAliasesTheRowid() {
        insertChat(CHAT)
        insertMessage(MESSAGE, CHAT, 1_000)
        val (rowid, localId) = sql.query("SELECT rowid, local_id FROM messages").use { c ->
            c.moveToFirst()
            c.getLong(0) to c.getLong(1)
        }
        assertEquals(rowid, localId)
    }

    private companion object {
        const val CHAT = "01J0000000000000000000CHAT"
        const val MESSAGE = "01J00000000000000000000MSG"
    }
}
