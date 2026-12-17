package com.aether.core.database

import android.database.sqlite.SQLiteConstraintException
import androidx.sqlite.db.SupportSQLiteDatabase
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** Referential integrity of the Phase 015 tables, checked with raw SQL. */
@RunWith(RobolectricTestRunner::class)
class SocialSchemaTest {
    private val db = TestDatabases.inMemory()
    private val sql: SupportSQLiteDatabase = db.openHelper.writableDatabase

    @After
    fun tearDown() = db.close()

    private fun count(table: String): Int = sql.query("SELECT COUNT(*) FROM $table").use { c ->
        c.moveToFirst()
        c.getInt(0)
    }

    private fun insertChat(id: String) = sql.execSQL(
        "INSERT INTO chats (id, type, unread_count, unread_mention_count, is_marked_unread, is_archived, is_locked, " +
            "mute_mentions_override, is_screen_secure, created_at, updated_at, hlc) VALUES (?, 2, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0)",
        arrayOf(id),
    )

    private fun insertMessage(id: String, chatId: String) = sql.execSQL(
        "INSERT INTO messages (id, chat_id, is_outgoing, type, status, timestamp, thread_reply_count, forward_count, " +
            "edit_version, is_revoked, is_view_once, is_silent, mentions_everyone, view_count, hlc) " +
            "VALUES (?, ?, 1, 12, 3, 1, 0, 0, 0, 0, 0, 0, 0, 0, 0)",
        arrayOf(id, chatId),
    )

    private fun insertPoll() {
        insertChat(CHAT)
        insertMessage(MESSAGE, CHAT)
        sql.execSQL(
            "INSERT INTO polls (id, message_id, question, is_multiple_choice, is_anonymous, is_quiz, created_at) " +
                "VALUES (?, ?, 'Lunch?', 0, 0, 0, 0)",
            arrayOf(POLL, MESSAGE),
        )
        sql.execSQL("INSERT INTO poll_options (poll_id, option_index, text) VALUES (?, 0, 'Yes'), (?, 1, 'No')", arrayOf(POLL, POLL))
    }

    @Test
    fun votesCascadeFromTheirMessage() {
        insertPoll()
        sql.execSQL(
            "INSERT INTO poll_votes (poll_id, option_index, voter_user_id, voted_at, is_pending, hlc) VALUES (?, 1, 'bob', 0, 0, 0)",
            arrayOf(POLL),
        )
        sql.execSQL("DELETE FROM messages WHERE id = ?", arrayOf(MESSAGE))
        assertEquals(0, count("polls"))
        assertEquals(0, count("poll_options"))
        assertEquals(0, count("poll_votes"))
    }

    @Test(expected = SQLiteConstraintException::class)
    fun votesForNonexistentOptionsAreRejected() {
        insertPoll()
        sql.execSQL(
            "INSERT INTO poll_votes (poll_id, option_index, voter_user_id, voted_at, is_pending, hlc) VALUES (?, 7, 'bob', 0, 0, 0)",
            arrayOf(POLL),
        )
    }

    @Test
    fun deletingAGroupChatRemovesGroupAndMembersButDetachesChannelDiscussion() {
        insertChat(CHAT)
        insertChat(CHANNEL_CHAT)
        sql.execSQL(
            "INSERT INTO groups (id, chat_id, name, created_by, member_count, max_members, permissions, slow_mode_seconds, " +
                "join_approval_required, is_announcement, sender_key_epoch, created_at, updated_at, hlc) " +
                "VALUES (?, ?, 'Team', 'alice', 1, 1024, 0, 0, 0, 0, 0, 0, 0, 0)",
            arrayOf(GROUP, CHAT),
        )
        sql.execSQL(
            "INSERT INTO group_members (group_id, user_id, role, status, joined_at, hlc) VALUES (?, 'alice', 1, 1, 0, 0)",
            arrayOf(GROUP),
        )
        sql.execSQL(
            "INSERT INTO channels (id, chat_id, name, subscriber_count, self_role, is_verified, discussion_group_id, created_at, " +
                "updated_at) VALUES ('01J0000000000000000000CHAN', ?, 'News', 0, 1, 0, ?, 0, 0)",
            arrayOf(CHANNEL_CHAT, GROUP),
        )

        sql.execSQL("DELETE FROM chats WHERE id = ?", arrayOf(CHAT))

        assertEquals(0, count("groups"))
        assertEquals(0, count("group_members"))
        assertEquals(1, count("channels"))
        val discussion = sql.query("SELECT discussion_group_id FROM channels").use { c ->
            c.moveToFirst()
            c.isNull(0)
        }
        assertEquals(true, discussion)
    }

    private companion object {
        const val CHAT = "01J0000000000000000000CHAT"
        const val CHANNEL_CHAT = "01J000000000000000000CHAN2"
        const val MESSAGE = "01J00000000000000000000MSG"
        const val POLL = "01J0000000000000000000P0LL"
        const val GROUP = "01J000000000000000000GR0VP"
    }
}
