package com.aether.core.database.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey
import com.aether.core.common.id.Ulid
import com.aether.core.database.model.AttachmentKind
import com.aether.core.database.model.ImmutableBytes
import com.aether.core.database.model.TransferState
import java.time.Instant

/**
 * Media or file attached to a message (albums have several, ordered by [position]).
 *
 * Carries everything the progressive pipeline needs offline: the ~25-byte [thumbHash] placeholder, the E2EE
 * [mediaKey] (from which per-chunk keys are HKDF-derived), the plaintext [sha256] for dedup/verification, and
 * resumable 64KB chunk transfer progress (per-chunk state lives in `attachment_chunks`).
 */
@Entity(
    tableName = "attachments",
    foreignKeys = [
        ForeignKey(
            entity = MessageEntity::class,
            parentColumns = ["id"],
            childColumns = ["message_id"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [
        Index(value = ["message_id", "position"]),
        Index(value = ["transfer_state"]),
        Index(value = ["sha256"]),
    ],
)
data class AttachmentEntity(
    @PrimaryKey @ColumnInfo(name = "id") val id: Ulid,
    @ColumnInfo(name = "message_id") val messageId: Ulid,
    @ColumnInfo(name = "position") val position: Int = 0,
    @ColumnInfo(name = "kind") val kind: AttachmentKind,
    @ColumnInfo(name = "mime_type") val mimeType: String,
    @ColumnInfo(name = "file_name") val fileName: String? = null,
    @ColumnInfo(name = "size_bytes") val sizeBytes: Long,
    @ColumnInfo(name = "width") val width: Int? = null,
    @ColumnInfo(name = "height") val height: Int? = null,
    @ColumnInfo(name = "duration_ms") val durationMs: Long? = null,
    @ColumnInfo(name = "page_count") val pageCount: Int? = null,
    @ColumnInfo(name = "thumb_hash") val thumbHash: ImmutableBytes? = null,
    /** Voice-note amplitude samples (one byte per bar). */
    @ColumnInfo(name = "waveform") val waveform: ImmutableBytes? = null,
    @ColumnInfo(name = "remote_id") val remoteId: String? = null,
    @ColumnInfo(name = "media_key") val mediaKey: ImmutableBytes? = null,
    @ColumnInfo(name = "sha256") val sha256: ImmutableBytes? = null,
    @ColumnInfo(name = "local_path") val localPath: String? = null,
    /** < 10KB micro-preview fetched first on SURVIVAL_2G (Phase 122). */
    @ColumnInfo(name = "micro_preview_path") val microPreviewPath: String? = null,
    @ColumnInfo(name = "transfer_state") val transferState: TransferState,
    @ColumnInfo(name = "chunk_size") val chunkSize: Int = DEFAULT_CHUNK_SIZE,
    @ColumnInfo(name = "total_chunks") val totalChunks: Int = 0,
    @ColumnInfo(name = "transferred_bytes") val transferredBytes: Long = 0,
    @ColumnInfo(name = "is_hd") val isHd: Boolean = false,
    /** On-device voice-note transcription (Phase 129). */
    @ColumnInfo(name = "transcription") val transcription: String? = null,
    @ColumnInfo(name = "created_at") val createdAt: Instant,
    @ColumnInfo(name = "updated_at") val updatedAt: Instant,
) {
    companion object {
        const val DEFAULT_CHUNK_SIZE = 64 * 1024
    }
}
