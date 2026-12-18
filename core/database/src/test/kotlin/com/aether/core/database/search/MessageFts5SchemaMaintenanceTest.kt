package com.aether.core.database.search

import android.database.Cursor
import android.database.SQLException
import androidx.sqlite.db.SupportSQLiteDatabase
import io.mockk.every
import io.mockk.mockk
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** Maintenance paths of [MessageFts5Schema] that a SQLite build without FTS5 never reaches; SQL is recorded. */
@RunWith(RobolectricTestRunner::class)
class MessageFts5SchemaMaintenanceTest {
    private val executed = mutableListOf<String>()

    private fun cursor(value: Long?): Cursor = mockk(relaxed = true) {
        every { moveToFirst() } returns (value != null)
        every { getLong(0) } returns (value ?: 0L)
    }

    private fun db(
        tableExists: Boolean = true,
        drift: Long = 0,
        failOn: (String) -> Boolean = { false },
    ): SupportSQLiteDatabase = mockk {
        every { execSQL(any<String>()) } answers {
            val sql = firstArg<String>()
            if (failOn(sql)) throw SQLException("no such module: fts5")
            executed += sql
        }
        every { query(any<String>(), any<Array<Any?>>()) } answers { cursor(if (tableExists) 1L else null) }
        every { query(MessageFts5Schema.driftQuery) } answers { cursor(drift) }
    }

    @Test
    fun installReportsFalseWhenTheFTS5ModuleIsMissing() {
        assertFalse(MessageFts5Schema.install(db(tableExists = false, failOn = { "fts5" in it })))
        assertTrue(executed.isEmpty())
    }

    @Test
    fun installOnAFreshDatabaseCreatesTriggersAndRepopulates() {
        assertTrue(MessageFts5Schema.install(db(tableExists = false)))
        assertEquals(MessageFts5Schema.createStatements + MessageFts5Schema.repopulateStatements, executed)
    }

    @Test
    fun installOnAnExistingIndexDoesNotRepopulate() {
        assertTrue(MessageFts5Schema.install(db(tableExists = true)))
        assertEquals(MessageFts5Schema.createStatements, executed)
        assertTrue(MessageFts5Schema.exists(db(tableExists = true)))
        assertFalse(MessageFts5Schema.exists(db(tableExists = false)))
    }

    @Test
    fun dropRepopulateAndOptimizeIssueTheirStatements() {
        val sql = db()
        MessageFts5Schema.drop(sql)
        MessageFts5Schema.repopulate(sql)
        MessageFts5Schema.optimize(sql)
        assertEquals(
            MessageFts5Schema.dropStatements + MessageFts5Schema.repopulateStatements + MessageFts5Schema.optimizeStatement,
            executed,
        )
    }

    @Test
    fun verifyDetectsDriftAndIntegrityFailures() {
        assertTrue(MessageFts5Schema.verify(db(drift = 0)))
        assertEquals(listOf(MessageFts5Schema.integrityCheckStatement), executed)
        assertFalse(MessageFts5Schema.verify(db(drift = 3)))
        assertFalse(MessageFts5Schema.verify(db(failOn = { it == MessageFts5Schema.integrityCheckStatement })))
    }
}
