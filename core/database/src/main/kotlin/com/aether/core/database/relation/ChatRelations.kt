package com.aether.core.database.relation

import androidx.room.ColumnInfo
import androidx.room.Embedded
import androidx.room.Relation
import com.aether.core.common.id.Ulid
import com.aether.core.database.entity.AttachmentChunkEntity
import com.aether.core.database.entity.AttachmentEntity
import com.aether.core.database.entity.CallLogEntity
import com.aether.core.database.entity.ChannelEntity
import com.aether.core.database.entity.ChatEntity
import com.aether.core.database.entity.CommunityEntity
import com.aether.core.database.entity.DraftEntity
import com.aether.core.database.entity.GroupEntity
import com.aether.core.database.entity.GroupMemberEntity
import com.aether.core.database.entity.MessageEntity
import com.aether.core.database.entity.StoryEntity
import com.aether.core.database.entity.StoryViewEntity
import com.aether.core.database.entity.UserEntity
import com.aether.core.database.model.BandwidthCategory
import java.time.Instant

/** One Home-hub row: chat state, counterpart profile, last message preview, draft and group/channel info. */
data class ChatListItem(
    @Embedded val chat: ChatEntity,
    @Relation(parentColumn = "peer_user_id", entityColumn = "id")
    val peer: UserEntity?,
    @Relation(parentColumn = "last_message_id", entityColumn = "id")
    val lastMessage: MessageEntity?,
    @Relation(parentColumn = "id", entityColumn = "chat_id")
    val draft: DraftEntity?,
    @Relation(parentColumn = "id", entityColumn = "chat_id")
    val group: GroupEntity?,
    @Relation(parentColumn = "id", entityColumn = "chat_id")
    val channel: ChannelEntity?,
)

data class GroupMemberWithUser(
    @Embedded val member: GroupMemberEntity,
    @Relation(parentColumn = "user_id", entityColumn = "id")
    val user: UserEntity?,
)

data class GroupWithMembers(
    @Embedded val group: GroupEntity,
    @Relation(entity = GroupMemberEntity::class, parentColumn = "id", entityColumn = "group_id")
    val members: List<GroupMemberWithUser>,
)

data class CommunityWithGroups(
    @Embedded val community: CommunityEntity,
    @Relation(parentColumn = "id", entityColumn = "community_id")
    val groups: List<GroupEntity>,
)

data class CallLogWithPeer(
    @Embedded val call: CallLogEntity,
    @Relation(parentColumn = "peer_user_id", entityColumn = "id")
    val peer: UserEntity?,
)

/** Post-call statistics aggregated by the WebRTC stats monitor. */
data class CallQuality(
    val avgAudioBitrateKbps: Int? = null,
    val avgVideoBitrateKbps: Int? = null,
    val avgRttMs: Int? = null,
    val packetLossPercent: Float? = null,
    /** Estimated MOS 1.0–5.0. */
    val qualityScore: Float? = null,
    val bytesSent: Long = 0,
    val bytesReceived: Long = 0,
    val wasRelayed: Boolean = false,
)

data class StoryWithViews(
    @Embedded val story: StoryEntity,
    @Relation(parentColumn = "id", entityColumn = "story_id")
    val views: List<StoryViewEntity>,
)

/** Story-ring summary per author for the Home strip. */
data class StoryAuthorSummary(
    @ColumnInfo(name = "author_user_id") val authorUserId: String,
    @ColumnInfo(name = "latest_at") val latestAt: Instant,
    @ColumnInfo(name = "story_count") val storyCount: Int,
    @ColumnInfo(name = "unseen_count") val unseenCount: Int,
)

data class AttachmentWithChunks(
    @Embedded val attachment: AttachmentEntity,
    @Relation(parentColumn = "id", entityColumn = "attachment_id")
    val chunks: List<AttachmentChunkEntity>,
)

data class ReactionSummary(
    @ColumnInfo(name = "emoji") val emoji: String,
    @ColumnInfo(name = "count") val count: Int,
    @ColumnInfo(name = "includes_self") val includesSelf: Boolean,
)

data class PollOptionTally(
    @ColumnInfo(name = "option_index") val optionIndex: Int,
    @ColumnInfo(name = "text") val text: String,
    @ColumnInfo(name = "votes") val votes: Int,
)

/** Local media footprint per chat (Storage & Data manager, Phase 173). */
data class ChatStorageUsage(
    @ColumnInfo(name = "chat_id") val chatId: Ulid,
    @ColumnInfo(name = "bytes") val bytes: Long,
    @ColumnInfo(name = "files") val files: Int,
)

data class BandwidthCategoryTotal(
    @ColumnInfo(name = "category") val category: BandwidthCategory,
    @ColumnInfo(name = "bytes_wire") val bytesWire: Long,
    @ColumnInfo(name = "bytes_raw") val bytesRaw: Long,
) {
    /** Bytes saved by Zstd/ThumbHash/Opus compression. */
    val bytesSaved: Long get() = (bytesRaw - bytesWire).coerceAtLeast(0)
}
