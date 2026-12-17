package com.aether.core.crypto.transparency

import com.aether.core.common.time.FakeClock
import com.aether.core.crypto.identity.IdentityKey
import com.aether.core.crypto.identity.IdentityKeyPair
import com.aether.core.crypto.primitives.Ed25519
import com.aether.core.crypto.util.MerkleTree
import java.security.SecureRandom
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class KeyTransparencyTest {
    private val clock = FakeClock()
    private val logKey = Ed25519.generateKeyPair()
    private val alice: IdentityKey = IdentityKeyPair.generate(SecureRandom()).publicKey

    /** Minimal log server: append-only leaves, signed heads, proofs. */
    private inner class Log {
        val leaves = mutableListOf<ByteArray>()
        var epoch = 0L

        fun add(account: String, key: IdentityKey): Int {
            leaves += MerkleTree.leafHash(KeyTransparencyVerifier.leafData(account, key))
            return leaves.size - 1
        }

        fun filler(n: Int) = repeat(n) { add("user$it-${leaves.size}", IdentityKeyPair.generate(SecureRandom()).publicKey) }

        fun head(): SignedLogHead {
            epoch++
            val root = MerkleTree.rootOfLeafHashes(leaves)
            return SignedLogHead.sign(logKey.privateKey, epoch, leaves.size.toLong(), root, clock.nowMillis())
        }

        fun proof(index: Int, head: SignedLogHead, from: SignedLogHead?): IdentityKeyProof {
            val consistency = if (from == null || from.treeSize == head.treeSize) {
                emptyList()
            } else {
                MerkleTree.consistencyProof(leaves.subList(0, head.treeSize.toInt()), from.treeSize.toInt())
            }
            val inclusion = MerkleTree.inclusionProof(leaves.subList(0, head.treeSize.toInt()), index)
            return IdentityKeyProof(head, index.toLong(), inclusion, consistency)
        }
    }

    @Test
    fun `merkle inclusion and consistency proofs verify for every size and index`() {
        val leaves = (0 until 21).map { MerkleTree.leafHash(byteArrayOf(it.toByte())) }
        for (n in 1..leaves.size) {
            val tree = leaves.subList(0, n)
            val root = MerkleTree.rootOfLeafHashes(tree)
            for (i in 0 until n) {
                val path = MerkleTree.inclusionProof(tree, i)
                assertTrue(MerkleTree.verifyInclusion(tree[i], i.toLong(), n.toLong(), path, root), "inclusion n=$n i=$i")
                assertFalse(MerkleTree.verifyInclusion(leaves[(i + 1) % 21], i.toLong(), n.toLong(), path, root) && n > 1)
            }
            for (m in 1..n) {
                val proof = MerkleTree.consistencyProof(tree, m)
                val oldRoot = MerkleTree.rootOfLeafHashes(tree.subList(0, m))
                assertTrue(MerkleTree.verifyConsistency(m.toLong(), n.toLong(), oldRoot, root, proof), "consistency m=$m n=$n")
                if (m < n) assertFalse(MerkleTree.verifyConsistency(m.toLong(), n.toLong(), root, root, proof))
            }
        }
    }

    @Test
    fun `verifies inclusion and advances the trusted head append-only`() = runTest {
        val log = Log()
        log.filler(5)
        val idx = log.add("alice", alice)
        val verifier = KeyTransparencyVerifier(logKey.publicKey, BlobKtStateStore.inMemory(), clock)
        val h1 = log.head()
        assertEquals(KtVerification.Verified(1), verifier.verify("alice", alice, log.proof(idx, h1, null)))
        log.filler(9)
        val h2 = log.head()
        assertEquals(KtVerification.Verified(2), verifier.verify("alice", alice, log.proof(idx, h2, h1)))
    }

    @Test
    fun `rejects forged heads, stale heads, rollbacks, forks and missing keys`() = runTest {
        val log = Log()
        log.filler(3)
        val idx = log.add("alice", alice)
        val state = BlobKtStateStore.inMemory()
        val verifier = KeyTransparencyVerifier(logKey.publicKey, state, clock)
        val h1 = log.head()
        verifier.verify("alice", alice, log.proof(idx, h1, null))

        val rogue = Ed25519.generateKeyPair()
        val forged = SignedLogHead.sign(rogue.privateKey, 5, h1.treeSize, h1.rootHash, clock.nowMillis())
        assertEquals(fail(KtVerification.Reason.BAD_SIGNATURE), verifier.verify("alice", alice, log.proof(idx, forged, null)))

        val stale = SignedLogHead.sign(logKey.privateKey, 9, h1.treeSize, h1.rootHash, clock.nowMillis() - 8L * 86_400_000)
        assertEquals(fail(KtVerification.Reason.STALE_HEAD), verifier.verify("alice", alice, log.proof(idx, stale, null)))

        val older = SignedLogHead.sign(logKey.privateKey, 0, h1.treeSize, h1.rootHash, clock.nowMillis())
        assertEquals(fail(KtVerification.Reason.ROLLBACK), verifier.verify("alice", alice, log.proof(idx, older, null)))

        // Same epoch, different root: the server shows different views to different users.
        val forkLeaves = log.leaves.toMutableList().also { it[0] = MerkleTree.leafHash(byteArrayOf(42)) }
        val fork = SignedLogHead.sign(logKey.privateKey, h1.epoch, h1.treeSize, MerkleTree.rootOfLeafHashes(forkLeaves), clock.nowMillis())
        assertEquals(fail(KtVerification.Reason.EQUIVOCATION), verifier.verify("alice", alice, log.proof(idx, fork, null)))

        // A later head that rewrote history cannot prove consistency with the trusted head.
        log.leaves[1] = MerkleTree.leafHash(byteArrayOf(7))
        log.filler(4)
        val rewritten = log.head()
        assertEquals(fail(KtVerification.Reason.INCONSISTENT_LOG), verifier.verify("alice", alice, log.proof(idx, rewritten, h1)))

        // A substituted (MITM) key is not in the log.
        val mallory = IdentityKeyPair.generate(SecureRandom()).publicKey
        val honest = Log().apply { filler(2) }
        val i2 = honest.add("alice", alice)
        val fresh = KeyTransparencyVerifier(logKey.publicKey, BlobKtStateStore.inMemory(), clock)
        val h = honest.head()
        assertEquals(fail(KtVerification.Reason.NOT_INCLUDED), fresh.verify("alice", mallory, honest.proof(i2, h, null)))
        assertEquals(h1.epoch, state.lastTrustedHead()!!.epoch)
    }

    private fun fail(reason: KtVerification.Reason) = KtVerification.Failed(reason)
}
