package com.aether.core.crypto.primitives

import com.aether.core.common.ConstantTime
import com.aether.core.common.wipe
import java.security.MessageDigest
import java.security.SecureRandom
import org.bouncycastle.crypto.digests.SHA256Digest
import org.bouncycastle.crypto.generators.HKDFBytesGenerator
import org.bouncycastle.crypto.macs.HMac
import org.bouncycastle.crypto.params.HKDFParameters
import org.bouncycastle.crypto.params.KeyParameter

/** Process-wide CSPRNG. */
object CryptoRandom {
    val secure: SecureRandom by lazy { SecureRandom() }

    fun bytes(n: Int, random: SecureRandom = secure): ByteArray = ByteArray(n).also(random::nextBytes)
}

object Sha {
    fun sha256(vararg parts: ByteArray): ByteArray {
        val md = MessageDigest.getInstance("SHA-256")
        parts.forEach(md::update)
        return md.digest()
    }

    fun sha512(vararg parts: ByteArray): ByteArray {
        val md = MessageDigest.getInstance("SHA-512")
        parts.forEach(md::update)
        return md.digest()
    }
}

/** HMAC-SHA256 (RFC 2104 / RFC 4231). */
object HmacSha256 {
    const val MAC_BYTES = 32

    fun mac(key: ByteArray, vararg parts: ByteArray): ByteArray {
        val hmac = HMac(SHA256Digest())
        hmac.init(KeyParameter(key))
        parts.forEach { hmac.update(it, 0, it.size) }
        return ByteArray(MAC_BYTES).also { hmac.doFinal(it, 0) }
    }

    /** Constant-time verification of a (possibly truncated) tag. */
    fun verify(key: ByteArray, expectedTag: ByteArray, vararg parts: ByteArray): Boolean {
        val full = mac(key, *parts)
        val ok = expectedTag.isNotEmpty() && expectedTag.size <= MAC_BYTES &&
            ConstantTime.equals(full.copyOf(expectedTag.size), expectedTag)
        full.wipe()
        return ok
    }
}

/** HKDF-SHA256 (RFC 5869). An empty/null salt means HashLen zero bytes, as the RFC specifies. */
object Hkdf {
    fun derive(ikm: ByteArray, salt: ByteArray?, info: ByteArray, length: Int): ByteArray {
        require(length in 1..255 * 32) { "invalid HKDF output length" }
        val generator = HKDFBytesGenerator(SHA256Digest())
        generator.init(HKDFParameters(ikm, salt, info))
        return ByteArray(length).also { generator.generateBytes(it, 0, length) }
    }

    fun derive(ikm: ByteArray, salt: ByteArray?, info: String, length: Int): ByteArray =
        derive(ikm, salt, info.toByteArray(Charsets.UTF_8), length)

    /** Splits [length]-byte HKDF output into slices of the given sizes. The joined buffer is wiped. */
    fun deriveSplit(ikm: ByteArray, salt: ByteArray?, info: String, vararg sizes: Int): List<ByteArray> {
        val all = derive(ikm, salt, info, sizes.sum())
        var offset = 0
        val parts = sizes.map { size -> all.copyOfRange(offset, offset + size).also { offset += size } }
        all.wipe()
        return parts
    }
}
