package com.aether.core.crypto.discovery

import com.aether.core.crypto.MalformedDataException
import java.math.BigInteger
import java.security.SecureRandom
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows

class DiscoveryOprfTest {
    private fun hex(s: String) = s.chunked(2).map { it.toInt(16).toByte() }.toByteArray()

    private fun ByteArray.hex() = joinToString("") { "%02x".format(it) }

    // Pinned by backend/internal/directory/discovery_test.go TestCrossLanguageVectors (OPRF key from "test-pepper").
    private val number = "+447400123456"
    private val serverScalar = BigInteger(1, hex("8d49956a6e383415dda119965c7bb7d111825fdde4b75bc52a75f3f035de7c10"))
    private val goPoint = "04dede15bc12541459f1bdab57753d8a6c00a4af6e31d1f8eb8c059484d6ccd9e9" +
        "07870aac22e293a9e6d7c13d32a79a0529a5fc5d695a04c9eaf3bdc056ddeaf0"
    private val goTag = "f0d599473a011ed50405da73553dbbe19c5d8bdda78ba9db65b6147d0ed9a2e7"

    @Test
    fun `hash to curve and bucket match the gateway`() {
        assertEquals(goPoint, DiscoveryOprf.hashToCurve(number).getEncoded(false).hex())
        assertEquals(30166, DiscoveryOprf.bucket(number))
    }

    @Test
    fun `a blinded evaluation unblinds to the gateway's stored tag`() {
        val random = SecureRandom.getInstance("SHA1PRNG").apply { setSeed(42L) }
        repeat(5) {
            val blinded = DiscoveryOprf.blind(number, random)
            assertEquals(33, blinded.point.size)
            val tag = blinded.tag(DiscoveryOprf.evaluate(serverScalar, blinded.point))
            assertEquals(goTag, tag.hex())
        }
    }

    @Test
    fun `blinding hides the number and differs on every query`() {
        val a = DiscoveryOprf.blind(number)
        val b = DiscoveryOprf.blind(number)
        assertFalse(a.point.contentEquals(b.point))
        val unblinded = DiscoveryOprf.hashToCurve(number).getEncoded(true)
        assertFalse(a.point.contentEquals(unblinded))
        assertEquals("Blinded(bucket=30166)", a.toString())
    }

    @Test
    fun `different numbers yield different tags`() {
        val other = DiscoveryOprf.blind("+447400123457")
        val tag = other.tag(DiscoveryOprf.evaluate(serverScalar, other.point))
        assertFalse(tag.contentEquals(hex(goTag)))
        assertArrayEquals(tag, other.tag(DiscoveryOprf.evaluate(serverScalar, other.point)))
    }

    @Test
    fun `malformed evaluations are rejected`() {
        val blinded = DiscoveryOprf.blind(number)
        assertThrows<MalformedDataException> { blinded.tag(ByteArray(31)) }
        assertThrows<MalformedDataException> { blinded.tag(ByteArray(32) { 0xFF.toByte() }) }
    }
}
