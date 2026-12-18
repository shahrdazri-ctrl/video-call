package com.aether.core.database.crash

import android.app.ActivityManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.IBinder
import android.os.Process
import android.os.SystemClock
import androidx.room.withTransaction
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.aether.core.common.id.UlidGenerator
import com.aether.core.common.time.FakeClock
import com.aether.core.database.AetherDatabase
import com.aether.core.database.SqlCipherTestDatabases
import com.aether.core.database.entity.ChatEntity
import com.aether.core.database.entity.MessageEntity
import com.aether.core.database.entity.OutboxEntity
import com.aether.core.database.model.ChatType
import com.aether.core.database.model.MessageStatus
import com.aether.core.database.model.MessageType
import com.aether.core.database.model.OutboxKind
import com.aether.core.database.model.OutboxPriority
import com.aether.core.database.model.toImmutableBytes
import com.aether.core.database.relation.MessageBundle
import java.io.File
import java.io.RandomAccessFile
import java.time.Instant
import kotlin.random.Random
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Phase 188 on SQLCipher (emulator/device): a writer in a separate process (`:crashwriter`, [CrashWriterService]) sends
 * and acknowledges messages through the production DAOs and is killed with SIGKILL (`Process.killProcess`) at random
 * points, round after round on the same encrypted file; some rounds also corrupt the leftover `-shm` index or append a
 * torn frame to the `-wal`. Disk-full is reproduced with `PRAGMA max_page_count` (SQLITE_FULL, the error ENOSPC maps
 * to). After every fault the database must pass `cipher_integrity_check`, `integrity_check` and `foreign_key_check`,
 * keep every write the writer reported as committed, and hold no message without its outbox entry (or the reverse),
 * no half-applied acknowledgement and no corrupted outbox payload.
 */
@RunWith(AndroidJUnit4::class)
class SqlCipherCrashRecoveryTest {
    private val context: Context get() = SqlCipherTestDatabases.context

    @Before
    fun createDatabase() = runBlocking {
        val db = SqlCipherTestDatabases.open(NAME)
        val chat = ChatEntity(id = CrashFixture.chatId, type = ChatType.DIRECT, createdAt = Instant.EPOCH, updatedAt = Instant.EPOCH)
        db.chatDao().insert(chat)
        db.close()
    }

    @After
    fun deleteDatabase() {
        context.deleteDatabase(NAME)
    }

    @Test
    fun sigkilledWritersNeverLoseCommittedWritesOrSplitAMessageFromItsOutboxEntry() {
        val random = Random(SEED)
        val committed = HashSet<String>()
        val sent = HashSet<String>()
        var killedWithWal = 0
        repeat(ROUNDS) { round ->
            val acks = File(context.cacheDir, "crash-acks-$round.txt").apply { delete() }
            runWriterAndKill(round, acks, random)
            acks.readLines().forEach { line ->
                when {
                    line.startsWith("C ") -> committed += line.substring(2)
                    line.startsWith("S ") -> sent += line.substring(2)
                }
            }
            acks.delete()
            val path = context.getDatabasePath(NAME).path
            val wal = File("$path-wal")
            if (wal.length() > 0) killedWithWal++
            when (round % CORRUPTION_MODES) {
                1 -> overwrite(File("$path-shm"), random)
                2 -> appendTornFrame(wal, random)
            }

            val db = SqlCipherTestDatabases.open(NAME, deleteFirst = false)
            try {
                val state = CrashFixture.inspect(db.openHelper.writableDatabase)
                assertTrue("round $round: ${state.copy(messageIds = emptySet(), sentIds = emptySet())}", state.intact)
                val lost = committed - state.messageIds
                assertTrue("round $round lost ${lost.size} committed messages", lost.isEmpty())
                assertTrue("round $round lost ${(sent - state.sentIds).size} acknowledgements", state.sentIds.containsAll(sent))
            } finally {
                db.close()
            }
        }
        assertTrue("only ${committed.size} commits: the kills landed too early", committed.size > MIN_TOTAL_COMMITS)
        assertTrue("only $killedWithWal of $ROUNDS kills left a WAL to recover", killedWithWal > ROUNDS / 2)
    }

    @Test
    fun aFullDiskRollsTheWholeSendBackAndTheDatabaseRecoversWhenSpaceReturns() = runBlocking {
        val ids = UlidGenerator(FakeClock())
        val committed = HashSet<String>()
        var db = SqlCipherTestDatabases.open(NAME, deleteFirst = false)
        val sql = db.openHelper.writableDatabase
        val pages = sql.query("PRAGMA page_count").use { it.moveToFirst(); it.getInt(0) }
        // Room's writes all go through the primary (writable) connection, which is the one capped here.
        sql.query("PRAGMA max_page_count = ${pages + CAP_PAGES}").use { it.moveToFirst() }
        var failure: Exception? = null
        var attempts = 0
        while (failure == null) {
            val batch = List(BURST) { ids.next().toString() }
            // The first error inside the block is the real one: once SQLITE_FULL made SQLite roll back by itself, the
            // rollback Room then issues fails with "no transaction is active" and hides it.
            var inner: android.database.sqlite.SQLiteException? = null
            try {
                db.withTransaction {
                    try {
                        batch.forEach { send(db, it) }
                    } catch (e: android.database.sqlite.SQLiteException) {
                        inner = e
                        throw e
                    }
                }
                committed += batch
            } catch (e: android.database.sqlite.SQLiteException) {
                failure = inner ?: e
            }
            check(++attempts < MAX_ATTEMPTS) { "the page cap never produced SQLITE_FULL" }
        }
        assertTrue("expected SQLITE_FULL, got $failure", isDiskFull(failure))
        db.close()

        db = SqlCipherTestDatabases.open(NAME, deleteFirst = false)
        val afterFailure = CrashFixture.inspect(db.openHelper.writableDatabase)
        assertTrue("$afterFailure", afterFailure.intact)
        assertEquals(committed, afterFailure.messageIds)

        // Space came back with the reopen (the cap lives only as long as the connection): sends carry on.
        val more = List(BURST) { ids.next().toString() }
        db.withTransaction { more.forEach { send(db, it) } }
        committed += more
        val recovered = CrashFixture.inspect(db.openHelper.writableDatabase)
        db.close()
        assertTrue("$recovered", recovered.intact)
        assertEquals(committed, recovered.messageIds)
    }

    /** SQLITE_FULL may surface directly or, once SQLite rolled back by itself, behind the failed `endTransaction`. */
    private fun isDiskFull(error: Throwable): Boolean = generateSequence(error) { it.cause }
        .flatMap { sequenceOf(it) + it.suppressed.asSequence() }
        .any { it is android.database.sqlite.SQLiteFullException || it.message.orEmpty().contains("full", ignoreCase = true) }

    private suspend fun send(db: AetherDatabase, id: String) {
        val messageId = com.aether.core.common.id.Ulid.parse(id)
        val message = MessageEntity(
            id = messageId,
            chatId = CrashFixture.chatId,
            senderUserId = "self",
            isOutgoing = true,
            type = MessageType.TEXT,
            body = "message $id",
            status = MessageStatus.QUEUED,
            timestamp = Instant.EPOCH,
        )
        val outbox = OutboxEntity(
            id = messageId,
            kind = OutboxKind.MESSAGE,
            priority = OutboxPriority.P1_TEXT_MESSAGES,
            chatId = CrashFixture.chatId,
            targetMessageId = messageId,
            payload = CrashFixture.payloadFor(id, PAYLOAD).toImmutableBytes(),
            idempotencyKey = "idem-$id",
            nextAttemptAt = Instant.EPOCH,
            createdAt = Instant.EPOCH,
            updatedAt = Instant.EPOCH,
        )
        check(db.messageDao().insertOutgoing(MessageBundle(message), outbox))
    }

    private fun runWriterAndKill(round: Int, acks: File, random: Random) {
        val intent = Intent(context, CrashWriterService::class.java)
            .putExtra(CrashWriterService.EXTRA_DATABASE, NAME)
            .putExtra(CrashWriterService.EXTRA_ACKS, acks.path)
            .putExtra(CrashWriterService.EXTRA_SEED, SEED + round)
        val connection = object : ServiceConnection {
            override fun onServiceConnected(name: ComponentName, service: IBinder) = Unit
            override fun onServiceDisconnected(name: ComponentName) = Unit
        }
        check(context.bindService(intent, connection, Context.BIND_AUTO_CREATE)) { "cannot bind the crash writer" }
        val target = MIN_ACK_LINES + random.nextInt(MAX_ACK_LINES)
        val deadline = SystemClock.elapsedRealtime() + START_TIMEOUT_MS
        while (lineCount(acks) < target) {
            check(SystemClock.elapsedRealtime() < deadline) { "round $round: writer produced ${lineCount(acks)} of $target commits" }
            SystemClock.sleep(POLL_MS)
        }
        // Unbind first so the system does not restart the service after the kill; the writer thread keeps running.
        context.unbindService(connection)
        SystemClock.sleep(random.nextLong(MAX_EXTRA_RUN_MS))
        val pid = writerPid() ?: error("round $round: writer process not found")
        Process.killProcess(pid)
        val gone = SystemClock.elapsedRealtime() + START_TIMEOUT_MS
        while (writerPid() != null) {
            check(SystemClock.elapsedRealtime() < gone) { "round $round: writer survived SIGKILL" }
            SystemClock.sleep(POLL_MS)
        }
    }

    private fun lineCount(file: File): Int = if (file.exists()) file.readBytes().count { it == '\n'.code.toByte() } else 0

    private fun writerPid(): Int? = context.getSystemService(ActivityManager::class.java).runningAppProcesses.orEmpty()
        .firstOrNull { it.processName == context.packageName + ":crashwriter" }?.pid

    private fun overwrite(file: File, random: Random) {
        if (!file.exists()) return
        RandomAccessFile(file, "rw").use { f -> f.write(random.nextBytes(f.length().toInt())) }
    }

    private fun appendTornFrame(wal: File, random: Random) {
        if (!wal.exists() || wal.length() == 0L) return
        RandomAccessFile(wal, "rw").use { f ->
            f.seek(f.length())
            f.write(random.nextBytes(TORN_FRAME_BYTES))
        }
    }

    private companion object {
        const val NAME = "crash-sqlcipher.db"
        const val SEED = 188L
        const val ROUNDS = 12
        const val CORRUPTION_MODES = 3
        const val MIN_ACK_LINES = 5
        const val MAX_ACK_LINES = 200
        const val MAX_EXTRA_RUN_MS = 60L
        const val START_TIMEOUT_MS = 60_000L
        const val POLL_MS = 5L
        const val TORN_FRAME_BYTES = 2_100
        const val MIN_TOTAL_COMMITS = 200
        const val CAP_PAGES = 48
        const val BURST = 8
        const val PAYLOAD = 1_500
        const val MAX_ATTEMPTS = 50_000
    }
}
