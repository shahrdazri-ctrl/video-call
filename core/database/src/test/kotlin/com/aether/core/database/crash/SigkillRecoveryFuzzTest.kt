package com.aether.core.database.crash

import java.io.File
import java.io.RandomAccessFile
import java.nio.file.Files
import java.util.Random
import java.util.concurrent.TimeUnit
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * Phase 188 (host side): a separate JVM writes message+outbox transactions into a WAL database and is killed with
 * SIGKILL (`kill -KILL <pid>`) at random points, over and over on the same file. After every kill — and after
 * deliberately corrupting the leftover `-shm` index or appending a torn frame to the `-wal` — the database must open,
 * pass `integrity_check` and `foreign_key_check`, and still hold every write the child reported as committed, with no
 * message missing its outbox entry, no half-applied acknowledgement and no corrupted outbox payload.
 *
 * The same scenario runs against SQLCipher on a device in `SqlCipherCrashRecoveryTest` (androidTest).
 */
class SigkillRecoveryFuzzTest {
    @Test
    fun killedWritersNeverLoseCommittedWritesOrSplitAMessageFromItsOutboxEntry() {
        val dir = Files.createTempDirectory("crash-fuzz").toFile()
        try {
            val db = CrashWorkload.create(File(dir, "aether.db"))
            val random = Random(SEED)
            val committed = HashSet<String>()
            val sent = HashSet<String>()
            var killedWithWal = 0
            repeat(ROUNDS) { round ->
                val ack = runAndKill(db, SEED + round, killAfterLines = 1 + random.nextInt(MAX_LINES_BEFORE_KILL), random)
                committed += ack.committed
                sent += ack.sent
                val wal = File(db.path + "-wal")
                if (wal.length() > 0) killedWithWal++
                when (round % CORRUPTION_MODES) {
                    1 -> corruptShm(File(db.path + "-shm"), random)
                    2 -> appendTornFrame(wal, random)
                }
                val state = CrashWorkload.check(db)
                assertTrue(state.intact, "round $round: ${state.copy(sentIds = emptySet(), messageIds = emptySet())}")
                val lost = committed - state.messageIds
                assertTrue(lost.isEmpty(), "round $round lost ${lost.size} committed messages")
                assertTrue(state.sentIds.containsAll(sent), "round $round lost ${(sent - state.sentIds).size} acknowledgements")
            }
            val final = CrashWorkload.check(db)
            assertTrue(committed.size > MIN_TOTAL_COMMITS, "only ${committed.size} commits: the kills landed too early")
            assertEquals(final.messages, final.outbox)
            assertTrue(killedWithWal > ROUNDS / 2, "only $killedWithWal of $ROUNDS kills left a WAL to recover")
        } finally {
            dir.deleteRecursively()
        }
    }

    private class Acknowledged(val committed: List<String>, val sent: List<String>)

    private fun runAndKill(db: File, seed: Long, killAfterLines: Int, random: Random): Acknowledged {
        val java = File(System.getProperty("java.home"), "bin/java").path
        val process = ProcessBuilder(java, "-cp", System.getProperty("java.class.path"), CrashWriterMain::class.java.name, db.path, "$seed")
            .redirectError(ProcessBuilder.Redirect.INHERIT)
            .start()
        val committed = ArrayList<String>()
        val sent = ArrayList<String>()
        val reader = process.inputStream.bufferedReader()
        val ready = reader.readLine().orEmpty()
        check(ready.startsWith("READY ")) { "writer did not start" }
        val pid = ready.removePrefix("READY ")
        var lines = 0
        while (lines < killAfterLines) {
            val line = reader.readLine() ?: break
            if (line.startsWith("C ")) committed += line.substring(2) else if (line.startsWith("S ")) sent += line.substring(2)
            lines++
        }
        // Let the writer run on into its next transactions so the kill lands at an arbitrary point inside one.
        Thread.sleep(random.nextInt(MAX_EXTRA_RUN_MS).toLong())
        // SIGKILL from outside: unlike destroyForcibly it leaves our end of the pipe open, so the lines the writer flushed
        // before it died can still be read.
        val kill = ProcessBuilder("kill", "-KILL", pid).start()
        check(kill.waitFor(KILL_WAIT_S, TimeUnit.SECONDS) && kill.exitValue() == 0) { "kill failed" }
        check(process.waitFor(KILL_WAIT_S, TimeUnit.SECONDS)) { "writer survived SIGKILL" }
        check(process.exitValue() == SIGKILL_EXIT) { "writer exited with ${process.exitValue()}, not by SIGKILL" }
        // Lines flushed before the kill were committed too.
        reader.lineSequence().forEach { line ->
            if (line.startsWith("C ")) committed += line.substring(2) else if (line.startsWith("S ")) sent += line.substring(2)
        }
        return Acknowledged(committed, sent)
    }

    /** A stale or garbage wal-index: SQLite must rebuild it from the WAL instead of trusting it. */
    private fun corruptShm(shm: File, random: Random) {
        if (!shm.exists()) return
        RandomAccessFile(shm, "rw").use { f ->
            val bytes = ByteArray(f.length().toInt()).also(random::nextBytes)
            f.seek(0)
            f.write(bytes)
        }
    }

    /** Half of a frame whose write was cut off: it has no valid checksum or commit marker and must be ignored. */
    private fun appendTornFrame(wal: File, random: Random) {
        if (!wal.exists() || wal.length() == 0L) return
        RandomAccessFile(wal, "rw").use { f ->
            f.seek(f.length())
            f.write(ByteArray(TORN_FRAME_BYTES).also(random::nextBytes))
        }
    }

    private companion object {
        const val SEED = 188L
        const val ROUNDS = 24
        const val CORRUPTION_MODES = 3
        const val MAX_LINES_BEFORE_KILL = 400
        const val MAX_EXTRA_RUN_MS = 40
        const val KILL_WAIT_S = 10L
        const val SIGKILL_EXIT = 137
        const val TORN_FRAME_BYTES = 2_100
        const val MIN_TOTAL_COMMITS = 500
    }
}
