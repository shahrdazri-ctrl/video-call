package com.aether.core.crypto.primitives

import com.aether.core.common.hexToBytes
import com.aether.core.common.toHex
import com.aether.core.crypto.InvalidKeyException
import com.aether.core.crypto.InvalidMessageException
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows

/** Known-answer tests against the published RFC vectors. */
class KnownAnswerTest {
    @Test
    fun `RFC 8032 Ed25519 test 1 (empty message)`() {
        val sk = "9d61b19deffd5a60ba844af492ec2cc44449c5697b326919703bac031cae7f60".hexToBytes()
        val pk = "d75a980182b10ab7d54bfed3c964073a0ee172f3daa62325af021a68f707511a"
        val sig = "e5564300c360ac729086e2cc806e828a84877f1eb8e5d974d873e06522490155" +
            "5fb8821590a33bacc61e39701cf9b46bd25bf5f0595bbe24655141438e7a100b"
        assertEquals(pk, Ed25519.publicKeyOf(sk).toHex())
        assertEquals(sig, Ed25519.sign(sk, ByteArray(0)).toHex())
        assertTrue(Ed25519.verify(pk.hexToBytes(), ByteArray(0), sig.hexToBytes()))
    }

    @Test
    fun `RFC 8032 Ed25519 test 2 (one byte)`() {
        val sk = "4ccd089b28ff96da9db6c346ec114e0f5b8a319f35aba624da8cf6ed4fb8a6fb".hexToBytes()
        val pk = "3d4017c3e843895a92b70aa74d1b7ebc9c982ccf2ec4968cc0cd55f12af4660c"
        val sig = "92a009a9f0d4cab8720e820b5f642540a2b27b5416503f8fb3762223ebdb69da" +
            "085ac1e43e15996e458f3613d0f11d8c387b2eaeb4302aeeb00d291612bb0c00"
        assertEquals(pk, Ed25519.publicKeyOf(sk).toHex())
        assertEquals(sig, Ed25519.sign(sk, byteArrayOf(0x72)).toHex())
        val tampered = sig.hexToBytes().also { it[0] = (it[0].toInt() xor 1).toByte() }
        assertFalse(Ed25519.verify(pk.hexToBytes(), byteArrayOf(0x72), tampered))
        assertFalse(Ed25519.verify(pk.hexToBytes(), byteArrayOf(0x73), sig.hexToBytes()))
    }

    @Test
    fun `RFC 7748 X25519 section 5_2 vector`() {
        val scalar = "a546e36bf0527c9d3b16154b82465edd62144c0ac1fc5a18506a2244ba449ac4".hexToBytes()
        val u = "e6db6867583030db3594c1a424b15f7c726624ec26b3353b10a903a6d0ab1c4c".hexToBytes()
        assertEquals("c3da55379de9c6908e94ea4df28d084f32eccf03491c71f754b4075577a28552", X25519.agree(scalar, u).toHex())
    }

    @Test
    fun `RFC 7748 X25519 section 6_1 Diffie-Hellman`() {
        val aPriv = "77076d0a7318a57d3c16c17251b26645df4c2f87ebc0992ab177fba51db92c2a".hexToBytes()
        val bPriv = "5dab087e624a8a4b79e17f8b83800ee66f3bb1292618b6fd1c2f8b27ff88e0eb".hexToBytes()
        assertEquals("8520f0098930a754748b7ddcb43ef75a0dbf3a0d26381af4eba4a98eaa9b4e6a", X25519.publicKeyOf(aPriv).toHex())
        assertEquals("de9edb7d7b7dc1b4d35b61c2ece435373f8343c85b78674dadfc7e146f882b4f", X25519.publicKeyOf(bPriv).toHex())
        val shared = "4a5d9d5ba4ce2de1728e3bf480350f25e07e21c947d19e3376f09b3c1e161742"
        assertEquals(shared, X25519.agree(aPriv, X25519.publicKeyOf(bPriv)).toHex())
        assertEquals(shared, X25519.agree(bPriv, X25519.publicKeyOf(aPriv)).toHex())
    }

    @Test
    fun `X25519 rejects low-order points`() {
        val priv = X25519.generateKeyPair().privateKey
        assertThrows<InvalidKeyException> { X25519.agree(priv, ByteArray(32)) }
        assertThrows<InvalidKeyException> { X25519.agree(priv, ByteArray(31)) }
    }

    @Test
    fun `RFC 5869 HKDF-SHA256 test case 1`() {
        val okm = Hkdf.derive(
            ikm = ByteArray(22) { 0x0b },
            salt = "000102030405060708090a0b0c".hexToBytes(),
            info = "f0f1f2f3f4f5f6f7f8f9".hexToBytes(),
            length = 42,
        )
        assertEquals("3cb25f25faacd57a90434f64d0362f2a2d2d0a90cf1a5a4c5db02d56ecc4c5bf34007208d5b887185865", okm.toHex())
    }

    @Test
    fun `RFC 5869 HKDF-SHA256 test case 3 (empty salt and info)`() {
        val okm = Hkdf.derive(ByteArray(22) { 0x0b }, null, ByteArray(0), 42)
        assertEquals("8da4e775a563c18f715f802a063c5a31b8a11f5c5ee1879ec3454e5f3c738d2d9d201395faa4b61a96c8", okm.toHex())
    }

    @Test
    fun `RFC 4231 HMAC-SHA256 test case 2`() {
        val mac = HmacSha256.mac("Jefe".toByteArray(), "what do ya want for nothing?".toByteArray())
        assertEquals("5bdcc146bf60754e6a042426089575c75a003f089d2739839dec58b964ec3843", mac.toHex())
        assertTrue(HmacSha256.verify("Jefe".toByteArray(), mac, "what do ya want for nothing?".toByteArray()))
        assertFalse(HmacSha256.verify("Jefe".toByteArray(), mac, "what do ya want for nothing!".toByteArray()))
    }

    @Test
    fun `RFC 8439 section 2_8_2 ChaCha20-Poly1305 AEAD`() {
        val pt = (
            "Ladies and Gentlemen of the class of '99: If I could offer you only one tip for the future, " +
                "sunscreen would be it."
            ).toByteArray()
        val key = "808182838485868788898a8b8c8d8e8f909192939495969798999a9b9c9d9e9f".hexToBytes()
        val nonce = "070000004041424344454647".hexToBytes()
        val aad = "50515253c0c1c2c3c4c5c6c7".hexToBytes()
        val expected = "d31a8d34648e60db7b86afbc53ef7ec2a4aded51296e08fea9e2b5a736ee62d63dbea45e8ca9671282fafb69da92728b1a71de0a9e" +
            "060b2905d6a5b67ecd3b3692ddbd7f2d778b8c9803aee328091b58fab324e4fad675945585808b4831d7bc3ff4def08e4b7a9de576d26586cec64b6116" +
            "1ae10b594f09e26a7e902ecbd0600691"
        val ct = ChaChaPoly.encrypt(key, nonce, pt, aad)
        assertEquals(expected, ct.toHex())
        assertArrayEquals(pt, ChaChaPoly.decrypt(key, nonce, ct, aad))
        ct[0] = (ct[0].toInt() xor 0x80).toByte()
        assertThrows<InvalidMessageException> { ChaChaPoly.decrypt(key, nonce, ct, aad) }
    }

    @Test
    fun `AES-256-GCM McGrew-Viega test cases 13 and 14`() {
        val key = ByteArray(32)
        val iv = ByteArray(12)
        assertEquals("530f8afbc74536b9a963b4f1c4cb738b", AesGcm.encrypt(key, iv, ByteArray(0)).toHex())
        assertEquals("cea7403d4d606b6e074ec5d3baf39d18d0d1c8a799996bf0265b98b5d48ab919", AesGcm.encrypt(key, iv, ByteArray(16)).toHex())
    }

    @Test
    fun `AES-GCM seal open and tamper rejection`() {
        val key = CryptoRandom.bytes(32)
        val sealed = AesGcm.seal(key, "hello".toByteArray(), "ad".toByteArray())
        assertArrayEquals("hello".toByteArray(), AesGcm.open(key, sealed, "ad".toByteArray()))
        assertThrows<InvalidMessageException> { AesGcm.open(key, sealed, "AD".toByteArray()) }
        for (i in sealed.indices) {
            val copy = sealed.copyOf().also { it[i] = (it[i].toInt() xor 0x01).toByte() }
            assertThrows<InvalidMessageException> { AesGcm.open(key, copy, "ad".toByteArray()) }
        }
    }

    @Test
    fun `RFC 9106 Argon2id test vector`() {
        val tag = Argon2id.derive(
            password = ByteArray(32) { 0x01 },
            salt = ByteArray(16) { 0x02 },
            params = Argon2Params(iterations = 3, memoryKiB = 32, parallelism = 4, outputLength = 32),
            secret = ByteArray(8) { 0x03 },
            associatedData = ByteArray(12) { 0x04 },
        )
        assertEquals("0d640df58d78766c08c037a34a8b53c9d01ef0452d75b65eb52520e96b01e659", tag.toHex())
    }

    @Test
    fun `ML-KEM-768 round trip sizes and implicit rejection`() {
        val kp = MlKem768.generateKeyPair()
        assertEquals(MlKem768.PUBLIC_KEY_BYTES, kp.publicKey.size)
        val enc = MlKem768.encapsulate(kp.publicKey)
        assertEquals(MlKem768.CIPHERTEXT_BYTES, enc.ciphertext.size)
        assertEquals(32, enc.sharedSecret.size)
        assertArrayEquals(enc.sharedSecret, MlKem768.decapsulate(kp.privateKey, enc.ciphertext))
        val tampered = enc.ciphertext.copyOf().also { it[10] = (it[10].toInt() xor 1).toByte() }
        assertNotEquals(enc.sharedSecret.toHex(), MlKem768.decapsulate(kp.privateKey, tampered).toHex())
        assertThrows<InvalidKeyException> { MlKem768.encapsulate(ByteArray(10)) }
    }

    @Test
    fun `key pair destroy zeroizes and toString redacts`() {
        val kp = X25519.generateKeyPair()
        assertFalse(kp.toString().contains(kp.privateKey.toHex()))
        kp.destroy()
        assertTrue(kp.privateKey.all { it == 0.toByte() })
    }

    @Test
    fun `hkdf split wipes nothing it returns`() {
        val parts = Hkdf.deriveSplit(ByteArray(32) { 7 }, null, "x", 32, 32, 12)
        assertEquals(listOf(32, 32, 12), parts.map { it.size })
        assertArrayEquals(Hkdf.derive(ByteArray(32) { 7 }, null, "x", 76).copyOfRange(64, 76), parts[2])
    }
}
