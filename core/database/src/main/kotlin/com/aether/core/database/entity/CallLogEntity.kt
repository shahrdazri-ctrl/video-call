package com.aether.core.database.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey
import com.aether.core.common.id.Ulid
import com.aether.core.database.model.CallDirection
import com.aether.core.database.model.CallOutcome
import com.aether.core.database.model.CallType
import java.time.Instant

/** One entry of the Call History hub (Phase 159) including the post-call quality summary. */
@Entity(
    tableName = "call_logs",
    foreignKeys = [
        ForeignKey(entity = ChatEntity::class, parentColumns = ["id"], childColumns = ["chat_id"], onDelete = ForeignKey.SET_NULL),
    ],
    indices = [
        Index(value = ["started_at"]),
        Index(value = ["chat_id", "started_at"]),
        Index(value = ["outcome", "is_read"]),
    ],
)
data class CallLogEntity(
    @PrimaryKey @ColumnInfo(name = "id") val id: Ulid,
    /** Signaling call id shared by all participants (dedupes logs across linked devices). */
    @ColumnInfo(name = "call_id") val callId: String,
    @ColumnInfo(name = "chat_id") val chatId: Ulid? = null,
    @ColumnInfo(name = "peer_user_id") val peerUserId: String? = null,
    @ColumnInfo(name = "direction") val direction: CallDirection,
    @ColumnInfo(name = "type") val type: CallType,
    @ColumnInfo(name = "outcome") val outcome: CallOutcome,
    @ColumnInfo(name = "started_at") val startedAt: Instant,
    @ColumnInfo(name = "connected_at") val connectedAt: Instant? = null,
    @ColumnInfo(name = "ended_at") val endedAt: Instant? = null,
    @ColumnInfo(name = "participant_count") val participantCount: Int = 2,
    @ColumnInfo(name = "avg_audio_bitrate_kbps") val avgAudioBitrateKbps: Int? = null,
    @ColumnInfo(name = "avg_video_bitrate_kbps") val avgVideoBitrateKbps: Int? = null,
    @ColumnInfo(name = "avg_rtt_ms") val avgRttMs: Int? = null,
    @ColumnInfo(name = "packet_loss_percent") val packetLossPercent: Float? = null,
    /** Estimated MOS 1.0–5.0. */
    @ColumnInfo(name = "quality_score") val qualityScore: Float? = null,
    @ColumnInfo(name = "bytes_sent") val bytesSent: Long = 0,
    @ColumnInfo(name = "bytes_received") val bytesReceived: Long = 0,
    @ColumnInfo(name = "was_relayed") val wasRelayed: Boolean = false,
    /** Missed calls stay unread until the Calls tab is opened (badge counter). */
    @ColumnInfo(name = "is_read") val isRead: Boolean = true,
) {
    val durationSeconds: Long
        get() {
            val start = connectedAt ?: return 0
            val end = endedAt ?: return 0
            return (end.toEpochMilli() - start.toEpochMilli()).coerceAtLeast(0) / 1_000
        }
}
