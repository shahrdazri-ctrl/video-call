package com.aether.core.database

import android.database.sqlite.SQLiteDatabase
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.aether.core.common.id.UlidGenerator
import com.aether.core.common.time.FakeClock
import com.aether.core.database.entity.ChatEntity
import com.aether.core.database.entity.MessageEntity
import com.aether.core.database.model.ChatType
import com.aether.core.database.model.MessageStatus
import com.aether.core.database.model.MessageType
import com.aether.core.database.search.MessageFts5Schema
import com.aether.core.database.search.MessageSearchEngine
import com.aether.core.database.search.MessageSearchQuery
import java.io.File
import java.time.Instant
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Phase 018 encryption verification on a real device/emulator: the raw database, WAL and FTS index pages never
 * contain plaintext, the file is not a readable SQLite file, it cannot be opened without the key or with a wrong
 * key, and a failed open never destroys it.
 */
@RunWith(AndroidJUnit4::class)
class SqlCipherEncryptionTest {
    private val context = SqlCipherTestDatabases.context
    private val name = "encryption-test.db"
    private val ulids = UlidGenerator(FakeClock())
    private val chatId = ulids.next()

    @After
    fun tearDown() {
        context.deleteDatabase(name)
    }

    private fun seed(db: AetherDatabase) = runBlocking {
        db.chatDao().insert(ChatEntity(id = chatId, type = ChatType.NOTE_TO_SELF, createdAt = Instant.EPOCH, updatedAt = Instant.EPOCH))
        repeat(200) { i ->
            db.messageDao().insert(
                MessageEntity(
                    id = ulids.next(),
                    chatId = chatId,
                    isOutgoing = true,
                    type = MessageType.TEXT,
                    body = "$CANARY number $i with searchable words",
                    status = MessageStatus.SENT,
                    timestamp = Instant.ofEpochMilli(1_000L + i),
                ),
            )
        }
        // Make sure the FTS index pages were written too.
        assertEquals(50, MessageSearchEngine(db).search(MessageSearchQuery(CANARY)).size)
    }

    private fun databaseFiles(): List<File> {
        val main = context.getDatabasePath(name)
        return listOf(main, File(main.path + "-wal"), File(main.path + "-journal")).filter { it.exists() && it.length() > 0 }
    }

    private fun ByteArray.contains(needle: ByteArray): Boolean {
        outer@ for (i in 0..size - needle.size) {
            for (j in needle.indices) if (this[i + j] != needle[j]) continue@outer
            return true
        }
        return false
    }

    @Test
    fun rebuildingALegacyIndexPreservesSearchResults() = runBlocking {
        val db = SqlCipherTestDatabases.open(name)
        try {
            val sql = db.openHelper.writableDatabase
            MessageFts5Schema.drop(sql)
            MessageFts5Schema.createStatements.forEach { sql.execSQL(it.replace("prefix='2 3 4 5'", "prefix='2 3'")) }
            seed(db)
            val engine = MessageSearchEngine(db)
            val query = MessageSearchQuery("searc", limit = 200)
            val before = engine.search(query)
            assertEquals(200, before.size)
            engine.rebuild()
            assertEquals(before, engine.search(query))
            assertTrue(MessageFts5Schema.verify(sql))
            sql.query("SELECT sql FROM sqlite_master WHERE name = 'messages_fts5'").use {
                assertTrue(it.moveToFirst() && "prefix='2 3 4 5'" in it.getString(0))
            }
        } finally {
            db.close()
        }
    }

    @Test
    fun plaintextNeverReachesDiskInDatabaseOrWal() {
        val db = SqlCipherTestDatabases.open(name)
        seed(db)
        // Inspect the WAL before checkpointing (fresh writes live there), then the main file after it.
        val canary = CANARY.toByteArray(Charsets.UTF_8)
        databaseFiles().forEach { assertFalse("plaintext found in ${it.name}", it.readBytes().contains(canary)) }
        db.openHelper.writableDatabase.query("PRAGMA wal_checkpoint(TRUNCATE)").use { it.moveToFirst() }
        db.close()

        val files = databaseFiles()
        assertTrue(files.isNotEmpty())
        files.forEach { file ->
            val bytes = file.readBytes()
            assertFalse("plaintext found in ${file.name}", bytes.contains(canary))
            assertFalse("FTS token found in ${file.name}", bytes.contains("searchable".toByteArray()))
        }
        val header = context.getDatabasePath(name).readBytes().copyOf(16)
        assertFalse("database has a plaintext SQLite header", header.contentEquals("SQLite format 3\u0000".toByteArray(Charsets.US_ASCII)))
    }

    @Test
    fun wrongKeyFailsAndLeavesTheFileIntact() {
        SqlCipherTestDatabases.open(name, SqlCipherTestDatabases.testKey(seed = 7)).also { seed(it) }.close()
        val sizeBefore = context.getDatabasePath(name).length()

        val wrong = SqlCipherTestDatabases.open(name, SqlCipherTestDatabases.testKey(seed = 8), deleteFirst = false)
        val failure = runCatching { runBlocking { wrong.chatDao().get(chatId) } }
        runCatching { wrong.close() }
        assertTrue("opening with a wrong key must fail", failure.isFailure)

        assertTrue(context.getDatabasePath(name).exists())
        assertEquals(sizeBefore, context.getDatabasePath(name).length())
        val right = SqlCipherTestDatabases.open(name, SqlCipherTestDatabases.testKey(seed = 7), deleteFirst = false)
        try {
            assertEquals(chatId, runBlocking { right.chatDao().get(chatId) }?.id)
        } finally {
            right.close()
        }
    }

    @Test
    fun stockSqliteCannotReadTheFile() {
        SqlCipherTestDatabases.open(name).also { seed(it) }.close()
        // Work on a copy: the framework's default error handler deletes files it considers corrupt.
        val copy = File(context.cacheDir, "encrypted-copy.db")
        context.getDatabasePath(name).copyTo(copy, overwrite = true)
        val failure = runCatching {
            SQLiteDatabase.openDatabase(copy.path, null, SQLiteDatabase.OPEN_READONLY).use { db ->
                db.rawQuery("SELECT COUNT(*) FROM sqlite_master", null).use { it.moveToFirst() }
            }
        }
        copy.delete()
        assertTrue("an unencrypted SQLite must not read the database", failure.isFailure)
    }

    private companion object {
        const val CANARY = "AetherPlaintextCanary"
    }
}
