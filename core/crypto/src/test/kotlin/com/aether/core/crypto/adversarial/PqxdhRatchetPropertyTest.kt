package com.aether.core.crypto.adversarial

import com.aether.core.crypto.primitives.CryptoRandom
import com.aether.core.crypto.primitives.X25519
import com.aether.core.crypto.ratchet.DoubleRatchet
import com.aether.core.crypto.ratchet.RatchetState
import com.aether.core.crypto.session.CiphertextMessage
import com.aether.core.crypto.testing.TestParty
import kotlin.random.Random
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource

/** Phase 059 — property-style interoperability and out-of-order delivery tests. */
class PqxdhRatchetPropertyTest {
    @ParameterizedTest
    @ValueSource(ints = [1, 2, 3, 4, 5, 6, 7, 8])
    fun `PQXDH interop between independent Alice and Bob for random prekey availability`(seed: Int) = runTest {
        val rnd = Random(seed)
        val alice = TestParty("alice-$seed", oneTimeCount = rnd.nextInt(1, 4))
        val bob = TestParty("bob-$seed", oneTimeCount = rnd.nextInt(1, 4))
        // Odd seeds exercise the no-one-time-prekey path (all OPKs exhausted on the server).
        val allOpkIds = bob.preKeyStore.loadOneTimePreKeys().map { it.id }.toSet()
        val bundle = bob.bundle(exclude = if (seed % 2 == 1) allOpkIds else emptySet())
        assertEquals(seed % 2 == 1, bundle.oneTimePreKey == null)
        alice.sessions.processPreKeyBundle(bob.address, bundle)
        val payload = rnd.nextBytes(rnd.nextInt(0, 2048))
        val first = alice.sessions.encrypt(bob.address, payload)
        assertTrue(first is CiphertextMessage.PreKey)
        assertTrue(payload.contentEquals(bob.sessions.decrypt(alice.address, first.serialize())))
        // Bidirectional conversation of random length with random sender choice.
        repeat(rnd.nextInt(5, 40)) {
            val (from, to) = if (rnd.nextBoolean()) alice to bob else bob to alice
            val msg = rnd.nextBytes(rnd.nextInt(1, 300))
            assertTrue(msg.contentEquals(to.sessions.decrypt(from.address, from.sessions.encrypt(to.address, msg).serialize())))
        }
    }

    @ParameterizedTest
    @ValueSource(ints = [11, 12, 13, 14, 15])
    fun `100 shuffled out-of-order session messages all decrypt exactly once`(seed: Int) = runTest {
        val rnd = Random(seed)
        val alice = TestParty("a$seed")
        val bob = TestParty("b$seed")
        alice.startSessionWith(bob)
        bob.sessions.decrypt(alice.address, alice.sessions.encrypt(bob.address, "hello".toByteArray()).serialize())
        // 100 messages spread over several DH ratchet epochs (bob replies in between).
        val inFlight = mutableListOf<Pair<Int, ByteArray>>()
        for (i in 0 until 100) {
            inFlight += i to alice.sessions.encrypt(bob.address, "m$i".toByteArray()).serialize()
            if (i % 17 == 16) {
                alice.sessions.decrypt(bob.address, bob.sessions.encrypt(alice.address, "ack$i".toByteArray()).serialize())
            }
        }
        val seen = mutableSetOf<Int>()
        inFlight.shuffled(rnd).forEach { (i, wire) ->
            assertEquals("m$i", String(bob.sessions.decrypt(alice.address, wire)))
            assertTrue(seen.add(i))
        }
        assertEquals(100, seen.size)
    }

    @ParameterizedTest
    @ValueSource(booleans = [false, true])
    fun `raw ratchet decrypts 100 shuffled packets across epochs`(headerEncryption: Boolean) {
        val ratchet = DoubleRatchet()
        val sk = CryptoRandom.bytes(32)
        val bobKp = X25519.generateKeyPair()
        val hka = CryptoRandom.bytes(32)
        val nhkb = CryptoRandom.bytes(32)
        var alice: RatchetState = if (headerEncryption) {
            ratchet.initAliceHE(sk, bobKp.publicKey, hka, nhkb)
        } else {
            ratchet.initAlice(sk, bobKp.publicKey)
        }
        var bob: RatchetState = if (headerEncryption) ratchet.initBobHE(sk, bobKp, hka, nhkb) else ratchet.initBob(sk, bobKp)
        val ad = byteArrayOf(1)
        val first = ratchet.encrypt(alice, "x".toByteArray(), ad).also { alice = it.state }.output
        bob = ratchet.decrypt(bob, first, ad).state
        val packets = (0 until 100).map { i ->
            if (i % 25 == 24) {
                val r = ratchet.encrypt(bob, "r".toByteArray(), ad)
                bob = r.state
                alice = ratchet.decrypt(alice, r.output, ad).state
            }
            i to ratchet.encrypt(alice, "p$i".toByteArray(), ad).also { alice = it.state }.output
        }
        packets.shuffled(Random(99)).forEach { (i, p) ->
            val r = ratchet.decrypt(bob, p, ad)
            bob = r.state
            assertEquals("p$i", String(r.output))
        }
        assertEquals(0, bob.skippedKeyCount)
    }
}
