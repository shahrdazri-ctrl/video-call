package com.aether.core.crypto.backup

import com.aether.core.common.dispatchers.SingleAetherDispatchers
import com.aether.core.common.time.FakeClock
import com.aether.core.crypto.InvalidMessageException
import com.aether.core.crypto.WrongBackupKeyException
import com.aether.core.crypto.primitives.Argon2Params
import com.aether.core.crypto.testing.FakeSnapshotSource
import com.aether.core.crypto.testing.InMemoryBackupBlobStore
import com.aether.core.crypto.testing.RecordingRestoreSink
import kotlin.random.Random
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows

class BackupRestorerTest {
    private val dispatchers = SingleAetherDispatchers(Dispatchers.Unconfined)
    private val fastArgon = Argon2Params(iterations = 1, memoryKiB = 256, parallelism = 1)
    private val chunker = ContentDefinedChunker(minSize = 1024, avgSize = 4096, maxSize = 16 * 1024)
    private val store = InMemoryBackupBlobStore()
    private val db = Random(11).nextBytes(150_000)
    private val media = listOf(MediaManifestEntry("media-1", 1234, ByteArray(32) { 3 }, byteArrayOf(9, 9, 9)))
    private val source = FakeSnapshotSource(mapOf("db" to db, "prefs" to "a=b".toByteArray()), media)
    private val recoveryKey = RecoveryKey.generate()
    private val keys = BackupKeys.derive(
        BackupCredential.Recovery(recoveryKey),
        BackupKeys.newDescriptor(KdfDescriptor.Type.RECOVERY_KEY_ARGON2ID, fastArgon),
    )
    private val engine = BackupEngine(store, source, FakeClock(), dispatchers, chunker)
    private val restorer = BackupRestorer(store, dispatchers)

    private fun attempt(credential: BackupCredential) = runBlocking { restorer.restore(credential, RecordingRestoreSink()) }

    @Test
    fun `streams, verifies and hydrates the latest backup`() = runTest {
        engine.createBackup(keys, 1)
        assertEquals(KdfDescriptor.Type.RECOVERY_KEY_ARGON2ID, restorer.descriptor().type)
        val sink = RecordingRestoreSink()
        var lastProgress = 0L
        val typed = RecoveryKey.parse(recoveryKey.formatted().uppercase())
        val result = restorer.restore(BackupCredential.Recovery(typed), sink) { done, _ -> lastProgress = done }
        assertTrue(sink.didCommit)
        assertArrayEquals(db, sink.committed["db"])
        assertArrayEquals("a=b".toByteArray(), sink.committed["prefs"])
        assertEquals("media-1", sink.media.single().mediaId)
        assertTrue(sink.writes > 5, "data must arrive incrementally")
        assertEquals(db.size + 3L, result.restoredBytes)
        assertEquals(result.restoredBytes, lastProgress)
    }

    @Test
    fun `passkey PRF backups restore with the same PRF output only`() = runTest {
        val prf = Random(2).nextBytes(32)
        val prfKeys = BackupKeys.derive(BackupCredential.PasskeyPrf(prf), BackupKeys.newDescriptor(KdfDescriptor.Type.PASSKEY_PRF))
        engine.createBackup(prfKeys, 1)
        val sink = RecordingRestoreSink()
        restorer.restore(BackupCredential.PasskeyPrf(prf), sink)
        assertArrayEquals(db, sink.committed["db"])
        val wrongPrf = BackupCredential.PasskeyPrf(Random(3).nextBytes(32))
        assertThrows<WrongBackupKeyException> { attempt(wrongPrf) }
    }

    @Test
    fun `wrong recovery key is rejected before any data reaches the sink`() = runTest {
        engine.createBackup(keys, 1)
        val sink = RecordingRestoreSink()
        assertThrows<WrongBackupKeyException> { runBlocking { restorer.restore(BackupCredential.Recovery(RecoveryKey.generate()), sink) } }
        assertNull(sink.info)
    }

    @Test
    fun `older generations remain restorable after incremental backups`() = runTest {
        val first = engine.createBackup(keys, 1)
        source.streams = mapOf("db" to db.copyOf(100_000), "prefs" to "a=c".toByteArray())
        engine.createBackup(keys, 2)
        val sink = RecordingRestoreSink()
        restorer.restore(BackupCredential.Recovery(recoveryKey), sink, backupIdHex = first.backupIdHex)
        assertArrayEquals(db, sink.committed["db"])
        val latest = RecordingRestoreSink()
        restorer.restore(BackupCredential.Recovery(recoveryKey), latest)
        assertArrayEquals("a=c".toByteArray(), latest.committed["prefs"])
    }

    @Test
    fun `tampered or swapped chunks abort the restore without committing`() = runTest {
        engine.createBackup(keys, 1)
        val chunkNames = store.objects.keys.filter { it.startsWith("chunk/") }.sorted()
        // Bit flip in one chunk.
        val victim = chunkNames[chunkNames.size / 2]
        val original = store.objects.getValue(victim)
        store.objects[victim] = original.copyOf().also { it[7] = (it[7].toInt() xor 1).toByte() }
        val sink = RecordingRestoreSink()
        assertThrows<InvalidMessageException> { runBlocking { restorer.restore(BackupCredential.Recovery(recoveryKey), sink) } }
        assertTrue(sink.aborted)
        assertFalse(sink.didCommit)
        // Server substitutes one valid chunk for another.
        store.objects[victim] = store.objects.getValue(chunkNames.first { it != victim })
        val sink2 = RecordingRestoreSink()
        assertThrows<InvalidMessageException> { runBlocking { restorer.restore(BackupCredential.Recovery(recoveryKey), sink2) } }
        assertFalse(sink2.didCommit)
    }

    @Test
    fun `tampered manifest or header is rejected`() = runTest {
        val result = engine.createBackup(keys, 1)
        val name = "manifest/${result.backupIdHex}"
        val blob = store.objects.getValue(name)
        store.objects[name] = blob.copyOf().also { it[it.size - 5] = (it[it.size - 5].toInt() xor 1).toByte() }
        assertThrows<InvalidMessageException> { attempt(BackupCredential.Recovery(recoveryKey)) }
        // Changing the salt in the plain header changes the derived key → header MAC fails.
        store.objects[name] = blob.copyOf().also { it[4 + 8 + 1 + 1] = (it[4 + 8 + 1 + 1].toInt() xor 1).toByte() }
        assertThrows<WrongBackupKeyException> { attempt(BackupCredential.Recovery(recoveryKey)) }
    }
}
