package com.aether.core.crypto.ratchet

import com.aether.core.crypto.DuplicateMessageException
import com.aether.core.crypto.InvalidMessageException
import com.aether.core.crypto.NoSessionException
import com.aether.core.crypto.primitives.CryptoRandom
import com.aether.core.crypto.primitives.X25519
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource

class DoubleRatchetTest {
    private val ratchet = DoubleRatchet()
    private val ad = "AD".toByteArray()

    /** Holds both parties' states and routes messages, persisting through serialize() on each step. */
    inner class Pair(he: Boolean) {
        var alice: RatchetState
        var bob: RatchetState

        init {
            val sk = CryptoRandom.bytes(32)
            val bobKp = X25519.generateKeyPair()
            if (he) {
                val hka = CryptoRandom.bytes(32)
                val nhkb = CryptoRandom.bytes(32)
                alice = ratchet.initAliceHE(sk, bobKp.publicKey, hka, nhkb)
                bob = ratchet.initBobHE(sk, bobKp, hka, nhkb)
            } else {
                alice = ratchet.initAlice(sk, bobKp.publicKey)
                bob = ratchet.initBob(sk, bobKp)
            }
        }

        fun aliceSends(text: String): ByteArray = ratchet.encrypt(alice, text.toByteArray(), ad).also { alice = reload(it.state) }.output
        fun bobSends(text: String): ByteArray = ratchet.encrypt(bob, text.toByteArray(), ad).also { bob = reload(it.state) }.output
        fun bobReceives(msg: ByteArray): String = String(ratchet.decrypt(bob, msg, ad).also { bob = reload(it.state) }.output)
        fun aliceReceives(msg: ByteArray): String = String(ratchet.decrypt(alice, msg, ad).also { alice = reload(it.state) }.output)

        private fun reload(s: RatchetState) = RatchetState.deserialize(s.serialize())
    }

    @ParameterizedTest
    @ValueSource(booleans = [false, true])
    fun `ping pong conversation with DH ratchet steps`(he: Boolean) {
        val p = Pair(he)
        repeat(5) { round ->
            assertEquals("a$round", p.bobReceives(p.aliceSends("a$round")))
            assertEquals("a$round-2", p.bobReceives(p.aliceSends("a$round-2")))
            assertEquals("b$round", p.aliceReceives(p.bobSends("b$round")))
        }
    }

    @ParameterizedTest
    @ValueSource(booleans = [false, true])
    fun `bob cannot send before receiving`(he: Boolean) {
        val p = Pair(he)
        assertThrows<NoSessionException> { p.bobSends("x") }
    }

    @ParameterizedTest
    @ValueSource(booleans = [false, true])
    fun `out of order across chains uses skipped keys`(he: Boolean) {
        val p = Pair(he)
        val a1 = p.aliceSends("a1")
        val a2 = p.aliceSends("a2")
        val a3 = p.aliceSends("a3")
        assertEquals("a3", p.bobReceives(a3))
        assertEquals(2, p.bob.skippedKeyCount)
        assertEquals("b1", p.aliceReceives(p.bobSends("b1")))
        val a4 = p.aliceSends("a4")
        assertEquals("a4", p.bobReceives(a4))
        assertEquals("a1", p.bobReceives(a1))
        assertEquals("a2", p.bobReceives(a2))
        assertEquals(0, p.bob.skippedKeyCount)
    }

    @ParameterizedTest
    @ValueSource(booleans = [false, true])
    fun `replay is rejected as duplicate`(he: Boolean) {
        val p = Pair(he)
        val a1 = p.aliceSends("a1")
        val a2 = p.aliceSends("a2")
        p.bobReceives(a1)
        p.bobReceives(a2)
        assertThrows<DuplicateMessageException> { p.bobReceives(a1) }
    }

    @ParameterizedTest
    @ValueSource(booleans = [false, true])
    fun `tampering is rejected and leaves state usable`(he: Boolean) {
        val p = Pair(he)
        val a1 = p.aliceSends("a1")
        val before = p.bob.serialize()
        for (i in a1.indices step 7) {
            val bad = a1.copyOf().also { it[i] = (it[i].toInt() xor 0x04).toByte() }
            assertThrows<InvalidMessageException> { p.bobReceives(bad) }
            assertArrayEquals(before, p.bob.serialize())
        }
        assertEquals("a1", p.bobReceives(a1))
        assertThrows<InvalidMessageException> { ratchet.decrypt(p.alice, p.bobSends("x"), "other-ad".toByteArray()) }
    }

    @ParameterizedTest
    @ValueSource(booleans = [false, true])
    fun `more than MAX_SKIP missing messages is refused`(he: Boolean) {
        val p = Pair(he)
        repeat(DoubleRatchet.MAX_SKIP + 1) { p.aliceSends("drop") }
        val last = p.aliceSends("last")
        assertThrows<InvalidMessageException> { p.bobReceives(last) }
    }

    @ParameterizedTest
    @ValueSource(booleans = [false, true])
    fun `exactly MAX_SKIP gap is accepted and the cache stays bounded`(he: Boolean) {
        val p = Pair(he)
        val first = p.aliceSends("first")
        repeat(DoubleRatchet.MAX_SKIP - 1) { p.aliceSends("skip") }
        assertEquals("tail", p.bobReceives(p.aliceSends("tail")))
        assertEquals(DoubleRatchet.MAX_SKIP, p.bob.skippedKeyCount)
        assertEquals("b", p.aliceReceives(p.bobSends("b")))
        repeat(5) { p.aliceSends("skip2") }
        p.bobReceives(p.aliceSends("tail2"))
        assertTrue(p.bob.skippedKeyCount <= DoubleRatchet.MAX_SKIPPED_TOTAL)
        // The oldest keys (including "first") were evicted.
        assertThrows<InvalidMessageException> { p.bobReceives(first) }
    }

    @org.junit.jupiter.api.Test
    fun `header encryption hides ratchet keys and counters`() {
        val p = Pair(true)
        val m1 = p.aliceSends("same")
        val m2 = p.aliceSends("same")
        val ratchetKey = p.alice.localRatchetKey
        assertFalse(containsSub(m1, ratchetKey))
        assertFalse(containsSub(m2, ratchetKey))
        assertEquals(m1.size, m2.size)
        val plain = Pair(false)
        assertTrue(containsSub(plain.aliceSends("x"), plain.alice.localRatchetKey))
    }

    @org.junit.jupiter.api.Test
    fun `mode mismatch is rejected`() {
        val he = Pair(true)
        val plain = Pair(false)
        assertThrows<InvalidMessageException> { plain.bobReceives(he.aliceSends("x")) }
    }

    private fun containsSub(h: ByteArray, n: ByteArray) = (0..h.size - n.size).any { i -> n.indices.all { h[i + it] == n[it] } }
}
