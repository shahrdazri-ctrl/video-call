package com.aether.core.database.search

import com.aether.core.common.id.UlidGenerator
import com.aether.core.common.time.FakeClock
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** FTS5 index synchronisation, run on a real FTS5 SQLite with the production DDL, triggers and query. */
class Fts5TriggerSyncTest {
    private val db = JdbcFts5Database()
    private val ulids = UlidGenerator(FakeClock())
    private val chatA = ulids.next().also(db::insertChat)
    private val chatB = ulids.next().also(db::insertChat)
    private var clock = 1_000L

    @AfterEach
    fun tearDown() {
        // Every scenario must leave the index byte-for-byte consistent with the content table.
        db.exec(MessageFts5Schema.integrityCheckStatement)
        assertEquals(0L, db.drift(), "FTS5 index drifted from messages")
        db.close()
    }

    private fun insert(body: String?, chat: com.aether.core.common.id.Ulid = chatA, viewOnce: Boolean = false) =
        ulids.next().also { db.insertMessage(it, chat, body, clock++, viewOnce) }

    private fun ids(text: String, order: SearchOrder = SearchOrder.NEWEST_FIRST, chat: com.aether.core.common.id.Ulid? = null) =
        db.search(MessageSearchQuery(text, chatId = chat, order = order)).map { it.first }

    @Test
    fun `inserts are indexed and searchable by prefix with snippet and highlight`() {
        val id = insert("The quick brown fox jumps over the lazy dog")
        val hits = db.search(MessageSearchQuery("qui bro"))
        assertEquals(listOf(id.toString()), hits.map { it.first })
        val highlighted = SearchHighlight.parse(hits.single().third)
        assertEquals("The quick brown fox jumps over the lazy dog", highlighted.text)
        assertEquals(listOf(4 until 9, 10 until 15), highlighted.matches)
        assertTrue(hits.single().second.contains(SearchHighlight.START))
    }

    @Test
    fun `updates delete old terms and index new ones while unrelated updates are ignored`() {
        val id = insert("alpha draft")
        db.exec("UPDATE messages SET body = 'beta final' WHERE id = ?", id.toString())
        db.exec("UPDATE messages SET status = 5 WHERE id = ?", id.toString())
        assertEquals(emptyList<String>(), ids("alpha"))
        assertEquals(listOf(id.toString()), ids("beta"))
        assertEquals(1, db.indexedRowCount())
    }

    @Test
    fun `revoke, view-once and delete remove rows from the index`() {
        val revoked = insert("classified one")
        insert("classified two", viewOnce = true)
        val deleted = insert("classified three")
        val kept = insert("classified four")

        db.exec("UPDATE messages SET body = NULL, is_revoked = 1 WHERE id = ?", revoked.toString())
        db.exec("DELETE FROM messages WHERE id = ?", deleted.toString())

        assertEquals(listOf(kept.toString()), ids("classified"))
        assertEquals(1, db.indexedRowCount())
    }

    @Test
    fun `view-once opened into a normal message becomes searchable`() {
        val id = insert("hidden words", viewOnce = true)
        assertEquals(emptyList<String>(), ids("hidden"))
        db.exec("UPDATE messages SET is_view_once = 0 WHERE id = ?", id.toString())
        assertEquals(listOf(id.toString()), ids("hidden"))
    }

    @Test
    fun `deleting a chat cascades through the index`() {
        insert("cascade check", chat = chatB)
        db.exec("DELETE FROM chats WHERE id = ?", chatB.toString())
        assertEquals(emptyList<String>(), ids("cascade"))
        assertEquals(0, db.indexedRowCount())
    }

    @Test
    fun `chat filter, accent folding and relevance ordering`() {
        val sparse = insert("Café " + "filler ".repeat(30), chat = chatA)
        val dense = insert("cafe CAFÉ café crème", chat = chatB)
        assertEquals(listOf(dense.toString(), sparse.toString()), ids("cafe", SearchOrder.RELEVANCE))
        assertEquals(listOf(sparse.toString()), ids("café", chat = chatA))
        assertEquals(listOf(dense.toString()), ids("creme"))
    }

    @Test
    fun `relevance ranks the newest window of matches and honours the chat filter inside it`() {
        val window = MessageSearchEngine.RELEVANCE_WINDOW
        val oldBest = insert("orbit orbit orbit orbit", chat = chatA)
        repeat(window) { insert("orbit " + "padding ".repeat(20), chat = chatB) }
        val newBest = insert("orbit orbit orbit", chat = chatB)
        val inA = insert("orbit " + "padding ".repeat(10), chat = chatA)

        val ranked = ids("orb", SearchOrder.RELEVANCE)
        assertEquals(newBest.toString(), ranked.first(), "best match in the window ranks first")
        assertTrue(oldBest.toString() !in ranked, "matches older than the window are left to newest-first paging")
        assertEquals(MessageSearchQuery.DEFAULT_LIMIT, ranked.size)

        // Chat-scoped relevance builds its window from that chat's matches only, so older chat-A hits still rank.
        assertEquals(listOf(oldBest.toString(), inA.toString()), ids("orb", SearchOrder.RELEVANCE, chatA))
        assertEquals(newBest.toString(), ids("orb", SearchOrder.RELEVANCE, chatB).first())
        val snippet = db.search(MessageSearchQuery("orb", order = SearchOrder.RELEVANCE)).first().second
        assertTrue(snippet.contains("${SearchHighlight.START}orbit${SearchHighlight.END}"), snippet)
    }

    @Test
    fun `equal Persian matches keep newest first even across the page boundary`() {
        val hits = List(60) { insert("پیام امروز") }
        insert("پیام امروز", viewOnce = true)
        val query = MessageSearchQuery("پیام", order = SearchOrder.RELEVANCE, limit = 3)
        assertEquals(hits.takeLast(3).reversed().map { it.toString() }, db.search(query).map { it.first })
        assertTrue(db.search(query.copy(text = "فردا")).isEmpty())
    }

    @Test
    fun `repopulate rebuilds an index that was dropped while messages kept changing`() {
        val first = insert("rebuild target one")
        MessageFts5Schema.dropStatements.forEach { db.exec(it) }
        val second = insert("rebuild target two")
        db.exec("UPDATE messages SET is_revoked = 1, body = NULL WHERE id = ?", first.toString())
        MessageFts5Schema.createStatements.forEach { db.exec(it) }
        MessageFts5Schema.repopulateStatements.forEach { db.exec(it) }
        db.exec(MessageFts5Schema.optimizeStatement)

        assertEquals(listOf(second.toString()), ids("rebuild"))
    }

    @Test
    fun `drift query detects writes that bypassed the triggers until repopulated`() {
        insert("tracked body")
        db.exec("DROP TRIGGER ${MessageFts5Schema.TABLE}_after_insert")
        insert("untracked body")
        assertEquals(1L, db.drift())

        MessageFts5Schema.createStatements.forEach { db.exec(it) }
        MessageFts5Schema.repopulateStatements.forEach { db.exec(it) }
        assertEquals(0L, db.drift())
    }
}
