package com.aether.core.crypto.discovery

import com.aether.core.crypto.MalformedDataException
import com.aether.core.crypto.primitives.CryptoRandom
import com.aether.core.crypto.primitives.Sha
import java.math.BigInteger
import java.security.SecureRandom
import org.bouncycastle.asn1.x9.X9ECParameters
import org.bouncycastle.crypto.ec.CustomNamedCurves
import org.bouncycastle.math.ec.ECPoint

/**
 * Client half of Aether's privacy-preserving contact discovery (Phase 084): an OPRF over P-256 that must agree
 * bit-for-bit with the gateway (`backend/internal/directory/oprf.go`).
 *
 * For each address-book number the client sends only its public 16-bit [bucket] and a blinded point
 * `B = r·H(number)`; the gateway answers `x(k·B)` plus every registered (tag, account) in those buckets. [Blinded.tag]
 * unblinds to `x(k·H(number))` and derives the tag, which is matched locally. Neither the number nor an unkeyed
 * hash of it is ever sent, and the gateway's stored tags are useless without its secret key `k`.
 */
object DiscoveryOprf {
    const val BUCKET_BITS = 16
    private const val H2C_DOMAIN = "Aether_Discovery_H2C_v1"
    private const val TAG_DOMAIN = "Aether_Discovery_Tag_v1"
    private const val BUCKET_DOMAIN = "Aether_Discovery_Bucket_v1"
    private const val MAX_TRIES = 256
    private const val COORD = 32

    private val curve: X9ECParameters = CustomNamedCurves.getByName("secp256r1")
    private val p: BigInteger = curve.curve.field.characteristic
    private val n: BigInteger = curve.n
    private val sqrtExp: BigInteger = p.add(BigInteger.ONE).shiftRight(2)

    /** One blinded query; [point] (SEC1 compressed) goes to the gateway, the scalar never leaves this object. */
    class Blinded internal constructor(val bucket: Int, val point: ByteArray, private val inverse: BigInteger) {
        /** Unblinds the gateway's x-coordinate answer into the tag to look for among the bucket's entries. */
        fun tag(evaluatedX: ByteArray): ByteArray {
            val q = liftX(evaluatedX)
            val x = q.multiply(inverse).normalize().affineXCoord.encoded
            return tagOf(x)
        }

        override fun toString(): String = "Blinded(bucket=$bucket)"
    }

    fun bucket(e164: String): Int {
        val h = Sha.sha256((BUCKET_DOMAIN + e164).toByteArray(Charsets.UTF_8))
        return (h[0].toInt() and 0xFF shl 8) or (h[1].toInt() and 0xFF)
    }

    fun blind(e164: String, random: SecureRandom = CryptoRandom.secure): Blinded {
        val point = hashToCurve(e164)
        var r: BigInteger
        do {
            r = BigInteger(1, ByteArray(COORD).also(random::nextBytes))
        } while (r.signum() == 0 || r >= n)
        val blinded = point.multiply(r).normalize()
        return Blinded(bucket(e164), blinded.getEncoded(true), r.modInverse(n))
    }

    /** The server-side evaluation, for tests and for checking the protocol locally: x(k·Q). */
    internal fun evaluate(scalar: BigInteger, point: ByteArray): ByteArray =
        curve.curve.decodePoint(point).multiply(scalar).normalize().affineXCoord.encoded

    internal fun tagOf(x: ByteArray): ByteArray = Sha.sha256(TAG_DOMAIN.toByteArray(Charsets.UTF_8), x)

    /** x = SHA-256(domain ‖ ctr ‖ e164) mod p for the first ctr where x³ − 3x + b is a square; y is the even root. */
    internal fun hashToCurve(e164: String): ECPoint {
        val number = e164.toByteArray(Charsets.UTF_8)
        for (ctr in 0 until MAX_TRIES) {
            val digest = Sha.sha256(H2C_DOMAIN.toByteArray(Charsets.UTF_8), byteArrayOf(ctr.toByte()), number)
            val x = BigInteger(1, digest).mod(p)
            val y = sqrt(rhs(x)) ?: continue
            val even = if (y.testBit(0)) p.subtract(y) else y
            return curve.curve.createPoint(x, even)
        }
        error("hash to curve exhausted")
    }

    private fun rhs(x: BigInteger): BigInteger =
        x.modPow(BigInteger.valueOf(3), p).subtract(x.multiply(BigInteger.valueOf(3))).add(curve.curve.b.toBigInteger()).mod(p)

    private fun sqrt(value: BigInteger): BigInteger? {
        val y = value.modPow(sqrtExp, p)
        return y.takeIf { it.multiply(it).mod(p) == value }
    }

    private fun liftX(xBytes: ByteArray): ECPoint {
        if (xBytes.size != COORD) throw MalformedDataException("evaluation must be a 32-byte x-coordinate")
        val x = BigInteger(1, xBytes)
        if (x >= p) throw MalformedDataException("x-coordinate out of range")
        val y = sqrt(rhs(x)) ?: throw MalformedDataException("not a P-256 x-coordinate")
        return curve.curve.createPoint(x, y)
    }
}
