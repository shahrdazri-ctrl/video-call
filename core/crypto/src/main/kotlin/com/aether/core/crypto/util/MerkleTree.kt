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

    /** RFC 6962 §2.1.1 audit path for leaf [index] (used by log servers and test harnesses). */
    fun inclusionProof(leafHashes: List<ByteArray>, index: Int): List<ByteArray> {
        require(index in leafHashes.indices) { "index out of range" }
        if (leafHashes.size == 1) return emptyList()
        val k = largestPowerOfTwoBelow(leafHashes.size)
        return if (index < k) {
            inclusionProof(leafHashes.subList(0, k), index) + listOf(rootOfLeafHashes(leafHashes.subList(k, leafHashes.size)))
        } else {
            inclusionProof(leafHashes.subList(k, leafHashes.size), index - k) + listOf(rootOfLeafHashes(leafHashes.subList(0, k)))
        }
    }

    /** RFC 6962 §2.1.2 consistency proof between the first [m] leaves and all of [leafHashes]. */
    fun consistencyProof(leafHashes: List<ByteArray>, m: Int): List<ByteArray> {
        require(m in 1..leafHashes.size) { "invalid old tree size" }
        return subProof(m, leafHashes, true)
    }

    private fun subProof(m: Int, d: List<ByteArray>, complete: Boolean): List<ByteArray> {
        val n = d.size
        if (m == n) return if (complete) emptyList() else listOf(rootOfLeafHashes(d))
        val k = largestPowerOfTwoBelow(n)
        return if (m <= k) {
            subProof(m, d.subList(0, k), complete) + listOf(rootOfLeafHashes(d.subList(k, n)))
        } else {
            subProof(m - k, d.subList(k, n), false) + listOf(rootOfLeafHashes(d.subList(0, k)))
        }
    }

    /** RFC 9162 §2.1.3.2 inclusion verification. */
    fun verifyInclusion(leafHash: ByteArray, index: Long, treeSize: Long, path: List<ByteArray>, root: ByteArray): Boolean {
        if (index < 0 || index >= treeSize) return false
        var fn = index
        var sn = treeSize - 1
        var r = leafHash
        for (p in path) {
            if (sn == 0L) return false
            if (fn and 1L == 1L || fn == sn) {
                r = nodeHash(p, r)
                if (fn and 1L == 0L) {
                    while (fn and 1L == 0L && fn != 0L) {
                        fn = fn shr 1
                        sn = sn shr 1
                    }
                }
            } else {
                r = nodeHash(r, p)
            }
            fn = fn shr 1
            sn = sn shr 1
        }
        return sn == 0L && com.aether.core.common.ConstantTime.equals(r, root)
    }

    /** RFC 9162 §2.1.4.2 consistency verification between two signed tree heads. */
    fun verifyConsistency(firstSize: Long, secondSize: Long, firstRoot: ByteArray, secondRoot: ByteArray, proof: List<ByteArray>): Boolean {
        if (firstSize < 1 || firstSize > secondSize) return false
        if (firstSize == secondSize) return proof.isEmpty() && com.aether.core.common.ConstantTime.equals(firstRoot, secondRoot)
        val path = if (firstSize and (firstSize - 1) == 0L) listOf(firstRoot) + proof else proof
        if (path.isEmpty()) return false
        var fn = firstSize - 1
        var sn = secondSize - 1
        while (fn and 1L == 1L) {
            fn = fn shr 1
            sn = sn shr 1
        }
        var fr = path[0]
        var sr = path[0]
        for (c in path.drop(1)) {
            if (sn == 0L) return false
            if (fn and 1L == 1L || fn == sn) {
                fr = nodeHash(c, fr)
                sr = nodeHash(c, sr)
                if (fn and 1L == 0L) {
                    while (fn and 1L == 0L && fn != 0L) {
                        fn = fn shr 1
                        sn = sn shr 1
                    }
                }
            } else {
                sr = nodeHash(sr, c)
            }
            fn = fn shr 1
            sn = sn shr 1
        }
        return sn == 0L &&
            com.aether.core.common.ConstantTime.equals(fr, firstRoot) &&
            com.aether.core.common.ConstantTime.equals(sr, secondRoot)
    }
}
