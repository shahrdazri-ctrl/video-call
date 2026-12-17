package com.aether.core.media.pipeline

import androidx.compose.runtime.Immutable
import com.aether.core.database.model.AttachmentKind

/**
 * Media kind on the wire. Ordinals mirror `MediaAttachment.Kind` in `proto/aether_wire.proto`, so `:core:sync` maps
 * with `MediaAttachment.Kind.forNumber(kind.wireNumber)`.
 */
enum class MediaKind(val wireNumber: Int, val storageKind: AttachmentKind) {
    IMAGE(1, AttachmentKind.IMAGE),
    VIDEO(2, AttachmentKind.VIDEO),
    VOICE_NOTE(3, AttachmentKind.VOICE_NOTE),
    AUDIO(4, AttachmentKind.AUDIO),
    FILE(5, AttachmentKind.DOCUMENT),
    STICKER(6, AttachmentKind.STICKER),
    VIDEO_CIRCLE(7, AttachmentKind.VIDEO_CIRCLE),
    GIF(8, AttachmentKind.GIF),
    ;

    companion object {
        fun fromStorage(kind: AttachmentKind): MediaKind = entries.firstOrNull { it.storageKind == kind } ?: FILE

        fun fromWire(number: Int): MediaKind? = entries.firstOrNull { it.wireNumber == number }
    }
}

/** Pointer to the encrypted micro-preview object (mirrors `MicroPreviewRef`). */
@Immutable
class MicroPreviewDescriptor(
    val mediaId: ByteArray,
    val size: Int,
    val width: Int = 0,
    val height: Int = 0,
    val mediaKey: ByteArray,
    val sha256: ByteArray,
)

/**
 * Everything the E2EE `MediaAttachment` protobuf carries, produced by [OutgoingMediaPipeline]. `:core:media` does not
 * depend on `:core:proto`; `:core:sync` copies these fields 1:1 into the wire message (field numbers in the KDoc).
 * Byte arrays are owned by the descriptor; the media key is secret material (never log it).
 */
@Immutable
class MediaAttachmentDescriptor(
    /** 1: 16-byte ULID of the uploaded object (empty until uploaded). */
    val mediaId: ByteArray = ByteArray(0),
    /** 2 */
    val kind: MediaKind,
    /** 3 */
    val mime: String,
    /** 4: plaintext size. */
    val size: Long,
    /** 5: 32-byte media key. */
    val mediaKey: ByteArray,
    /** 6: SHA-256 of the full plaintext. */
    val sha256: ByteArray,
    /** 7: ~25-byte ThumbHash, empty for non-visual media. */
    val thumbHash: ByteArray = ByteArray(0),
    /** 8, 9 */
    val width: Int = 0,
    val height: Int = 0,
    /** 10 */
    val durationMs: Int = 0,
    /** 11, 12: ciphertext chunk geometry (chunk_size = 65536 on the wire). */
    val chunkCount: Int,
    val chunkSize: Int,
    /** 13 */
    val microPreview: MicroPreviewDescriptor? = null,
    /** 14: SHA-256 over the concatenated per-chunk ciphertext digests. */
    val chunkManifestSha256: ByteArray,
    /** 15, 16 */
    val caption: String = "",
    val fileName: String = "",
    /** 17: one byte per waveform bucket. */
    val waveform: ByteArray = ByteArray(0),
) {
    override fun toString(): String = "MediaAttachmentDescriptor(kind=$kind, mime=$mime, size=$size, ${width}x$height)"
}
