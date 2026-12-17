package com.aether.core.media.transfer

import com.aether.core.crypto.media.ChunkedMediaCipher

/**
 * Chunk geometry shared by uploads, downloads and the backend (`backend/internal/media`, `ChunkSize = 64 << 10`).
 *
 * The server stores and verifies exactly one 64 KiB chunk per tus PATCH. AES-256-GCM adds a 16-byte tag per chunk,
 * so each chunk encrypts [PLAINTEXT_CHUNK] = 65 520 plaintext bytes into exactly [WIRE_CHUNK] = 65 536 ciphertext
 * bytes. That alignment makes every encrypted chunk one tus PATCH, its SHA-256 the `Upload-Checksum`, the server's
 * per-chunk digest identical to ours, and `Aether-Chunk-Manifest-SHA256` equal to `MediaAttachment.chunk_manifest_sha256`.
 * A Range request for wire chunk `i` is simply `bytes=i·65536-(i+1)·65536-1`.
 */
object MediaChunking {
    const val WIRE_CHUNK = 64 * 1024
    const val GCM_TAG = 16
    const val PLAINTEXT_CHUNK = WIRE_CHUNK - GCM_TAG

    /** Server cap on one media object (2 GiB of ciphertext, `MaxUploadSize`). */
    const val MAX_CIPHERTEXT_BYTES = 2L shl 30

    /** Largest plaintext that fits [MAX_CIPHERTEXT_BYTES] after per-chunk tags. */
    const val MAX_PLAINTEXT_BYTES: Long = MAX_CIPHERTEXT_BYTES / WIRE_CHUNK * PLAINTEXT_CHUNK

    fun cipher(): ChunkedMediaCipher = ChunkedMediaCipher(PLAINTEXT_CHUNK)

    fun chunkCount(plaintextLength: Long): Long =
        if (plaintextLength == 0L) 1 else (plaintextLength + PLAINTEXT_CHUNK - 1) / PLAINTEXT_CHUNK

    fun ciphertextLength(plaintextLength: Long): Long = plaintextLength + GCM_TAG * chunkCount(plaintextLength)

    /** Plaintext bytes carried by chunk [index]. */
    fun plaintextChunkSize(index: Long, plaintextLength: Long): Int {
        val start = index * PLAINTEXT_CHUNK
        require(index >= 0 && (start < plaintextLength || (plaintextLength == 0L && index == 0L))) { "chunk out of range" }
        return minOf(PLAINTEXT_CHUNK.toLong(), plaintextLength - start).toInt()
    }

    /** Ciphertext byte offset of chunk [index] (also the tus `Upload-Offset` and the Range start). */
    fun wireOffset(index: Long): Long = index * WIRE_CHUNK
}
