package com.aether.core.crypto.session

import com.aether.core.crypto.DuplicateMessageException
import com.aether.core.crypto.InvalidMessageException
import com.aether.core.crypto.InvalidPreKeyException
import com.aether.core.crypto.NoSessionException
import com.aether.core.crypto.UntrustedIdentityException
import com.aether.core.crypto.identity.IdentityKeyPair
import com.aether.core.crypto.testing.TestParty
import java.security.SecureRandom
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows

class SessionManagerTest {
    private val alice = TestParty("alice")
    private val bob = TestParty("bob")

    @Test
    fun `offline bootstrap then conversation`() = runTest {
        alice.startSessionWith(bob)
        val first = alice.sessions.encrypt(bob.address, "hi bob".toByteArray())
        assertTrue(first is CiphertextMessage.PreKey)
        val opksBefore = bob.preKeyStore.oneTimePreKeyCount()
        assertEquals("hi bob", String(bob.sessions.decrypt(alice.address, first.serialize())))
        assertEquals(opksBefore - 1, bob.preKeyStore.oneTimePreKeyCount())
        // Until bob replies alice keeps sending PreKey messages.
        val second = alice.sessions.encrypt(bob.address, "again".toByteArray())
        assertTrue(second is CiphertextMessage.PreKey)
        assertEquals("again", String(bob.sessions.decrypt(alice.address, second.serialize())))
        val reply = bob.sessions.encrypt(alice.address, "hey alice".toByteArray())
        assertTrue(reply is CiphertextMessage.Whisper)
        assertEquals("hey alice", String(alice.sessions.decrypt(bob.address, reply.serialize())))
        assertTrue(alice.sessions.encrypt(bob.address, "now whisper".toByteArray()) is CiphertextMessage.Whisper)
    }

    @Test
    fun `consumed one-time prekey cannot bootstrap a second session`() = runTest {
        val bundle = bob.bundle()
        alice.sessions.processPreKeyBundle(bob.address, bundle)
        val carol = TestParty("carol")
        carol.sessions.processPreKeyBundle(bob.address, bundle)
        bob.sessions.decrypt(alice.address, alice.sessions.encrypt(bob.address, "a".toByteArray()).serialize())
        val fromCarol = carol.sessions.encrypt(bob.address, "c".toByteArray())
        assertThrows<InvalidPreKeyException> { runBlocking { bob.sessions.decrypt(carol.address, fromCarol.serialize()) } }
    }

    @Test
    fun `no session and duplicate handling`() = runTest {
        assertThrows<NoSessionException> { runBlocking { alice.sessions.encrypt(bob.address, byteArrayOf(1)) } }
        alice.startSessionWith(bob)
        val m = alice.sessions.encrypt(bob.address, "x".toByteArray()).serialize()
        bob.sessions.decrypt(alice.address, m)
        val reply = bob.sessions.encrypt(alice.address, "y".toByteArray()).serialize()
        alice.sessions.decrypt(bob.address, reply)
        assertThrows<DuplicateMessageException> { runBlocking { alice.sessions.decrypt(bob.address, reply) } }
        assertThrows<InvalidMessageException> { runBlocking { alice.sessions.decrypt(bob.address, byteArrayOf(9, 9)) } }
    }

    @Test
    fun `identity change of a verified contact blocks sending until approved`() = runTest {
        alice.startSessionWith(bob)
        alice.identityStore.setVerified(bob.address, bob.identity.publicKey, true)
        // Bob reinstalls: same address, new identity.
        val bob2 = TestParty("bob")
        assertThrows<UntrustedIdentityException> { runBlocking { alice.startSessionWith(bob2) } }
        alice.identityStore.approve(bob2.address, bob2.identity.publicKey)
        alice.startSessionWith(bob2)
        val m = alice.sessions.encrypt(bob2.address, "ok".toByteArray())
        assertEquals("ok", String(bob2.sessions.decrypt(alice.address, m.serialize())))
    }

    @Test
    fun `simultaneous initiation converges via archived sessions`() = runTest {
        alice.startSessionWith(bob)
        bob.startSessionWith(alice)
        val a1 = alice.sessions.encrypt(bob.address, "from alice".toByteArray()).serialize()
        val b1 = bob.sessions.encrypt(alice.address, "from bob".toByteArray()).serialize()
        assertEquals("from alice", String(bob.sessions.decrypt(alice.address, a1)))
        assertEquals("from bob", String(alice.sessions.decrypt(bob.address, b1)))
        // Both now continue on alice's session (bob replies on what alice created).
        val b2 = bob.sessions.encrypt(alice.address, "reply".toByteArray()).serialize()
        assertEquals("reply", String(alice.sessions.decrypt(bob.address, b2)))
        val a2 = alice.sessions.encrypt(bob.address, "again".toByteArray()).serialize()
        assertEquals("again", String(bob.sessions.decrypt(alice.address, a2)))
    }

    @Test
    fun `concurrent decrypt and encrypt never corrupt chain indices`() = runBlocking {
        alice.startSessionWith(bob)
        bob.sessions.decrypt(alice.address, alice.sessions.encrypt(bob.address, "init".toByteArray()).serialize())
        alice.sessions.decrypt(bob.address, bob.sessions.encrypt(alice.address, "ack".toByteArray()).serialize())
        // 200 messages encrypted concurrently by alice...
        val encrypted = (0 until 200).map { i ->
            async(Dispatchers.Default) { i to alice.sessions.encrypt(bob.address, "m$i".toByteArray()).serialize() }
        }.awaitAll()
        // ...and decrypted concurrently (and shuffled) by bob while bob also sends.
        val decrypted = encrypted.shuffled(java.util.Random(42)).map { (i, msg) ->
            async(Dispatchers.Default) { i to String(bob.sessions.decrypt(alice.address, msg)) }
        } + (0 until 50).map { j ->
            async(Dispatchers.Default) {
                bob.sessions.encrypt(alice.address, "b$j".toByteArray())
                -1 - j to ""
            }
        }
        val results = decrypted.awaitAll().filter { it.first >= 0 }
        assertEquals(200, results.size)
        results.forEach { (i, text) -> assertEquals("m$i", text) }
        assertEquals(0, bob.sessionStore.loadSession(alice.address)!!.current.ratchet.skippedKeyCount)
    }

    @Test
    fun `session record survives serialization with archived states`() = runTest {
        alice.startSessionWith(bob)
        alice.startSessionWith(bob)
        val record = alice.sessionStore.loadSession(bob.address)!!
        assertEquals(1, record.archived.size)
        val copy = SessionRecord.deserialize(record.serialize())
        assertEquals(record.current.remoteIdentity, copy.current.remoteIdentity)
        assertEquals(listOf(1), alice.sessionStore.deviceIds("bob"))
        IdentityKeyPair.generate(SecureRandom())
    }
}
