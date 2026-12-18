package com.aether.core.crypto.fingerprint

import com.aether.core.common.ConstantTime
import com.aether.core.crypto.MalformedDataException
import com.aether.core.crypto.identity.IdentityKey
import java.security.MessageDigest

/**
 * Phase 049 — Signal numeric fingerprint ("safety number").
 *
 * Per side: `hash = SHA-512(version(2 bytes) || key || identifier)`, then [ITERATIONS] times
 * `hash = SHA-512(hash || key)`. The first 30 bytes give six 5-byte chunks, each rendered as
 * `chunk mod 100000` (5 digits) → 30 digits per side. The 60-digit display string puts the
 * lexicographically smaller half first, so both parties see the identical number.
 */
class SafetyNumber private constructor(
    private val localFingerprint: ByteArray,
    private val remoteFingerprint: ByteArray,
    val displayText: String,
) {
    /** 12 groups of 5 digits for display. */
    val displayGroups: List<String> get() = displayText.chunked(5)

    /** Payload to render as a QR code: `version || local(32) || remote(32)` from our perspective. */
    fun qrPayload(): ByteArray = byteArrayOf(SCANNABLE_VERSION) + localFingerprint.copyOf(32) + remoteFingerprint.copyOf(32)

    /**
     * Compares a payload scanned from the peer's screen: their "local" must be our "remote" and vice versa.
     * @throws MalformedDataException on unknown version/length (e.g. scanning an unrelated QR).
     */
    fun matchesScanned(scanned: ByteArray): Boolean {
        if (scanned.size != QR_BYTES || scanned[0] != SCANNABLE_VERSION) throw MalformedDataException("not a safety number QR code")
        val theirLocal = scanned.copyOfRange(1, 33)
        val theirRemote = scanned.copyOfRange(33, 65)
        // Evaluate both comparisons unconditionally (constant time).
        val a = ConstantTime.equals(theirLocal, remoteFingerprint.copyOf(32))
        val b = ConstantTime.equals(theirRemote, localFingerprint.copyOf(32))
        return a and b
    }

    override fun toString(): String = "SafetyNumber(${displayGroups.joinToString(" ")})"

    companion object {
        const val ITERATIONS = 5200
        const val FINGERPRINT_VERSION = 0
        const val SCANNABLE_VERSION: Byte = 1
        const val QR_BYTES = 65

        fun create(
            localIdentifier: String,
            localKey: IdentityKey,
            remoteIdentifier: String,
            remoteKey: IdentityKey,
            iterations: Int = ITERATIONS,
        ): SafetyNumber {
            val local = fingerprint(iterations, localIdentifier.toByteArray(Charsets.UTF_8), localKey.serialize())
            val remote = fingerprint(iterations, remoteIdentifier.toByteArray(Charsets.UTF_8), remoteKey.serialize())
            val l = displayDigits(local)
            val r = displayDigits(remote)
            return SafetyNumber(local, remote, if (l <= r) l + r else r + l)
        }

        internal fun fingerprint(iterations: Int, identifier: ByteArray, key: ByteArray): ByteArray {
            val digest = MessageDigest.getInstance("SHA-512")
            var hash = byteArrayOf((FINGERPRINT_VERSION shr 8).toByte(), FINGERPRINT_VERSION.toByte()) + key + identifier
            repeat(iterations) {
                digest.update(hash)
                hash = digest.digest(key)
            }
            return hash
        }

        internal fun displayDigits(fingerprint: ByteArray): String = buildString {
            for (chunk in 0 until 6) {
                var value = 0L
                for (i in 0 until 5) value = (value shl 8) or (fingerprint[chunk * 5 + i].toLong() and 0xFF)
                append("%05d".format(java.util.Locale.ROOT, value % 100_000))
            }
        }
    }
}
