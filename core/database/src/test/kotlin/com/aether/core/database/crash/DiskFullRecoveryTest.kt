package com.aether.core.database.crash

import java.io.File
import java.nio.file.Files
import java.sql.Connection
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.sqlite.SQLiteErrorCode
import org.sqlite.SQLiteException

/**
 * Phase 188 (host side): disk-full during the send path. The database is capped with `PRAGMA max_page_count`, which makes
 * SQLite fail exactly as it does on ENOSPC (`SQLITE_FULL`) without filling the host's disk. A failed transaction must
 * roll back as a whole — never a message without its outbox entry — and once space is available again the same
 * database must keep working with every earlier commit intact.
 */
class DiskFullRecoveryTest {
    private val dir: File = Files.createTempDirectory("disk-full").toFile()
    private val db = CrashWorkload.create(File(dir, "aether.db"))

    @AfterEach
    fun cleanUp() {
        dir.deleteRecursively()
    }

    @Test
    fun aFullDiskRollsTheWholeSendBackAndTheDatabaseRecoversWhenSpaceReturns() {
        val committed = ArrayList<String>()
        CrashWorkload.open(db).use { c ->
            setPageCap(c, pageCount(c) + CAP_PAGES)
            var sequence = 0
            var failure: SQLiteException? = null
            while (failure == null) {
                val ids = List(BURST) { "full-${sequence++}" }
                try {
                    ids.forEach { CrashWorkload.insertSend(c, it, sequence.toLong(), PAYLOAD) }
                    c.commit()
                    committed += ids
                } catch (e: SQLiteException) {
                    // SQLITE_FULL may already have rolled the transaction back on its own; either way none of it stays.
                    runCatching { c.rollback() }
                    failure = e
                }
                check(sequence < MAX_SENDS) { "the page cap never triggered SQLITE_FULL" }
            }
            assertEquals(SQLiteErrorCode.SQLITE_FULL.code, failure!!.resultCode.code and PRIMARY_CODE_MASK, "${failure.message}")
        }

        val afterFailure = CrashWorkload.check(db)
        assertTrue(afterFailure.intact, "$afterFailure")
        assertEquals(committed.toSet(), afterFailure.messageIds)

        // Space comes back (a new connection carries no cap): sends and acknowledgements carry on.
        CrashWorkload.open(db).use { c ->
            val more = List(BURST) { "after-$it" }
            more.forEach { CrashWorkload.insertSend(c, it, 1L, PAYLOAD) }
            c.commit()
            committed += more
            repeat(ACKS) { CrashWorkload.acknowledgeOldest(c, 2L) }
            c.commit()
        }
        val recovered = CrashWorkload.check(db)
        assertTrue(recovered.intact, "$recovered")
        assertEquals(committed.toSet(), recovered.messageIds)
        assertEquals(ACKS, recovered.sentIds.size)
    }

    /** `max_page_count` is per connection and not persisted, so the cap lasts only as long as [c]. */
    private fun setPageCap(c: Connection, pages: Int) {
        c.createStatement().use { it.execute("PRAGMA max_page_count = $pages") }
        c.commit()
    }

    private fun pageCount(c: Connection): Int = c.createStatement().use { st ->
        st.executeQuery("PRAGMA page_count").use { rs -> rs.next(); rs.getInt(1) }
    }

    private companion object {
        const val CAP_PAGES = 64
        const val BURST = 8
        const val PAYLOAD = 1_500
        const val MAX_SENDS = 100_000
        const val ACKS = 5
        const val PRIMARY_CODE_MASK = 0xff
    }
}
