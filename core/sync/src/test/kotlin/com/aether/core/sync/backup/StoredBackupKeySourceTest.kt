package com.aether.core.sync.backup

import com.aether.core.common.time.FakeClock
import com.aether.core.crypto.backup.BackupResult
import com.aether.core.crypto.backup.KdfDescriptor
import com.aether.core.crypto.backup.RecoveryKey
import com.aether.core.crypto.keystore.InMemorySecureBlobStore
import java.security.SecureRandom
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows

class StoredBackupKeySourceTest {
    private val clock = FakeClock(5_000L)
    private val blobs = InMemorySecureBlobStore()
    private val source = StoredBackupKeySource(blobs, clock)

    private fun result(sequence: Long) = BackupResult("ab", sequence, 1, 0, 10L, ByteArray(32))

    @Test
    fun `backups are off until enabled`() = runTest {
        assertEquals(BackupSettings(false, null, 0, null), source.refresh())
        assertNull(source.keys())
        assertEquals(1L, source.nextSequence())
    }

    @Test
    fun `passkey PRF enables backups and derives keys with a stable salt`() = runTest {
        val prf = ByteArray(32) { it.toByte() }
        source.enableWithPasskeyPrf(prf)
        assertArrayEquals(ByteArray(32) { it.toByte() }, prf, "the caller's buffer is copied, not wiped")
        assertEquals(BackupSettings(true, KdfDescriptor.Type.PASSKEY_PRF, 0, null), source.settings.value)

        val first = source.keys()!!
        val second = source.keys()!!
        assertEquals(KdfDescriptor.Type.PASSKEY_PRF, first.descriptor.type)
        assertArrayEquals(first.descriptor.salt, second.descriptor.salt)
        assertTrue(blobs.snapshot().keys.contains("backup.config.v1"))

        val reopened = StoredBackupKeySource(blobs, clock)
        assertEquals(BackupSettings(true, KdfDescriptor.Type.PASSKEY_PRF, 0, null), reopened.refresh())
    }

    @Test
    fun `a short PRF output is rejected`() = runTest {
        assertThrows<IllegalArgumentException> { source.enableWithPasskeyPrf(ByteArray(16)) }
        assertFalse(source.refresh().enabled)
    }

    @Test
    fun `a recovery key enables argon2id backups`() = runTest {
        val key = RecoveryKey.generate(SecureRandom())
        source.enableWithRecoveryKey(key)
        assertEquals(KdfDescriptor.Type.RECOVERY_KEY_ARGON2ID, source.settings.value.credential)
        val keys = source.keys()
        assertNotNull(keys)
        assertEquals(KdfDescriptor.Type.RECOVERY_KEY_ARGON2ID, keys!!.descriptor.type)
    }

    @Test
    fun `completed backups advance the sequence monotonically`() = runTest {
        source.onBackupCompleted(result(3))
        assertEquals(BackupSettings(false, null, 3, 5_000L), source.settings.value)
        assertEquals(4L, source.nextSequence())

        clock.advanceBy(1_000)
        source.onBackupCompleted(result(2))
        assertEquals(3L, source.settings.value.lastSequence)
        assertEquals(6_000L, source.settings.value.lastCompletedAtMillis)
    }

    @Test
    fun `disable erases the credential but keeps progress`() = runTest {
        source.enableWithPasskeyPrf(ByteArray(32))
        source.onBackupCompleted(result(7))
        source.disable()
        assertEquals(BackupSettings(false, null, 7, 5_000L), source.settings.value)
        assertNull(source.keys())
        assertEquals(8L, source.nextSequence())
    }

    @Test
    fun `unknown blob versions pause backups instead of failing`() = runTest {
        blobs.write("backup.config.v1", byteArrayOf(9, 1, 2))
        blobs.write("backup.progress.v1", byteArrayOf(9, 0, 0))
        assertNull(source.keys())
        assertEquals(BackupSettings(false, null, 0, null), source.refresh())
        assertEquals(1L, source.nextSequence())
    }
}
