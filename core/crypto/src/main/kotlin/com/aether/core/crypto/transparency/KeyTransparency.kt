package com.aether.core.crypto.transparency

import com.aether.core.common.ConstantTime
import com.aether.core.common.time.Clock
import com.aether.core.crypto.identity.IdentityKey
import com.aether.core.crypto.keystore.InMemorySecureBlobStore
import com.aether.core.crypto.keystore.SecureBlobStore
import com.aether.core.crypto.primitives.Ed25519
import com.aether.core.crypto.util.ByteReader
import com.aether.core.crypto.util.ByteWriter
import com.aether.core.crypto.util.MerkleTree
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** Ed25519-signed head of the key-transparency log for one epoch. */
class SignedLogHead(val epoch: Long, val treeSize: Long, val rootHash: ByteArray, val timestampMillis: Long, val signature: ByteArray) {
    fun signedBytes(): ByteArray = body(epoch, treeSize, rootHash, timestampMillis)

    fun verifySignature(logPublicKey: ByteArray) = Ed25519.verify(logPublicKey, signedBytes(), signature)

    fun serialize(): ByteArray = ByteWriter().long(epoch).long(treeSize).raw(rootHash).long(timestampMillis).bytes(signature).toByteArray()

    companion object {
        private const val TAG = "Aether_KT_LogHead_v1"

        fun body(epoch: Long, treeSize: Long, root: ByteArray, ts: Long) =
            ByteWriter().string(TAG).long(epoch).long(treeSize).raw(root).long(ts).toByteArray()

        /** Log-server side signing (also used by test harnesses). */
        fun sign(logPrivateKey: ByteArray, epoch: Long, treeSize: Long, root: ByteArray, ts: Long) =
            SignedLogHead(epoch, treeSize, root, ts, Ed25519.sign(logPrivateKey, body(epoch, treeSize, root, ts)))

        fun deserialize(bytes: ByteArray): SignedLogHead = ByteReader(bytes).run {
            SignedLogHead(long(), long(), raw(32), long(), bytes(Ed25519.SIGNATURE_BYTES)).also { expectEnd() }
        }
    }
}

/** Server response proving that `accountId → identityKey` is in the log at [head]. */
class IdentityKeyProof(
    val head: SignedLogHead,
    val leafIndex: Long,
    val inclusionPath: List<ByteArray>,
    /** Consistency proof from the client's last trusted head to [head] (empty if none/equal). */
    val consistencyPath: List<ByteArray>,
)

sealed interface KtVerification {
    data class Verified(val epoch: Long) : KtVerification

    data class Failed(val reason: Reason) : KtVerification

    enum class Reason { BAD_SIGNATURE, STALE_HEAD, ROLLBACK, EQUIVOCATION, INCONSISTENT_LOG, NOT_INCLUDED }
}

/** Persists the last verified log head (monotonic trust anchor). */
interface KtStateStore {
    suspend fun lastTrustedHead(): SignedLogHead?

    suspend fun saveTrustedHead(head: SignedLogHead)
}

class BlobKtStateStore(private val blobs: SecureBlobStore) : KtStateStore {
    override suspend fun lastTrustedHead() = blobs.read(BLOB)?.let(SignedLogHead::deserialize)

    override suspend fun saveTrustedHead(head: SignedLogHead) = blobs.write(BLOB, head.serialize())

    companion object {
        private const val BLOB = "kt.head.v1"

        fun inMemory() = BlobKtStateStore(InMemorySecureBlobStore())
    }
}

/**
 * Phase 058 — client-side key-transparency verification: the log head must be signed by the pinned log
 * key, fresh, never older than the last trusted head, append-only relative to it (RFC 9162 consistency
 * proof; same epoch with a different root = equivocation), and must include the leaf
 * `H(0x00 || "Aether_KT_Leaf_v1" || accountId || identityKey)` (RFC 9162 inclusion proof).
 */
class KeyTransparencyVerifier(
    private val logPublicKey: ByteArray,
    private val state: KtStateStore,
    private val clock: Clock,
    private val maxHeadAgeMillis: Long = TimeUnit.DAYS.toMillis(7),
) {
    private val mutex = Mutex()

    suspend fun verify(accountId: String, identityKey: IdentityKey, proof: IdentityKeyProof): KtVerification = mutex.withLock {
        val head = proof.head
        if (!head.verifySignature(logPublicKey)) return@withLock fail(KtVerification.Reason.BAD_SIGNATURE)
        if (clock.nowMillis() - head.timestampMillis > maxHeadAgeMillis) return@withLock fail(KtVerification.Reason.STALE_HEAD)
        val last = state.lastTrustedHead()
        if (last != null) {
            when {
                head.epoch < last.epoch || head.treeSize < last.treeSize -> return@withLock fail(KtVerification.Reason.ROLLBACK)
                head.epoch == last.epoch && !ConstantTime.equals(head.rootHash, last.rootHash) ->
                    return@withLock fail(KtVerification.Reason.EQUIVOCATION)
                head.treeSize > last.treeSize &&
                    !MerkleTree.verifyConsistency(last.treeSize, head.treeSize, last.rootHash, head.rootHash, proof.consistencyPath) ->
                    return@withLock fail(KtVerification.Reason.INCONSISTENT_LOG)
            }
        }
        val leaf = MerkleTree.leafHash(leafData(accountId, identityKey))
        if (!MerkleTree.verifyInclusion(leaf, proof.leafIndex, head.treeSize, proof.inclusionPath, head.rootHash)) {
            return@withLock fail(KtVerification.Reason.NOT_INCLUDED)
        }
        if (last == null || head.epoch > last.epoch) state.saveTrustedHead(head)
        KtVerification.Verified(head.epoch)
    }

    private fun fail(reason: KtVerification.Reason) = KtVerification.Failed(reason)

    companion object {
        private const val LEAF_TAG = "Aether_KT_Leaf_v1"

        fun leafData(accountId: String, identityKey: IdentityKey): ByteArray =
            ByteWriter().string(LEAF_TAG).string(accountId).raw(identityKey.serialize()).toByteArray()
    }
}
