package com.aether.core.crypto.pqxdh

import com.aether.core.crypto.InvalidPreKeyException
import com.aether.core.crypto.InvalidSignatureException
import com.aether.core.crypto.identity.IdentityKeyPair
import com.aether.core.crypto.identity.PreKeyGenerator
import com.aether.core.crypto.util.ByteReader
import java.security.SecureRandom
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows

class PqxdhTest {
    private val random = SecureRandom()
    private val alice = IdentityKeyPair.generate(random)
    private val bob = IdentityKeyPair.generate(random)
    private val gen = PreKeyGenerator(random)
    private val spk = gen.signedPreKey(bob, 7, 0)
    private val opk = gen.oneTimePreKeys(40, 1).single()
    private val kpk = gen.kyberPreKey(bob, 9, 0, lastResort = false)

    private fun bundle(withOpk: Boolean = true) = PreKeyBundle(
        registrationId = 1234,
        deviceId = 1,
        identityKey = bob.publicKey,
        signedPreKeyId = spk.id,
        signedPreKey = spk.keyPair.publicKey,
        signedPreKeySignature = spk.signature,
        oneTimePreKeyId = if (withOpk) opk.id else null,
        oneTimePreKey = if (withOpk) opk.keyPair.publicKey else null,
        kyberPreKeyId = kpk.id,
        kyberPreKey = kpk.keyPair.publicKey,
        kyberPreKeySignature = kpk.signature,
    )

    @Test
    fun `alice and bob derive the same 32-byte secret and associated data`() {
        val a = Pqxdh.initiate(alice, bundle())
        val header = PqxdhHeader.read(ByteReader(a.header!!.serialize()))
        val b = Pqxdh.respond(bob, header, spk, opk, kpk)
        assertEquals(32, a.sharedSecret.size)
        assertArrayEquals(a.sharedSecret, b.sharedSecret)
        assertArrayEquals(a.associatedData, b.associatedData)
        assertArrayEquals(alice.publicKey.serialize() + bob.publicKey.serialize(), a.associatedData)
    }

    @Test
    fun `works without a one-time prekey`() {
        val a = Pqxdh.initiate(alice, bundle(withOpk = false))
        val b = Pqxdh.respond(bob, a.header!!, spk, null, kpk)
        assertArrayEquals(a.sharedSecret, b.sharedSecret)
        assertThrows<InvalidPreKeyException> { Pqxdh.respond(bob, a.header!!, spk, opk, kpk) }
    }

    @Test
    fun `every handshake is fresh`() {
        assertFalse(Pqxdh.initiate(alice, bundle()).sharedSecret.contentEquals(Pqxdh.initiate(alice, bundle()).sharedSecret))
    }

    @Test
    fun `forged signed prekey or kyber prekey signature is rejected`() {
        val b = bundle()
        val forgedSpk = PreKeyBundle(
            b.registrationId, b.deviceId, b.identityKey, b.signedPreKeyId, gen.signedPreKey(alice, 7, 0).keyPair.publicKey,
            b.signedPreKeySignature, b.oneTimePreKeyId, b.oneTimePreKey, b.kyberPreKeyId, b.kyberPreKey, b.kyberPreKeySignature,
        )
        assertThrows<InvalidSignatureException> { Pqxdh.initiate(alice, forgedSpk) }
        val otherKyber = gen.kyberPreKey(alice, 9, 0, false)
        val forgedKyber = PreKeyBundle(
            b.registrationId, b.deviceId, b.identityKey, b.signedPreKeyId, b.signedPreKey, b.signedPreKeySignature,
            b.oneTimePreKeyId, b.oneTimePreKey, b.kyberPreKeyId, otherKyber.keyPair.publicKey, otherKyber.signature,
        )
        assertThrows<InvalidSignatureException> { Pqxdh.initiate(alice, forgedKyber) }
    }

    @Test
    fun `tampered kyber ciphertext yields a different secret`() {
        val a = Pqxdh.initiate(alice, bundle())
        val h = a.header!!
        val ct = h.kyberCiphertext.copyOf().also { it[0] = (it[0].toInt() xor 1).toByte() }
        val tampered = PqxdhHeader(h.identityKey, h.ephemeralKey, h.signedPreKeyId, h.oneTimePreKeyId, h.kyberPreKeyId, ct)
        assertFalse(a.sharedSecret.contentEquals(Pqxdh.respond(bob, tampered, spk, opk, kpk).sharedSecret))
    }

    @Test
    fun `bundle round trips through its wire encoding`() {
        val decoded = PreKeyBundle.deserialize(bundle().serialize())
        decoded.verifySignatures()
        assertEquals(bundle().oneTimePreKeyId, decoded.oneTimePreKeyId)
        val noOpk = PreKeyBundle.deserialize(bundle(false).serialize())
        assertEquals(null, noOpk.oneTimePreKey)
    }
}
