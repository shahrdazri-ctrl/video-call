package com.aether.core.database.stress

import androidx.paging.PagingConfig
import androidx.paging.PagingSource
import androidx.paging.testing.TestPager
import androidx.room.withTransaction
import com.aether.core.database.AetherDatabase
import com.aether.core.database.TestData
import com.aether.core.database.TestDatabases
import com.aether.core.database.relation.MessageWithRelations
import com.aether.core.database.search.MessageSearchEngine
import com.aether.core.database.search.MessageSearchQuery
import kotlinx.coroutines.runBlocking
import org.junit.AfterClass
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.BeforeClass
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * Phase 018 stress suite on the JVM: 50,000 messages through the real Room schema, DAOs and triggers (framework
 * SQLite under Robolectric, so search runs on the FTS4 fallback). Latencies are measured and reported; the strict
 * < 15 ms FTS5 budget is asserted on SQLCipher in `SqlCipherStressTest` (emulator) and on host FTS5 in
 * `Fts5HostStressTest`. JVM bounds here are deliberately loose regression tripwires for shared CI machines.
 */
@RunWith(RobolectricTestRunner::class)
class RoomStressTest {
    @Test
    fun fiftyThousandMessagesAreStoredAndIndexed() = runBlocking {
        val db = TestDatabases.inMemory(data.clock)
        try {
            val insertMs = seed(db)
            val sql = db.openHelper.writableDatabase
            fun count(query: String) = sql.query(query).use { c ->
                c.moveToFirst()
                c.getInt(0)
            }
            assertEquals(MESSAGES, count("SELECT COUNT(*) FROM messages"))
            assertEquals(MESSAGES, count("SELECT COUNT(*) FROM messages_fts_docsize"))
            report("insert 50k (batched transactions)", "${insertMs}ms")

            // Paging: initial load plus 20 appended pages, as a fast fling through history would do.
            val config = PagingConfig(pageSize = PAGE, initialLoadSize = PAGE, enablePlaceholders = false)
            val pager = TestPager(config, db.messageDao().pagingSource(chatId))
            val pageNanos = ArrayList<Long>()
            var loaded = 0
            var start = System.nanoTime()
            loaded += (pager.refresh() as PagingSource.LoadResult.Page<Int, MessageWithRelations>).data.size
            pageNanos += System.nanoTime() - start
            repeat(20) {
                start = System.nanoTime()
                loaded += (pager.append() as PagingSource.LoadResult.Page<Int, MessageWithRelations>).data.size
                pageNanos += System.nanoTime() - start
            }
            val pages = LatencyStats.of(pageNanos)
            report("paging 21 x $PAGE rows", pages.toString())
            assertEquals(21 * PAGE, loaded)
            assertTrue("paging regressed: $pages", pages.p50 < 250)

            // Search latency on the FTS4 fallback.
            val engine = MessageSearchEngine(db)
            corpus.queries(10).forEach { engine.search(MessageSearchQuery(it)) } // warm-up
            val searchNanos = corpus.queries(SEARCHES).map { q ->
                val t = System.nanoTime()
                engine.search(MessageSearchQuery(q))
                System.nanoTime() - t
            }
            val search = LatencyStats.of(searchNanos)
            report("FTS4 search (${engine.engine()}) over 50k", search.toString())
            assertTrue("search regressed: $search", search.p50 < 250)

            // Trigger sync at scale: edit and revoke a slice, the index follows exactly.
            val marker = "zzmarkerword"
            val targets = sql.query("SELECT id FROM messages ORDER BY local_id LIMIT 500").use { c ->
                buildList { while (c.moveToNext()) add(c.getString(0)) }
            }
            db.withTransaction {
                targets.forEachIndexed { i, id ->
                    if (i % 2 == 0) {
                        sql.execSQL("UPDATE messages SET body = ? WHERE id = ?", arrayOf("$marker $i", id))
                    } else {
                        sql.execSQL("UPDATE messages SET body = NULL, is_revoked = 1 WHERE id = ?", arrayOf(id))
                    }
                }
            }
            assertEquals(MessageSearchQuery.DEFAULT_LIMIT, engine.search(MessageSearchQuery(marker)).size)
            assertEquals(250, engine.search(MessageSearchQuery(marker, limit = 1_000)).size)
            val revokedMatches = sql.query(
                "SELECT COUNT(*) FROM messages_fts JOIN messages m ON m.local_id = messages_fts.rowid " +
                    "WHERE messages_fts MATCH ? AND m.is_revoked = 1",
                arrayOf(corpus.vocabulary.first()),
            ).use { c ->
                c.moveToFirst()
                c.getInt(0)
            }
            assertEquals("revoked rows must carry no indexed terms", 0, revokedMatches)
        } finally {
            db.close()
        }
    }

    private suspend fun seed(db: AetherDatabase): Long {
        db.chatDao().insert(data.chat(id = chatId))
        val start = System.nanoTime()
        repeat(MESSAGES / BATCH) {
            val batch = List(BATCH) {
                data.clock.advanceBy(1)
                data.message(chatId, corpus.nextBody())
            }
            db.withTransaction { db.messageDao().insertAll(batch) }
        }
        return (System.nanoTime() - start) / 1_000_000
    }

    companion object {
        private const val MESSAGES = 50_000
        private const val BATCH = 1_000
        private const val PAGE = 50
        private const val SEARCHES = 100
        private val data = TestData()
        private val corpus = MessageCorpus()
        private val chatId = data.ulid()
        private val results = StringBuilder()

        fun report(name: String, value: String) {
            results.appendLine("[stress] $name: $value")
        }

        @BeforeClass
        @JvmStatic
        fun header() {
            results.setLength(0)
        }

        @AfterClass
        @JvmStatic
        fun printReport() {
            System.out.print(results)
        }
    }
}
