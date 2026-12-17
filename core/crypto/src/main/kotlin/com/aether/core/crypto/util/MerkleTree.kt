package com.aether.core.crypto.util

import java.security.MessageDigest

/**
 * RFC 6962 / RFC 9162 Merkle tree hash (MTH) over SHA-256:
 * leaf = H(0x00 || data), node = H(0x01 || left || right), split at the largest power of two < n.
 */
object MerkleTree {
    const val HASH_BYTES = 32
    private val EMPTY_ROOT: ByteArray = MessageDigest.getInstance("SHA-256").digest()

    fun leafHash(data: ByteArray): ByteArray = sha256(byteArrayOf(0x00), data)

    fun nodeHash(left: ByteArray, right: ByteArray): ByteArray = sha256(byteArrayOf(0x01), left, right)

    /** Root over already-hashed leaves. */
    fun rootOfLeafHashes(leaves: List<ByteArray>): ByteArray = when (leaves.size) {
        0 -> EMPTY_ROOT.copyOf()
        1 -> leaves[0].copyOf()
        else -> {
            val k = largestPowerOfTwoBelow(leaves.size)
            nodeHash(rootOfLeafHashes(leaves.subList(0, k)), rootOfLeafHashes(leaves.subList(k, leaves.size)))
        }
    }

    fun root(data: List<ByteArray>): ByteArray = rootOfLeafHashes(data.map(::leafHash))

    /** Largest power of two strictly less than [n] (n ≥ 2). */
    fun largestPowerOfTwoBelow(n: Int): Int {
        require(n >= 2) { "n must be at least 2" }
        var k = 1
        while (k shl 1 < n) k = k shl 1
        return k
    }

    private fun sha256(vararg parts: ByteArray): ByteArray {
        val md = MessageDigest.getInstance("SHA-256")
        parts.forEach(md::update)
        return md.digest()
    }
}
