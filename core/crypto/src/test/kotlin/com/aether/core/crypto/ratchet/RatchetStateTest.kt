package com.aether.core.crypto.ratchet

import com.aether.core.crypto.primitives.CryptoRandom
import com.aether.core.crypto.primitives.X25519
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class RatchetStateTest {
    private val ratchet = DoubleRatchet()
    private val ad = "AD".toByteArray()

    @Test
    fun `a copy is independent of the original and of later destruction`() {
        val sk = CryptoRandom.bytes(32)
        val bobKeys = X25519.generateKeyPair()
        val alice = ratchet.initAlice(sk, bobKeys.publicKey)
        var bob = ratchet.initBob(sk, bobKeys)
        val first = ratchet.encrypt(alice, "one".toByteArray(), ad)
        val second = ratchet.encrypt(first.state, "two".toByteArray(), ad)
        bob = ratchet.decrypt(bob, second.output, ad).state
        assertEquals(1, bob.skippedKeyCount, "message one is pending as a skipped key")

        val snapshot = bob.copy()
        assertEquals(bob.receivingCounter, snapshot.receivingCounter)
        assertEquals(bob.previousCounter, snapshot.previousCounter)
        assertArrayEquals(bob.localRatchetKey, snapshot.localRatchetKey)
        assertArrayEquals(bob.serialize(), snapshot.serialize())

        bob.destroy()
        assertEquals(0, bob.skippedKeyCount)
        assertEquals(1, snapshot.skippedKeyCount)
        assertEquals("one", String(ratchet.decrypt(snapshot, first.output, ad).output))
    }

    @Test
    fun `toString exposes counters only`() {
        val sk = CryptoRandom.bytes(32)
        val bobKeys = X25519.generateKeyPair()
        val alice = ratchet.initAlice(sk, bobKeys.publicKey)
        assertTrue(alice.canSend)
        assertFalse(ratchet.initBob(sk, bobKeys).canSend)
        val sent = ratchet.encrypt(alice, "x".toByteArray(), ad).state
        assertEquals(1, sent.sendingCounter)
        assertEquals("RatchetState(he=false, ns=1, nr=0, pn=0, skipped=0)", sent.toString())
    }
}
