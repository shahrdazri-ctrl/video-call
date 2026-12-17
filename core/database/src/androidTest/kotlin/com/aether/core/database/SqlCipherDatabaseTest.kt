package com.aether.core.database

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.aether.core.database.search.MessageSearchEngine
import com.aether.core.database.search.SearchEngineKind
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class SqlCipherDatabaseTest {
    private val db = SqlCipherTestDatabases.open("sqlcipher-config.db")

    @After
    fun tearDown() {
        db.close()
        SqlCipherTestDatabases.context.deleteDatabase("sqlcipher-config.db")
    }

    private fun pragma(name: String): String = db.openHelper.writableDatabase.query("PRAGMA $name").use { c ->
        c.moveToFirst()
        c.getString(0)
    }

    @Test
    fun sqlCipher4IsActive() {
        val version = pragma("cipher_version")
        assertFalse(version.isBlank())
        assertEquals('4', version.first())
    }

    @Test
    fun walAndForeignKeysAreEnabled() {
        assertEquals("wal", pragma("journal_mode").lowercase())
        assertEquals("1", pragma("foreign_keys"))
    }

    @Test
    fun sqlCipherShipsFts5SoTheFts5EngineIsActive() = runTest {
        assertEquals(SearchEngineKind.FTS5, MessageSearchEngine(db).engine())
    }
}
