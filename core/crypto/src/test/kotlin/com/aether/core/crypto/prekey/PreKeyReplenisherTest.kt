package com.aether.core.crypto.prekey

import com.aether.core.common.time.FakeClock
import com.aether.core.crypto.identity.IdentityKey
import com.aether.core.crypto.identity.KeyEncoding
import com.aether.core.crypto.identity.PersistentIdentityStore
import com.aether.core.crypto.identity.PersistentPreKeyStore
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows

class PreKeyReplenisherTest {
    private val clock = FakeClock()
    private val identities = PersistentIdentityStore.inMemory(clock)
    private val preKeys = PersistentPreKeyStore.inMemory()
    private val server = FakePreKeyServer()
    private val replenisher = PreKeyReplenisher(identities, preKeys, server, clock)

    @Test
    fun `first run generates signs and uploads a full batch`() = runTest {
        val outcome = replenisher.replenishIfNeeded()
        assertEquals(100, outcome.uploadedOneTimeKeys)
        assertEquals(100, outcome.uploadedKyberKeys)
        assertTrue(outcome.rotatedSignedPreKey)
        val identity: IdentityKey = identities.getIdentityKeyPair().publicKey
        val spk = server.signed!!
        assertTrue(identity.verify(KeyEncoding.x25519(spk.publicKey), spk.signature))
        server.kyber.values.forEach { assertTrue(identity.verify(KeyEncoding.mlKem768(it.publicKey), it.signature)) }
        assertTrue(identity.verify(KeyEncoding.mlKem768(server.lastResort!!.publicKey), server.lastResort!!.signature))
        assertEquals(100, preKeys.oneTimePreKeyCount())
    }

    @Test
    fun `no work when stocked and fresh`() = runTest {
        replenisher.replenishIfNeeded()
        server.consume(75)
        assertFalse(replenisher.replenishIfNeeded().didWork)
    }

    @Test
    fun `refills when server count drops below 25`() = runTest {
        replenisher.replenishIfNeeded()
        server.consume(76)
        val outcome = replenisher.replenishIfNeeded()
        assertEquals(100, outcome.uploadedOneTimeKeys)
        assertEquals(124, server.oneTime.size)
        assertFalse(outcome.rotatedSignedPreKey)
    }

    @Test
    fun `rotates signed prekey after 7 days and prunes retired keys after the grace period`() = runTest {
        replenisher.replenishIfNeeded()
        val firstSpk = server.signed!!.id
        clock.advanceBy(TimeUnit.DAYS.toMillis(7) + 1)
        val outcome = replenisher.replenishIfNeeded()
        assertTrue(outcome.rotatedSignedPreKey)
        assertNotEquals(firstSpk, server.signed!!.id)
        // Old SPK kept for delayed PreKey messages.
        assertEquals(2, preKeys.loadSignedPreKeys().size)
        repeat(5) {
            clock.advanceBy(TimeUnit.DAYS.toMillis(7) + 1)
            replenisher.replenishIfNeeded()
        }
        val remaining = preKeys.loadSignedPreKeys()
        assertTrue(remaining.size in 2..6)
        assertTrue(remaining.none { it.id == firstSpk })
        assertTrue(preKeys.loadKyberPreKeys().count { it.lastResort } <= 6)
    }

    @Test
    fun `re-uploads the signed prekey if the server lost it`() = runTest {
        replenisher.replenishIfNeeded()
        server.signed = null
        val outcome = replenisher.replenishIfNeeded()
        assertFalse(outcome.rotatedSignedPreKey)
        assertEquals(preKeys.loadSignedPreKeys().single().id, server.signed!!.id)
    }

    @Test
    fun `failed upload rolls back locally generated private keys`() = runTest {
        server.failUploads = true
        assertThrows<IOException> { runBlocking { replenisher.replenishIfNeeded() } }
        assertEquals(0, preKeys.oneTimePreKeyCount())
        assertEquals(0, preKeys.loadKyberPreKeys().size)
        assertEquals(0, preKeys.loadSignedPreKeys().size)
        server.failUploads = false
        assertEquals(100, replenisher.replenishIfNeeded().uploadedOneTimeKeys)
    }
}
