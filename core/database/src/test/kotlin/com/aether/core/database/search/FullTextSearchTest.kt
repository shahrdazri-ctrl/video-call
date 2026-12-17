package com.aether.core.database.search

import android.content.ContentValues
import android.database.sqlite.SQLiteDatabase.CONFLICT_ABORT
import androidx.sqlite.db.SupportSQLiteDatabase
import app.cash.turbine.test
import com.aether.core.common.id.Ulid
import com.aether.core.database.TestData
import com.aether.core.database.TestDatabases
import com.aether.core.database.entity.DbMetaEntity
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * Index synchronisation and query semantics of both full-text engines. Rows are written with raw SQL so the
 * triggers are exercised exactly as any writer (DAO, migration, restore) would hit them.
 */
@RunWith(RobolectricTestRunner::class)
class FullTextSearchTest {
    private val data = TestData()
    private val db = TestDatabases.inMemory(data.clock)
    private val sql: SupportSQLiteDatabase = db.openHelper.writableDatabase
    private val engine = MessageSearchEngine(db)
    private val chatA: Ulid = data.ulid()
    private val chatB: Ulid = data.ulid()

    init {
        insertChat(chatA)
        insertChat(chatB)
    }

    @After
    fun tearDown() = db.close()

    private fun insertChat(id: Ulid) = sql.insert(
        "chats",
        CONFLICT_ABORT,
        ContentValues().apply {
            put("id", id.toString())
            put("type", 1)
            listOf("unread_count", "unread_mention_count", "is_marked_unread", "is_archived", "is_locked").forEach { put(it, 0) }
            listOf("mute_mentions_override", "is_screen_secure", "created_at", "updated_at", "hlc").forEach { put(it, 0) }
        },
    )

    private fun insertMessage(chat: Ulid, body: String?, viewOnce: Boolean = false): Ulid {
        val id = data.ulid()
        data.clock.advanceBy(1_000)
        sql.insert(
            "messages",
            CONFLICT_ABORT,
            ContentValues().apply {
                put("id", id.toString())
                put("chat_id", chat.toString())
                put("sender_user_id", "alice")
                put("is_outgoing", 0)
                put("type", 1)
                put("body", body)
                put("status", 9)
                put("timestamp", data.clock.nowMillis())
                put("is_view_once", if (viewOnce) 1 else 0)
                listOf("thread_reply_count", "forward_count", "edit_version", "is_revoked", "is_silent").forEach { put(it, 0) }
                listOf("mentions_everyone", "view_count", "hlc").forEach { put(it, 0) }
            },
        )
        return id
    }

    private fun update(id: Ulid, assignments: String, vararg args: Any?) =
        sql.execSQL("UPDATE messages SET $assignments WHERE id = ?", arrayOf(*args, id.toString()))

    private suspend fun ids(text: String, chatId: Ulid? = null): List<Ulid> =
        engine.search(MessageSearchQuery(text, chatId = chatId)).map { it.messageId }

    private suspend fun fts4Ids(text: String): List<Ulid> = db.messageSearchDao().searchFts4(
        match = FtsMatchExpression.build(text, FtsMatchExpression.Dialect.FTS4)!!,
        chatId = null,
        limit = 50,
        start = SearchHighlight.START,
        end = SearchHighlight.END,
        ellipsis = SearchHighlight.ELLIPSIS,
        tokens = SearchHighlight.SNIPPET_TOKENS,
    ).map { it.messageId }

    @Test
    fun activeEngineIsRecordedInDbMeta() = runTest {
        val kind = engine.engine()
        assertEquals(kind.name, db.dbMetaDao().get(DbMetaEntity.KEY_SEARCH_ENGINE)?.value)
    }

    @Test
    fun prefixSearchFindsNewestFirstWithHighlightedSnippet() = runTest {
        val older = insertMessage(chatA, "Meet at the harbour lighthouse tomorrow")
        val newer = insertMessage(chatB, "Lighthouse photos are uploading now")
        insertMessage(chatA, "Unrelated chatter")

        val hits = engine.search(MessageSearchQuery("light"))

        assertEquals(listOf(newer, older), hits.map { it.messageId })
        val highlight = SearchHighlight.parse(hits.first().highlighted)
        assertEquals("Lighthouse photos are uploading now", highlight.text)
        assertEquals(listOf(0 until 10), highlight.matches)
        assertTrue(hits.first().snippet.contains(SearchHighlight.START))
    }

    @Test
    fun allTokensMustMatchAndChatFilterApplies() = runTest {
        val a = insertMessage(chatA, "quarterly budget review")
        insertMessage(chatA, "budget only")
        val b = insertMessage(chatB, "budget review in chat b")

        assertEquals(listOf(b, a), ids("budg rev"))
        assertEquals(listOf(a), ids("budget review", chatId = chatA))
    }

    @Test
    fun accentsAndCaseAreFolded() = runTest {
        val id = insertMessage(chatA, "Crème Brûlée at the CAFÉ")
        assertEquals(listOf(id), ids("creme brulee cafe"))
    }

    @Test
    fun editsRevokesDeletesAndViewOnceKeepTheIndexInSync() = runTest {
        val edited = insertMessage(chatA, "original wording")
        val revoked = insertMessage(chatA, "secret plans")
        val deleted = insertMessage(chatA, "ephemeral note")
        insertMessage(chatA, "view once secret", viewOnce = true)

        update(edited, "body = ?, edit_version = 1", "corrected wording")
        update(revoked, "body = NULL, is_revoked = 1")
        sql.execSQL("DELETE FROM messages WHERE id = ?", arrayOf(deleted.toString()))
        update(edited, "status = 5") // non-text updates must not disturb the index

        assertEquals(emptyList<Ulid>(), ids("original"))
        assertEquals(listOf(edited), ids("corrected"))
        assertEquals(emptyList<Ulid>(), ids("secret"))
        assertEquals(emptyList<Ulid>(), ids("ephemeral"))
        assertEquals(listOf(edited), fts4Ids("wording"))
        assertEquals(emptyList<Ulid>(), fts4Ids("ephemeral"))
    }

    @Test
    fun hostileInputNeverThrows() = runTest {
        insertMessage(chatA, "plain text")
        listOf("\"", "OR", "NEAR(", "a:b", "*", "-x", "^y", "'; DROP TABLE messages; --").forEach { ids(it) }
        assertEquals(emptyList<MessageSearchHit>(), engine.search(MessageSearchQuery("  ")))
    }

    @Test
    fun observedResultsReactToNewMessages() = runTest {
        engine.observe(MessageSearchQuery("rocket")).test {
            assertEquals(emptyList<MessageSearchHit>(), awaitItem())
            val id = insertMessage(chatA, "rocket launch at noon")
            db.invalidationTracker.refreshAsync() // raw writes bypass Room's own invalidation signal
            assertEquals(listOf(id), awaitItem().map { it.messageId })
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun fts5IndexIsRepopulatedWhenInstalledOnAnExistingDatabase() = runTest {
        assumeTrue("FTS5 module not compiled into this SQLite", engine.engine() == SearchEngineKind.FTS5)
        val id = insertMessage(chatA, "persisted before reinstall")
        MessageFts5Schema.drop(sql)
        insertMessage(chatA, "persisted while index missing")
        assertTrue(MessageFts5Schema.install(sql))
        assertEquals(2, ids("persisted").size)
        assertTrue(ids("before").contains(id))
    }

    @Test
    fun relevanceOrderPrefersDenserMatches() = runTest {
        assumeTrue("BM25 requires FTS5", engine.engine() == SearchEngineKind.FTS5)
        val sparse = insertMessage(chatA, "kayak " + "filler ".repeat(40))
        val dense = insertMessage(chatA, "kayak kayak kayak trip")
        val hits = engine.search(MessageSearchQuery("kayak", order = SearchOrder.RELEVANCE))
        assertEquals(listOf(dense, sparse), hits.map { it.messageId })
    }

    @Test
    fun rebuildRestoresConsistentIndexes() = runTest {
        val id = insertMessage(chatA, "rebuild me please")
        engine.rebuild()
        engine.optimize()
        assertEquals(listOf(id), ids("rebuild"))
        assertEquals(listOf(id), fts4Ids("rebuild"))
    }
}
