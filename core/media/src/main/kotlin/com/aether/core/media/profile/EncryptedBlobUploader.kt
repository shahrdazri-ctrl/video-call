package com.aether.core.media.profile

import com.aether.core.common.dispatchers.AetherDispatchers
import com.aether.core.common.wipe
import com.aether.core.crypto.primitives.Sha
import com.aether.core.media.transfer.MediaChunking
import com.aether.core.media.transfer.tus.TusClient
import com.aether.core.media.transfer.tus.TusException
import java.io.IOException
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.withContext

/** A small blob stored end-to-end encrypted on the media server (e.g. a profile photo). */
class UploadedBlob(
    /** Server media id (the tus upload id). */
    val mediaId: String,
    /** Fresh 32-byte AES key; only ever shared inside E2EE payloads. */
    val mediaKey: ByteArray,
    val plaintextSha256: ByteArray,
    val plaintextSize: Long,
    val chunkHashes: List<ByteArray>,
) {
    override fun toString(): String = "UploadedBlob(size=$plaintextSize, key=[REDACTED])"
}

/**
 * Uploads small, already-rendered blobs (profile photos, at most [MAX_BYTES]) with the same chunked AES-256-GCM
 * format and tus protocol as message attachments (Phase 124), but without the attachment ledger: they are
 * re-uploaded whole if interrupted. The server only ever sees ciphertext and its chunk digests.
 */
@Singleton
class EncryptedBlobUploader @Inject constructor(private val tus: TusClient, private val dispatchers: AetherDispatchers) {
    suspend fun upload(plaintext: ByteArray): UploadedBlob {
        require(plaintext.size <= MAX_BYTES) { "blob larger than $MAX_BYTES bytes" }
        val cipher = MediaChunking.cipher()
        val key = cipher.generateMediaKey()
        val total = MediaChunking.chunkCount(plaintext.size.toLong())
        val chunks = withContext(dispatchers.default) {
            (0 until total).map { index ->
                val start = (index * MediaChunking.PLAINTEXT_CHUNK).toInt()
                val size = MediaChunking.plaintextChunkSize(index, plaintext.size.toLong())
                cipher.encryptChunk(key, index, total, plaintext.copyOfRange(start, start + size))
            }
        }
        val digest = Sha.sha256(plaintext)
        try {
            return withContext(dispatchers.io) {
                val url = tus.create(MediaChunking.ciphertextLength(plaintext.size.toLong()))
                var offset = 0L
                chunks.forEach { chunk ->
                    val next = try {
                        tus.patch(url, offset, chunk.ciphertext, chunk.sha256)
                    } catch (e: TusException) {
                        runCatching { tus.terminate(url) }
                        throw e
                    }
                    if (next != offset + chunk.ciphertext.size) throw IOException("server acknowledged an unexpected offset")
                    offset = next
                }
                val mediaId = url.trimEnd('/').substringAfterLast('/')
                UploadedBlob(mediaId, key.copyOf(), digest, plaintext.size.toLong(), chunks.map { it.sha256 })
            }
        } finally {
            key.wipe()
        }
    }

    companion object {
        /** Profile photos are rendered to 512 px and stay far below this. */
        const val MAX_BYTES = 1 shl 20
    }
}
