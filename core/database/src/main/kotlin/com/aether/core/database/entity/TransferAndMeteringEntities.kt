package com.aether.core.database.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import com.aether.core.common.id.Ulid
import com.aether.core.database.model.BandwidthCategory
import com.aether.core.database.model.ChunkState
import com.aether.core.database.model.ImmutableBytes
import com.aether.core.database.model.NetworkClass
import java.time.Instant

/**
 * Per-chunk state of a 64KB chunked resumable E2EE transfer (Phase 124/125). Resumption restarts exactly at
 * the first chunk that is not [ChunkState.DONE]; [sha256] is the ciphertext digest the server verifies.
 */
@Entity(
    tableName = "attachment_chunks",
    primaryKeys = ["attachment_id", "chunk_index"],
    foreignKeys = [
        ForeignKey(
            entity = AttachmentEntity::class,
            parentColumns = ["id"],
            childColumns = ["attachment_id"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [Index(value = ["attachment_id", "state"])],
)
data class AttachmentChunkEntity(
    @ColumnInfo(name = "attachment_id") val attachmentId: Ulid,
    @ColumnInfo(name = "chunk_index") val chunkIndex: Int,
    @ColumnInfo(name = "state") val state: ChunkState,
    @ColumnInfo(name = "size_bytes") val sizeBytes: Int,
    @ColumnInfo(name = "sha256") val sha256: ImmutableBytes? = null,
    @ColumnInfo(name = "attempts") val attempts: Int = 0,
    @ColumnInfo(name = "updated_at") val updatedAt: Instant,
)

/**
 * Daily byte counters of the bandwidth meter (Phase 075): exact wire (compressed) vs raw (uncompressed)
 * bytes, per category and network class. Incremented atomically by `BandwidthDao.record`.
 */
@Entity(
    tableName = "bandwidth_usage",
    primaryKeys = ["day_epoch", "category", "network_class"],
)
data class BandwidthUsageEntity(
    /** Days since 1970-01-01 in the device's local zone. */
    @ColumnInfo(name = "day_epoch") val dayEpoch: Long,
    @ColumnInfo(name = "category") val category: BandwidthCategory,
    @ColumnInfo(name = "network_class") val networkClass: NetworkClass,
    @ColumnInfo(name = "bytes_sent_wire") val bytesSentWire: Long = 0,
    @ColumnInfo(name = "bytes_received_wire") val bytesReceivedWire: Long = 0,
    @ColumnInfo(name = "bytes_sent_raw") val bytesSentRaw: Long = 0,
    @ColumnInfo(name = "bytes_received_raw") val bytesReceivedRaw: Long = 0,
)
