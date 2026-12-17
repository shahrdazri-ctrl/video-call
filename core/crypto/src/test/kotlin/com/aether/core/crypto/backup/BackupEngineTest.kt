package com.aether.core.crypto.backup

import com.aether.core.common.dispatchers.SingleAetherDispatchers
import com.aether.core.common.time.FakeClock
import com.aether.core.crypto.InvalidKeyException
import com.aether.core.crypto.MalformedDataException
import com.aether.core.crypto.primitives.Argon2Params
import com.aether.core.crypto.testing.FakeSnapshotSource
import com.aether.core.crypto.testing.InMemoryBackupBlobStore
import kotlin.random.Random
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows

class BackupEngineTest {
    private val fastArgon = Argon2Params(iterations = 1, memoryKiB = 256, parallelism = 1)
    private val chunker = ContentDefinedChunker(minSize = 1024, avgSize = 4096, maxSize = 16 * 1024)

    @Test
    fun `recovery key is 64 chars, formatted in groups and parsed tolerantly`() {
        val key = RecoveryKey.generate()
        val formatted = key.formatted()
        assertEquals(16, formatted.split(" ").size)
        assertEquals(64, formatted.replace(" ", "").length)
        assertEquals(key, RecoveryKey.parse(formatted.uppercase().replace(" ", "-")))
        val withLookalikes = "o".repeat(32) + "l".repeat(32)
        assertEquals(RecoveryKey.parse("0".repeat(32) + "1".repeat(32)), RecoveryKey.parse(withLookalikes))
        assertThrows<MalformedDataException> { RecoveryKey.parse("too short") }
        assertThrows<MalformedDataException> { RecoveryKey.parse("u".repeat(64)) }
        assertFalse(key.toString().contains(formatted.take(8)))
    }

    @Test
    fun `key derivation depends on credential type, salt and key`() {
        val rk = RecoveryKey.generate()
        val d = BackupKeys.newDescriptor(KdfDescriptor.Type.RECOVERY_KEY_ARGON2ID, fastArgon)
        val a = BackupKeys.derive(BackupCredential.Recovery(rk), d)
        val b = BackupKeys.derive(BackupCredential.Recovery(rk), d)
        assertTrue(a.manifestKey.contentEquals(b.manifestKey))
        val other = BackupKeys.derive(BackupCredential.Recovery(RecoveryKey.generate()), d)
        assertFalse(a.manifestKey.contentEquals(other.manifestKey))
        assertThrows<InvalidKeyException> { BackupKeys.derive(BackupCredential.PasskeyPrf(ByteArray(32)), d) }
        val prf = BackupKeys.newDescriptor(KdfDescriptor.Type.PASSKEY_PRF, fastArgon)
        val p = BackupKeys.derive(BackupCredential.PasskeyPrf(ByteArray(32) { 1 }), prf)
        assertEquals(32, p.chunkKeyBase.size)
    }

    @Test
    fun `incremental backups upload only changed chunks and the server sees no plaintext`() = runTest {
        val store = InMemoryBackupBlobStore()
        val db = Random(5).nextBytes(200_000)
        val marker = "PLAINTEXT-MESSAGE-BODY-0123456789".toByteArray()
        marker.copyInto(db, 50_000)
        val source = FakeSnapshotSource(mapOf("db" to db, "prefs" to "theme=obsidian".toByteArray()))
        val engine = BackupEngine(store, source, FakeClock(), SingleAetherDispatchers(Dispatchers.Unconfined), chunker)
        val keys = BackupKeys.derive(
            BackupCredential.Recovery(RecoveryKey.generate()),
            BackupKeys.newDescriptor(KdfDescriptor.Type.RECOVERY_KEY_ARGON2ID, fastArgon),
        )
        val first = engine.createBackup(keys, sequence = 1)
        assertTrue(first.uploadedChunks > 10)
        assertEquals(0, first.reusedChunks)

        // Edit a few bytes in the middle: only the surrounding chunk(s) change.
        val edited = db.copyOf().also { it[120_000] = (it[120_000] + 1).toByte() }
        source.streams = mapOf("db" to edited, "prefs" to "theme=obsidian".toByteArray())
        val second = engine.createBackup(keys, sequence = 2)
        assertTrue(second.uploadedChunks <= 3, "uploaded ${second.uploadedChunks}")
        assertTrue(second.reusedChunks >= first.uploadedChunks - 3)
        assertNotEquals(first.backupIdHex, second.backupIdHex)

        val everything = store.objects.values.joinToString("") { String(it, Charsets.ISO_8859_1) }
        assertFalse(everything.contains("PLAINTEXT-MESSAGE"))
        assertFalse(everything.contains("theme=obsidian"))
        assertTrue(store.objects.keys.all { it.startsWith("chunk/") || it.startsWith("manifest/") || it == "latest" })
    }

    @Test
    fun `chunker is deterministic and bounded`() = runTest {
        val data = Random(9).nextBytes(100_000)
        val sizes = mutableListOf<Int>()
        chunker.split(java.io.ByteArrayInputStream(data)) { sizes += it.size }
        val again = mutableListOf<Int>()
        chunker.split(java.io.ByteArrayInputStream(data)) { again += it.size }
        assertEquals(sizes, again)
        assertEquals(data.size, sizes.sum())
        assertTrue(sizes.dropLast(1).all { it in 1024..16 * 1024 })
    }
}
