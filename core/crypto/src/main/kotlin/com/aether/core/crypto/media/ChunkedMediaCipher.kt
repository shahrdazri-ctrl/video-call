package com.aether.core.crypto.media

import com.aether.core.common.ConstantTime
import com.aether.core.crypto.InvalidMessageException
import com.aether.core.crypto.MalformedDataException
import com.aether.core.crypto.primitives.Aead
import com.aether.core.crypto.primitives.AesGcm
import com.aether.core.crypto.primitives.CryptoRandom
import com.aether.core.crypto.primitives.Hkdf
import com.aether.core.crypto.primitives.Sha
import com.aether.core.crypto.primitives.wipeAll
import com.aether.core.crypto.util.ByteReader
import com.aether.core.crypto.util.ByteWriter
import java.io.InputStream
import java.io.OutputStream

/** One encrypted chunk; [sha256] (over the ciphertext) is its content address on the media server. */
class EncryptedChunk(val index: Long, val ciphertext: ByteArray, val sha256: ByteArray)

/** Per-attachment chunk index, shipped inside the (E2EE) attachment pointer. */
class MediaManifest(val plaintextLength: Long, val chunkSize: Int, val chunkHashes: List<ByteArray>) {
    val totalChunks: Long get() = chunkHashes.size.toLong()

    /** SHA-256 over all chunk hashes in order — commits to the whole ciphertext. */
    val rootDigest: ByteArray
        get() = java.security.MessageDigest.getInstance("SHA-256").run {
            chunkHashes.forEach(::update)
            digest()
        }

    fun serialize(): ByteArray {
        val w = ByteWriter().byte(VERSION).long(plaintextLength).int(chunkSize).int(chunkHashes.size)
        chunkHashes.forEach(w::raw)
        return w.toByteArray()
    }

    companion object {
        private const val VERSION = 1

        fun deserialize(bytes: ByteArray): MediaManifest = ByteReader(bytes).run {
            if (byte() != VERSION) throw MalformedDataException("manifest version")
            val len = long()
            val size = int()
            val n = int()
            if (n < 1 || size <= 0 || len < 0) throw MalformedDataException("manifest bounds")
            MediaManifest(len, size, List(n) { raw(32) }).also { expectEnd() }
        }
    }
}

/**
 * Phase 050 — per-chunk AES-256-GCM streaming media cipher.
 *
 * `key_i || nonce_i = HKDF-SHA256(ikm = mediaKey, info = "Aether_Media_Chunk" || i, L = 44)`; the AEAD
 * associated data binds the chunk index and the total chunk count, so chunks cannot be reordered,
 * substituted across positions or truncated. Every chunk is independent: uploads resume at any chunk
 * and playback seeks by decrypting only the chunks covering the requested range.
 */
class ChunkedMediaCipher(val chunkSize: Int = DEFAULT_CHUNK_SIZE) {
    init {
        require(chunkSize in MIN_CHUNK..MAX_CHUNK) { "invalid chunk size" }
    }

    fun generateMediaKey(): ByteArray = CryptoRandom.bytes(Aead.KEY_BYTES)

    /** Number of chunks for a payload (an empty payload is one empty chunk). */
    fun chunkCount(plaintextLength: Long): Long = if (plaintextLength == 0L) 1 else (plaintextLength + chunkSize - 1) / chunkSize

    /** Chunk index and offset within it for a plaintext byte position (seeking). */
    fun locate(plaintextOffset: Long): Pair<Long, Int> = plaintextOffset / chunkSize to (plaintextOffset % chunkSize).toInt()

    fun encryptChunk(mediaKey: ByteArray, index: Long, totalChunks: Long, plaintext: ByteArray): EncryptedChunk {
        checkChunk(index, totalChunks, plaintext.size)
        val (key, nonce) = chunkKey(mediaKey, index)
        val ct = try {
            AesGcm.encrypt(key, nonce, plaintext, ad(index, totalChunks))
        } finally {
            wipeAll(key)
        }
        return EncryptedChunk(index, ct, Sha.sha256(ct))
    }

    /** @throws InvalidMessageException if the chunk fails authentication or its hash does not match. */
    fun decryptChunk(
        mediaKey: ByteArray,
        index: Long,
        totalChunks: Long,
        ciphertext: ByteArray,
        expectedSha256: ByteArray? = null,
    ): ByteArray {
        if (index !in 0 until totalChunks) throw InvalidMessageException("chunk index out of range")
        if (expectedSha256 != null && !ConstantTime.equals(Sha.sha256(ciphertext), expectedSha256)) {
            throw InvalidMessageException("chunk hash mismatch")
        }
        val (key, nonce) = chunkKey(mediaKey, index)
        val plaintext = try {
            AesGcm.decrypt(key, nonce, ciphertext, ad(index, totalChunks))
        } finally {
            wipeAll(key)
        }
        if (index < totalChunks - 1 && plaintext.size != chunkSize) throw InvalidMessageException("short interior chunk")
        return plaintext
    }

    /** Streams [input] (exactly [plaintextLength] bytes) into encrypted chunks delivered to [sink]. */
    fun encryptStream(mediaKey: ByteArray, input: InputStream, plaintextLength: Long, sink: (EncryptedChunk) -> Unit): MediaManifest {
        val total = chunkCount(plaintextLength)
        val hashes = ArrayList<ByteArray>(total.toInt())
        var remaining = plaintextLength
        for (index in 0 until total) {
            val size = minOf(remaining, chunkSize.toLong()).toInt()
            val buffer = input.readNBytesCompat(size)
            if (buffer.size != size) throw InvalidMessageException("input shorter than declared length")
            val chunk = encryptChunk(mediaKey, index, total, buffer)
            wipeAll(buffer)
            hashes += chunk.sha256
            sink(chunk)
            remaining -= size
        }
        return MediaManifest(plaintextLength, chunkSize, hashes)
    }

    /** Decrypts chunks in order using [fetch] (e.g. a resumable download) and writes plaintext to [output]. */
    fun decryptStream(mediaKey: ByteArray, manifest: MediaManifest, fetch: (Long) -> ByteArray, output: OutputStream) {
        if (manifest.chunkSize != chunkSize) throw InvalidMessageException("chunk size mismatch")
        var written = 0L
        for (index in 0 until manifest.totalChunks) {
            val pt = decryptChunk(mediaKey, index, manifest.totalChunks, fetch(index), manifest.chunkHashes[index.toInt()])
            output.write(pt)
            written += pt.size
            wipeAll(pt)
        }
        if (written != manifest.plaintextLength) throw InvalidMessageException("length mismatch")
    }

    /** Decrypts only the chunks covering `[offset, offset + length)` — seekable playback. */
    fun decryptRange(mediaKey: ByteArray, manifest: MediaManifest, offset: Long, length: Int, fetch: (Long) -> ByteArray): ByteArray {
        require(offset >= 0 && length >= 0 && offset + length <= manifest.plaintextLength) { "range out of bounds" }
        if (length == 0) return ByteArray(0)
        val (first, firstOffset) = locate(offset)
        val last = locate(offset + length - 1).first
        val out = java.io.ByteArrayOutputStream(length)
        for (index in first..last) {
            val pt = decryptChunk(mediaKey, index, manifest.totalChunks, fetch(index), manifest.chunkHashes[index.toInt()])
            val from = if (index == first) firstOffset else 0
            val to = minOf(pt.size, from + (length - out.size()))
            out.write(pt, from, to - from)
            wipeAll(pt)
        }
        return out.toByteArray()
    }

    private fun checkChunk(index: Long, total: Long, size: Int) {
        require(index in 0 until total) { "chunk index out of range" }
        require(size <= chunkSize) { "chunk too large" }
        require(index == total - 1 || size == chunkSize) { "interior chunks must be full" }
    }

    private fun chunkKey(mediaKey: ByteArray, index: Long): List<ByteArray> {
        require(mediaKey.size == Aead.KEY_BYTES) { "media key must be 32 bytes" }
        val info = INFO + ByteWriter(8).long(index).toByteArray()
        val okm = Hkdf.derive(mediaKey, null, info, Aead.KEY_BYTES + Aead.NONCE_BYTES)
        return listOf(okm.copyOfRange(0, Aead.KEY_BYTES), okm.copyOfRange(Aead.KEY_BYTES, okm.size)).also { wipeAll(okm) }
    }

    private fun ad(index: Long, total: Long) = ByteWriter(20).raw(AD_PREFIX).long(index).long(total).toByteArray()

    companion object {
        const val DEFAULT_CHUNK_SIZE = 64 * 1024
        private const val MIN_CHUNK = 16
        private const val MAX_CHUNK = 16 * 1024 * 1024
        private val INFO = "Aether_Media_Chunk".toByteArray()
        private val AD_PREFIX = "AMC1".toByteArray()
    }
}

/** `InputStream.readNBytes(int)` is API 33+; this reads until [n] bytes or EOF. */
internal fun InputStream.readNBytesCompat(n: Int): ByteArray {
    val buf = ByteArray(n)
    var off = 0
    while (off < n) {
        val r = read(buf, off, n - off)
        if (r < 0) break
        off += r
    }
    return if (off == n) buf else buf.copyOf(off)
}
