package com.aether.core.crypto.identity

import app.cash.turbine.test
import com.aether.core.common.dispatchers.SingleAetherDispatchers
import com.aether.core.common.time.FakeClock
import com.aether.core.crypto.InvalidKeyException
import com.aether.core.crypto.InvalidPreKeyException
import com.aether.core.crypto.keystore.AesGcmKeyWrapper
import com.aether.core.crypto.keystore.EncryptedFileBlobStore
import java.io.File
import java.security.SecureRandom
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.api.io.TempDir

class IdentityStoreTest {
    @TempDir
    lateinit var dir: File

    private val clock = FakeClock()
    private val masterKey = ByteArray(32).also { SecureRandom().nextBytes(it) }
    private fun blobs() = EncryptedFileBlobStore(dir, AesGcmKeyWrapper(masterKey), SingleAetherDispatchers(Dispatchers.IO))

    @Test
    fun `bootstrap creates identity, signed prekey, 100 one-time and 100 PQ prekeys plus last resort`() = runBlocking {
        val ids = PersistentIdentityStore(blobs(), clock)
        val pks = PersistentPreKeyStore(blobs())
        val generated = LocalKeyBootstrapper(ids, pks, clock).bootstrap()
        val identity = ids.getIdentityKeyPair()
        assertEquals(100, generated.oneTimePreKeys.size)
        assertEquals(100, generated.kyberPreKeys.size)
        assertEquals(100, pks.oneTimePreKeyCount())
        assertEquals(101, pks.loadKyberPreKeys().size)
        generated.signedPreKey!!.verify(identity.publicKey)
        generated.kyberPreKeys.forEach { it.verify(identity.publicKey) }
        assertTrue(generated.lastResortKyberPreKey!!.lastResort)
        assertEquals(100, generated.oneTimePreKeys.map { it.id }.toSet().size)
        assertTrue(ids.getLocalRegistrationId() in 1..16380)
    }

    @Test
    fun `identity and prekeys persist across instances and are encrypted at rest`() = runBlocking {
        val ids = PersistentIdentityStore(blobs(), clock)
        val pks = PersistentPreKeyStore(blobs())
        val generated = LocalKeyBootstrapper(ids, pks, clock).bootstrap(oneTimeCount = 5)
        val pub = ids.getIdentityKeyPair().publicKey
        val reopened = PersistentIdentityStore(blobs(), clock)
        assertEquals(pub, reopened.getIdentityKeyPair().publicKey)
        assertEquals(ids.getLocalRegistrationId(), reopened.getLocalRegistrationId())
        val opk = generated.oneTimePreKeys.first()
        assertArrayEquals(opk.keyPair.privateKey, PersistentPreKeyStore(blobs()).loadOneTimePreKey(opk.id).keyPair.privateKey)
        val allDisk = dir.listFiles()!!.map { it.readBytes() }
        val secret = generated.signedPreKey!!.keyPair.privateKey
        assertFalse(allDisk.any { containsSubArray(it, secret) }, "signed prekey private key found in plaintext on disk")
        assertFalse(allDisk.any { containsSubArray(it, opk.keyPair.privateKey) })
    }

    @Test
    fun `create local identity is idempotent`() = runTest {
        val ids = PersistentIdentityStore.inMemory(clock)
        assertFalse(ids.hasLocalIdentity())
        val a = ids.createLocalIdentity()
        val b = ids.createLocalIdentity()
        assertEquals(a.publicKey, b.publicKey)
        assertTrue(ids.hasLocalIdentity())
    }

    @Test
    fun `one-time prekeys are consumed and kyber last resort survives use`() = runTest {
        val ids = PersistentIdentityStore.inMemory(clock)
        val pks = PersistentPreKeyStore.inMemory()
        val gen = LocalKeyBootstrapper(ids, pks, clock).bootstrap(oneTimeCount = 3)
        val opkId = gen.oneTimePreKeys[0].id
        pks.removeOneTimePreKey(opkId)
        assertThrows<InvalidPreKeyException> { runBlocking { pks.loadOneTimePreKey(opkId) } }
        assertEquals(2, pks.oneTimePreKeyCount())
        val oneTimeKyber = gen.kyberPreKeys[0].id
        pks.markKyberPreKeyUsed(oneTimeKyber)
        assertThrows<InvalidPreKeyException> { runBlocking { pks.loadKyberPreKey(oneTimeKyber) } }
        val lastResort = gen.lastResortKyberPreKey!!.id
        pks.markKyberPreKeyUsed(lastResort)
        assertTrue(pks.loadKyberPreKey(lastResort).lastResort)
    }

    @Test
    fun `trust on first use and changed identity events`() = runTest {
        val ids = PersistentIdentityStore.inMemory(clock)
        val bob = ProtocolAddress("bob-uuid", 1)
        val k1 = IdentityKeyPair.generate(SecureRandom()).publicKey
        val k2 = IdentityKeyPair.generate(SecureRandom()).publicKey
        assertTrue(ids.isTrustedIdentity(bob, k1, Direction.SENDING))
        assertEquals(IdentityChange.NEW, ids.saveIdentity(bob, k1))
        assertEquals(IdentityChange.UNCHANGED, ids.saveIdentity(bob, k1))
        assertFalse(ids.isTrustedIdentity(bob, k2, Direction.SENDING))
        ids.setVerified(bob, k1, true)
        ids.identityChanges.test {
            assertEquals(IdentityChange.REPLACED, ids.saveIdentity(bob, k2))
            val event = awaitItem()
            assertTrue(event.wasVerified)
            assertEquals(k2, event.current)
        }
        // A previously verified identity that changed is blocked for sending until approved.
        assertFalse(ids.isTrustedIdentity(bob, k2, Direction.SENDING))
        assertTrue(ids.isTrustedIdentity(bob, k2, Direction.RECEIVING))
        ids.approve(bob, k2)
        assertTrue(ids.isTrustedIdentity(bob, k2, Direction.SENDING))
        assertEquals(VerificationStatus.UNVERIFIED, ids.getIdentity(bob)!!.status)
    }

    @Test
    fun `identity key pair serialization detects mismatched halves`() {
        val a = IdentityKeyPair.generate(SecureRandom())
        val b = IdentityKeyPair.generate(SecureRandom())
        assertEquals(a.publicKey, IdentityKeyPair.deserialize(a.serialize()).publicKey)
        val forged = a.serialize().also { bytes -> b.serialize().copyInto(bytes, 1 + 65, 1 + 65, 1 + 65 + 32) }
        assertThrows<InvalidKeyException> { IdentityKeyPair.deserialize(forged) }
        assertTrue(a.toString().contains("[REDACTED]"))
    }

    @Test
    fun `prekey id allocation wraps within 24-bit space`() = runTest {
        assertEquals(1, PreKeyGenerator.wrapId(PreKeyGenerator.MAX_ID + 1))
        assertEquals(PreKeyGenerator.MAX_ID, PreKeyGenerator.wrapId(PreKeyGenerator.MAX_ID))
        val pks = PersistentPreKeyStore.inMemory()
        val first = pks.allocateIds(PreKeyStore.IdSpace.ONE_TIME, 100)
        val second = pks.allocateIds(PreKeyStore.IdSpace.ONE_TIME, 1)
        assertEquals(PreKeyGenerator.wrapId(first + 100), second)
    }

    private fun containsSubArray(haystack: ByteArray, needle: ByteArray): Boolean =
        (0..haystack.size - needle.size).any { i -> needle.indices.all { haystack[i + it] == needle[it] } }
}
