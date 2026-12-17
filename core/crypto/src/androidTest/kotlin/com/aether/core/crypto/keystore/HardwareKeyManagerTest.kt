package com.aether.core.crypto.keystore

import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.aether.core.common.dispatchers.SingleAetherDispatchers
import com.aether.core.crypto.KeyStoreFailureException
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class HardwareKeyManagerTest {
    private val context = ApplicationProvider.getApplicationContext<android.content.Context>()
    private val manager = HardwareKeyManager(context)
    private val spec = MasterKeySpec("aether.test.master.${System.nanoTime()}")

    @After
    fun tearDown() = manager.deleteKey(spec)

    @Test
    fun wrapUnwrapRoundTripWithHardwareKey() {
        val wrapper = manager.wrapper(spec)
        val secret = ByteArray(32) { it.toByte() }
        val blob = wrapper.wrap(secret, "aad".toByteArray())
        assertArrayEquals(secret, wrapper.unwrap(blob, "aad".toByteArray()))
        // Randomized IVs: wrapping twice yields different blobs.
        assertNotEquals(blob.toList(), wrapper.wrap(secret, "aad".toByteArray()).toList())
    }

    @Test
    fun tamperedBlobIsRejected() {
        val wrapper = manager.wrapper(spec)
        val blob = wrapper.wrap(byteArrayOf(1, 2, 3))
        blob[blob.size - 1] = (blob[blob.size - 1].toInt() xor 0x01).toByte()
        try {
            wrapper.unwrap(blob)
            fail("tampered blob must not unwrap")
        } catch (e: KeyStoreFailureException) {
            assertEquals(KeyStoreFailureException.Reason.CORRUPTED, e.reason)
        }
    }

    @Test
    fun keyIsNonExportableAndHardwareLevelIsReported() {
        val key = manager.getOrCreateKey(spec)
        assertEquals(null, key.encoded)
        val level = manager.securityLevel(spec)
        assertTrue(level != KeySecurityLevel.UNKNOWN)
        assertTrue(manager.hasKey(spec))
    }

    @Test
    fun passphraseProviderPersistsThroughKeystoreSealedStore() = runBlocking {
        val dir = File(context.noBackupFilesDir, "hwkm-test-${System.nanoTime()}")
        val dispatchers = SingleAetherDispatchers(Dispatchers.IO)
        val first = WrappedDatabasePassphraseProvider(EncryptedFileBlobStore(dir, manager.wrapper(spec), dispatchers)).passphrase()
        val second = WrappedDatabasePassphraseProvider(EncryptedFileBlobStore(dir, manager.wrapper(spec), dispatchers)).passphrase()
        assertEquals(32, first.size)
        assertArrayEquals(first, second)
        dir.deleteRecursively()
        Unit
    }
}
