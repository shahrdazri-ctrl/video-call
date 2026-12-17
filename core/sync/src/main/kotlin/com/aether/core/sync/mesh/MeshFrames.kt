package com.aether.core.sync.mesh

import com.aether.core.common.id.Ulid
import java.nio.ByteBuffer

/**
 * Mesh wire frames (one per Nearby `BYTES` payload):
 * ```
 * HELLO      [0x01][16 user ULID][4 device id]
 * ENVELOPE   [0x02][EncryptedMessage protobuf]
 * BLOB_CHUNK [0x03][16 transfer id][2 index][2 count][2 media-id length][media id][chunk]
 * ```
 * Blobs are already-encrypted media (voice notes sealed with their per-attachment media key), split into
 * chunks that fit [MeshTransport.MAX_PAYLOAD].
 */
internal sealed interface MeshFrame {
    data class Hello(val user: Ulid, val device: Int) : MeshFrame

    class Envelope(val encryptedMessage: ByteArray) : MeshFrame

    class BlobChunk(val transferId: Ulid, val index: Int, val count: Int, val mediaId: ByteArray, val data: ByteArray) : MeshFrame

    companion object {
        const val HELLO: Byte = 1
        const val ENVELOPE: Byte = 2
        const val BLOB_CHUNK: Byte = 3
        private const val ULID_BYTES = 16
        private const val BLOB_HEADER = 1 + ULID_BYTES + 2 + 2 + 2
        const val MAX_MEDIA_ID = 64

        /** Chunk payload size that keeps every BLOB_CHUNK frame within the transport limit. */
        const val CHUNK_DATA = MeshTransport.MAX_PAYLOAD - BLOB_HEADER - MAX_MEDIA_ID

        fun encode(frame: MeshFrame): ByteArray = when (frame) {
            is Hello -> ByteBuffer.allocate(1 + ULID_BYTES + Int.SIZE_BYTES)
                .put(HELLO)
                .put(frame.user.toBytes())
                .putInt(frame.device)
                .array()
            is Envelope -> byteArrayOf(ENVELOPE) + frame.encryptedMessage
            is BlobChunk -> ByteBuffer.allocate(BLOB_HEADER + frame.mediaId.size + frame.data.size)
                .put(BLOB_CHUNK)
                .put(frame.transferId.toBytes())
                .putShort(frame.index.toShort())
                .putShort(frame.count.toShort())
                .putShort(frame.mediaId.size.toShort())
                .put(frame.mediaId)
                .put(frame.data)
                .array()
        }

        /** Returns null for malformed or unknown frames (a hostile peer can send anything). */
        fun decode(bytes: ByteArray): MeshFrame? {
            if (bytes.isEmpty()) return null
            val buf = ByteBuffer.wrap(bytes, 1, bytes.size - 1)
            return when (bytes[0]) {
                HELLO -> if (buf.remaining() != ULID_BYTES + Int.SIZE_BYTES) null else Hello(ulid(buf), buf.int)
                ENVELOPE -> Envelope(bytes.copyOfRange(1, bytes.size))
                BLOB_CHUNK -> decodeChunk(buf)
                else -> null
            }
        }

        private fun decodeChunk(buf: ByteBuffer): BlobChunk? {
            if (buf.remaining() < BLOB_HEADER - 1) return null
            val transfer = ulid(buf)
            val index = buf.short.toInt() and 0xFFFF
            val count = buf.short.toInt() and 0xFFFF
            val idLen = buf.short.toInt() and 0xFFFF
            if (idLen == 0 || idLen > MAX_MEDIA_ID || buf.remaining() < idLen || count == 0 || index >= count) return null
            val mediaId = ByteArray(idLen).also { buf.get(it) }
            val data = ByteArray(buf.remaining()).also { buf.get(it) }
            return BlobChunk(transfer, index, count, mediaId, data)
        }

        private fun ulid(buf: ByteBuffer): Ulid = Ulid.fromBytes(ByteArray(ULID_BYTES).also { buf.get(it) })
    }
}
