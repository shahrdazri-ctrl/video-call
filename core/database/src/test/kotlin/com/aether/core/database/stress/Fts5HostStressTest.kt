package com.aether.core.database.stress

import com.aether.core.common.id.UlidGenerator
import com.aether.core.common.time.FakeClock
import com.aether.core.database.search.JdbcFts5Database
import com.aether.core.database.search.MessageFts5Schema
import com.aether.core.database.search.MessageSearchQuery
import com.aether.core.database.search.SearchOrder
import org.junit.jupiter.api.AfterAll
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.TestInstance

/**
 * The production FTS5 DDL, triggers and search statement over 50,000 messages on a host SQLite with FTS5. Measures
 * 100 as-you-type queries: newest-first must meet the 15 ms budget at p95, BM25 relevance at the median.
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class Fts5HostStressTest {
    private val db = JdbcFts5Database()
    private val corpus = MessageCorpus(seed = 7)
    private val ulids = UlidGenerator(FakeClock())
    private val chat = ulids.next()

    @BeforeAll
    fun seed() {
        db.insertChat(chat)
        db.connection.autoCommit = false
        val start = System.nanoTime()
        repeat(MESSAGES) { i -> db.insertMessage(ulids.next(), chat, corpus.nextBody(), 1_000L + i) }
        db.connection.commit()
        db.connection.autoCommit = true
        System.out.println("[stress] FTS5 host insert 50k: ${(System.nanoTime() - start) / 1_000_000}ms")
    }

    @AfterAll
    fun close() = db.close()

    private fun measure(order: SearchOrder): LatencyStats {
        corpus.queries(10).forEach { db.search(MessageSearchQuery(it, order = order)) }
        return LatencyStats.of(
            corpus.queries(SEARCHES).map { q ->
                val t = System.nanoTime()
                db.search(MessageSearchQuery(q, order = order))
                System.nanoTime() - t
            },
        )
    }

    @Test
    fun `every message is indexed by the insert trigger`() {
        assertEquals(MESSAGES, db.indexedRowCount())
        db.exec(MessageFts5Schema.integrityCheckStatement)
        assertEquals(0L, db.drift())
    }

    @Test
    fun `newest-first prefix search p95 stays under 15ms`() {
        val stats = measure(SearchOrder.NEWEST_FIRST)
        System.out.println("[stress] FTS5 host search newest-first: $stats")
        assertTrue(stats.p95 < BUDGET_MS, "p95 FTS5 search $stats exceeds ${BUDGET_MS}ms")
    }

    @Test
    fun `relevance search median stays under 15ms`() {
        val stats = measure(SearchOrder.RELEVANCE)
        System.out.println("[stress] FTS5 host search bm25: $stats")
        assertTrue(stats.p50 < BUDGET_MS, "median FTS5 search $stats exceeds ${BUDGET_MS}ms")
    }

    @Test
    fun `optimize keeps results identical`() {
        val query = MessageSearchQuery(corpus.vocabulary.first().take(4), limit = 200)
        val before = db.search(query)
        db.exec(MessageFts5Schema.optimizeStatement)
        assertEquals(before, db.search(query))
    }

    private companion object {
        const val MESSAGES = 50_000
        const val SEARCHES = 100
        const val BUDGET_MS = 15.0
    }
}
