package com.aether.core.crypto.backup

import com.aether.core.common.dispatchers.AetherDispatchers
import com.aether.core.common.log.SafeLogger
import com.aether.core.common.time.Clock
import com.aether.core.common.toHex
import com.aether.core.crypto.primitives.AesGcm
import com.aether.core.crypto.primitives.CryptoRandom
import com.aether.core.crypto.primitives.Hkdf
import com.aether.core.crypto.primitives.HmacSha256
import com.aether.core.crypto.primitives.Sha
import com.aether.core.crypto.primitives.wipeAll
import com.aether.core.crypto.util.ByteWriter
import com.aether.core.crypto.util.MerkleTree
import com.github.luben.zstd.Zstd
import java.security.SecureRandom
import kotlinx.coroutines.withContext

/** Shared wire constants and per-chunk crypto for backup creation (056) and restore (057). */
internal object BackupFormat {
    val MAGIC = "AETHERBK".toByteArray()
    const val FORMAT_VERSION = 1
    const val CHUNK_PREFIX = "chunk/"
    const val MANIFEST_PREFIX = "manifest/"
    const val LATEST = "latest"
    const val ZSTD_LEVEL = 3
    private const val CHUNK_INFO = "Aether_Backup_Chunk_v1"
    private val CHUNK_AD = "ABK1".toByteArray()
    private val MANIFEST_AD = "ABM1".toByteArray()

    fun chunkId(keys: BackupKeys, plaintext: ByteArray) = HmacSha256.mac(keys.chunkIdKey, plaintext)

    fun chunkName(id: ByteArray) = CHUNK_PREFIX + id.toHex()

    fun manifestName(backupId: ByteArray) = MANIFEST_PREFIX + backupId.toHex()

    /** Deterministic per-chunk key and nonce: unique per distinct plaintext, so dedupe stays safe. */
    private fun chunkKey(keys: BackupKeys, id: ByteArray): Pair<ByteArray, ByteArray> {
        val okm = Hkdf.derive(keys.chunkKeyBase, id, CHUNK_INFO, 44)
        return okm.copyOfRange(0, 32) to okm.copyOfRange(32, 44).also { wipeAll(okm) }
    }

    fun encryptChunk(keys: BackupKeys, id: ByteArray, compressed: ByteArray): ByteArray {
        val (key, nonce) = chunkKey(keys, id)
        return AesGcm.encrypt(key, nonce, compressed, CHUNK_AD + id).also { wipeAll(key) }
    }

    fun decryptChunk(keys: BackupKeys, id: ByteArray, ciphertext: ByteArray): ByteArray {
        val (key, nonce) = chunkKey(keys, id)
        return try {
            AesGcm.decrypt(key, nonce, ciphertext, CHUNK_AD + id)
        } finally {
            wipeAll(key)
        }
    }

    /** Plain header: magic || version || kdf descriptor; authenticated by [headerMac]. */
    fun header(descriptor: KdfDescriptor): ByteArray =
        ByteWriter().raw(MAGIC).byte(FORMAT_VERSION).raw(descriptor.serialize()).toByteArray()

    fun headerMac(keys: BackupKeys, header: ByteArray) = HmacSha256.mac(keys.headerMacKey, header)

    fun sealManifest(keys: BackupKeys, header: ByteArray, manifest: ByteArray, random: SecureRandom): ByteArray =
        AesGcm.seal(keys.manifestKey, Zstd.compress(manifest, ZSTD_LEVEL), MANIFEST_AD + header, random)

    fun openManifest(keys: BackupKeys, header: ByteArray, sealed: ByteArray): ByteArray {
        val compressed = AesGcm.open(keys.manifestKey, sealed, MANIFEST_AD + header)
        val size = Zstd.getFrameContentSize(compressed)
        if (size <= 0 || size > MAX_MANIFEST) throw com.aether.core.crypto.InvalidMessageException("manifest size")
        return Zstd.decompress(compressed, size.toInt())
    }

    const val MAX_MANIFEST = 256L * 1024 * 1024
}

/**
 * Phase 056 — zero-knowledge incremental backup.
 *
 * Each snapshot stream is split by [ContentDefinedChunker]; every chunk is Zstd-compressed and sealed with
 * AES-256-GCM under a key derived from the backup master key and the chunk's keyed-HMAC id. Chunks already
 * present in the [BackupBlobStore] (same id) are not uploaded again. The manifest (chunk lists, media
 * manifest, Merkle root over chunk ciphertext hashes) is compressed, sealed and stored behind a header that
 * carries only the KDF salt/parameters and an HMAC that lets restore reject a wrong key early.
 */
class BackupEngine(
    private val blobStore: BackupBlobStore,
    private val source: BackupSnapshotSource,
    private val clock: Clock,
    private val dispatchers: AetherDispatchers,
    private val chunker: ContentDefinedChunker = ContentDefinedChunker(),
    private val random: SecureRandom = CryptoRandom.secure,
) {
    suspend fun createBackup(keys: BackupKeys, sequence: Long): BackupResult = withContext(dispatchers.io) {
        var uploaded = 0
        var reused = 0
        var uploadedBytes = 0L
        val streams = source.streams().map { stream ->
            val refs = mutableListOf<ChunkRef>()
            var total = 0L
            stream.open().use { input ->
                chunker.split(input) { plaintext ->
                    val id = BackupFormat.chunkId(keys, plaintext)
                    val ciphertext = BackupFormat.encryptChunk(keys, id, Zstd.compress(plaintext, BackupFormat.ZSTD_LEVEL))
                    val name = BackupFormat.chunkName(id)
                    if (blobStore.exists(name)) {
                        reused++
                    } else {
                        blobStore.put(name, ciphertext)
                        uploaded++
                        uploadedBytes += ciphertext.size
                    }
                    refs += ChunkRef(id, plaintext.size, Sha.sha256(ciphertext))
                    total += plaintext.size
                    wipeAll(plaintext)
                }
            }
            StreamManifest(stream.name, total, refs)
        }
        val backupId = CryptoRandom.bytes(16, random)
        val leaves = streams.flatMap { s -> s.chunks.map { MerkleTree.leafHash(it.cipherSha256) } }
        val root = MerkleTree.rootOfLeafHashes(leaves)
        val manifest = BackupManifest(backupId, sequence, clock.nowMillis(), streams, source.mediaManifest(), root)
        val header = BackupFormat.header(keys.descriptor)
        val blob = ByteWriter().bytes(header).raw(BackupFormat.headerMac(keys, header))
            .raw(BackupFormat.sealManifest(keys, header, manifest.serialize(), random)).toByteArray()
        blobStore.put(BackupFormat.manifestName(backupId), blob)
        uploadedBytes += blob.size
        blobStore.put(BackupFormat.LATEST, backupId)
        SafeLogger.i(TAG) { "backup seq=$sequence uploaded=$uploaded reused=$reused bytes=$uploadedBytes" }
        BackupResult(backupId.toHex(), sequence, uploaded, reused, uploadedBytes, root)
    }

    private companion object {
        const val TAG = "BackupEngine"
    }
}
