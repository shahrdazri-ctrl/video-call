package com.aether.core.crypto.keystore

import com.aether.core.common.dispatchers.SingleAetherDispatchers
import com.aether.core.crypto.KeyStoreFailureException
import java.io.File
import java.nio.file.Files
import java.security.SecureRandom
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.api.io.TempDir

class SecureBlobStoreTest {
    @TempDir
    lateinit var dir: File

    private val key = ByteArray(32).also { SecureRandom().nextBytes(it) }
    private val dispatchers = SingleAetherDispatchers(Dispatchers.IO)

    private fun store() = EncryptedFileBlobStore(dir, AesGcmKeyWrapper(key), dispatchers)

    @Test
    fun `round trip survives a new instance and is not plaintext on disk`() = runBlocking {
        val secret = "identity-private-key-material".toByteArray()
        store().write("identity.v1", secret)
        assertArrayEquals(secret, store().read("identity.v1"))
        val raw = File(dir, "identity.v1").readBytes()
        assertFalse(String(raw, Charsets.ISO_8859_1).contains("identity-private"))
        assertNull(store().read("missing"))
    }

    @Test
    fun `bit flip on disk is rejected`() = runBlocking {
        store().write("blob", ByteArray(64) { it.toByte() })
        val f = File(dir, "blob")
        val raw = f.readBytes()
        raw[raw.size / 2] = (raw[raw.size / 2].toInt() xor 1).toByte()
        f.writeBytes(raw)
        assertThrows<KeyStoreFailureException> { runBlocking { store().read("blob") } }
        Unit
    }

    @Test
    fun `swapping files between names is detected via associated data`() = runBlocking {
        store().write("a", byteArrayOf(1))
        store().write("b", byteArrayOf(2))
        Files.copy(File(dir, "a").toPath(), File(dir, "b").toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING)
        assertThrows<KeyStoreFailureException> { runBlocking { store().read("b") } }
        Unit
    }

    @Test
    fun `wrong master key fails`() = runBlocking {
        store().write("x", byteArrayOf(9, 9))
        val other = EncryptedFileBlobStore(dir, AesGcmKeyWrapper(ByteArray(32)), dispatchers)
        assertThrows<KeyStoreFailureException> { runBlocking { other.read("x") } }
        Unit
    }

    @Test
    fun `list delete and no temp files remain`() = runBlocking {
        val s = store()
        s.write("session.1", byteArrayOf(1))
        s.write("session.2", byteArrayOf(2))
        s.write("other", byteArrayOf(3))
        assertEquals(listOf("session.1", "session.2"), s.list("session."))
        s.delete("session.1")
        assertEquals(listOf("session.2"), s.list("session."))
        assertTrue(dir.listFiles().orEmpty().none { it.name.endsWith(".tmp") })
    }

    @Test
    fun `invalid names are refused`() {
        assertThrows<IllegalArgumentException> { runBlocking { store().write("../escape", byteArrayOf()) } }
    }

    @Test
    fun `passphrase is 256-bit, stable and generated once under concurrency`() = runBlocking {
        val s = store()
        val provider = WrappedDatabasePassphraseProvider(s)
        val results = (1..16).map { async(Dispatchers.Default) { provider.passphrase() } }.awaitAll()
        results.forEach { assertArrayEquals(results[0], it) }
        assertEquals(32, results[0].size)
        val reopened = WrappedDatabasePassphraseProvider(store())
        assertArrayEquals(results[0], reopened.passphrase())
        // Caller-wiping its copy must not affect the stored passphrase.
        results[0].fill(0)
        assertFalse(reopened.passphrase().all { it == 0.toByte() })
    }

    @Test
    fun `aes gcm wrapper binds associated data`() {
        val w = AesGcmKeyWrapper(key)
        val blob = w.wrap(byteArrayOf(1, 2, 3), "slot-a".toByteArray())
        assertArrayEquals(byteArrayOf(1, 2, 3), w.unwrap(blob, "slot-a".toByteArray()))
        assertThrows<KeyStoreFailureException> { w.unwrap(blob, "slot-b".toByteArray()) }
        assertThrows<KeyStoreFailureException> { w.unwrap(byteArrayOf(1, 2), "slot-a".toByteArray()) }
    }
}
