package com.aether.core.crypto.sealed

import com.aether.core.crypto.InvalidMessageException
import com.aether.core.crypto.primitives.Ed25519
import com.aether.core.crypto.testing.TestParty
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows

class SealedSenderTest {
    private val trustRoot = Ed25519.generateKeyPair()
    private val serverKey = Ed25519.generateKeyPair()
    private val serverCert = ServerCertificate.issue(trustRoot.privateKey, 1, serverKey.publicKey)
    private val alice = TestParty("alice-uuid")
    private val bob = TestParty("bob-uuid")
    private val now = alice.clock.nowMillis()

    private fun certFor(party: TestParty, expires: Long = now + 86_400_000) =
        SenderCertificate.issue(serverKey.privateKey, serverCert, party.name, party.deviceId, party.identity.publicKey, expires)

    private fun cipher(party: TestParty) = SealedSessionCipher(party.identityStore, party.sessions, trustRoot.publicKey, party.clock)

    @Test
    fun `sealed round trip reveals the sender only to the recipient`() = runTest {
        alice.startSessionWith(bob)
        val envelope = cipher(alice).encrypt(bob.address, certFor(alice), "secret meeting".toByteArray())
        val visible = String(envelope, Charsets.ISO_8859_1)
        assertFalse(visible.contains("alice-uuid"))
        assertFalse(containsSub(envelope, alice.identity.publicKey.serialize()))
        val result = cipher(bob).decrypt(envelope)
        assertEquals("secret meeting", String(result.plaintext))
        assertEquals(alice.address, result.sender)
        assertEquals(alice.identity.publicKey, result.senderIdentity)
        // Reply path keeps working (session layer unaffected).
        val reply = cipher(bob).encrypt(alice.address, certFor(bob), "ack".toByteArray())
        assertEquals("ack", String(cipher(alice).decrypt(reply).plaintext))
    }

    @Test
    fun `expired or foreign-root certificates are rejected`() = runTest {
        alice.startSessionWith(bob)
        val expired = cipher(alice).encrypt(bob.address, certFor(alice, expires = now - 1), "x".toByteArray())
        assertThrows<InvalidMessageException> { runBlocking { cipher(bob).decrypt(expired) } }
        val rogueRoot = Ed25519.generateKeyPair()
        val rogueServer = ServerCertificate.issue(rogueRoot.privateKey, 1, serverKey.publicKey)
        val rogueCert = SenderCertificate.issue(serverKey.privateKey, rogueServer, "alice-uuid", 1, alice.identity.publicKey, now + 1000)
        val forged = cipher(alice).encrypt(bob.address, rogueCert, "x".toByteArray())
        assertThrows<InvalidMessageException> { runBlocking { cipher(bob).decrypt(forged) } }
    }

    @Test
    fun `a certificate for another identity cannot be used to impersonate`() = runTest {
        val mallory = TestParty("mallory")
        mallory.startSessionWith(bob)
        // Mallory presents a valid certificate issued to alice.
        val envelope = cipher(mallory).encrypt(bob.address, certFor(alice), "i am alice".toByteArray())
        assertThrows<InvalidMessageException> { runBlocking { cipher(bob).decrypt(envelope) } }
    }

    @Test
    fun `bit flips anywhere in the envelope are rejected`() = runTest {
        alice.startSessionWith(bob)
        val envelope = cipher(alice).encrypt(bob.address, certFor(alice), "hello".toByteArray())
        for (i in envelope.indices step 97) {
            val bad = envelope.copyOf().also { it[i] = (it[i].toInt() xor 0x10).toByte() }
            assertThrows<Exception> { runBlocking { cipher(bob).decrypt(bad) } }
        }
        assertEquals("hello", String(cipher(bob).decrypt(envelope).plaintext))
    }

    private fun containsSub(h: ByteArray, n: ByteArray) = (0..h.size - n.size).any { i -> n.indices.all { h[i + it] == n[it] } }
}
