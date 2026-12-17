package com.aether.core.database.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey
import com.aether.core.common.id.Ulid
import com.aether.core.database.model.ChannelRole
import com.aether.core.database.model.ImmutableBytes
import java.time.Instant

/**
 * Asymmetric 1-to-many broadcast channel (Phase 114). Posts live in the channel's [chatId] timeline;
 * comments go to the optional linked [discussionGroupId]. [pollCursor] drives ultra-low-bandwidth delta polling.
 */
@Entity(
    tableName = "channels",
    foreignKeys = [
        ForeignKey(entity = ChatEntity::class, parentColumns = ["id"], childColumns = ["chat_id"], onDelete = ForeignKey.CASCADE),
        ForeignKey(
            entity = GroupEntity::class,
            parentColumns = ["id"],
            childColumns = ["discussion_group_id"],
            onDelete = ForeignKey.SET_NULL,
        ),
    ],
    indices = [
        Index(value = ["chat_id"], unique = true),
        Index(value = ["handle"], unique = true),
        Index(value = ["discussion_group_id"]),
    ],
)
data class ChannelEntity(
    @PrimaryKey @ColumnInfo(name = "id") val id: Ulid,
    @ColumnInfo(name = "chat_id") val chatId: Ulid,
    @ColumnInfo(name = "handle") val handle: String? = null,
    @ColumnInfo(name = "name") val name: String,
    @ColumnInfo(name = "description") val description: String? = null,
    @ColumnInfo(name = "avatar_remote_id") val avatarRemoteId: String? = null,
    @ColumnInfo(name = "avatar_thumb_hash") val avatarThumbHash: ImmutableBytes? = null,
    @ColumnInfo(name = "subscriber_count") val subscriberCount: Long = 0,
    @ColumnInfo(name = "self_role") val selfRole: ChannelRole = ChannelRole.SUBSCRIBER,
    @ColumnInfo(name = "is_verified") val isVerified: Boolean = false,
    @ColumnInfo(name = "discussion_group_id") val discussionGroupId: Ulid? = null,
    @ColumnInfo(name = "poll_cursor") val pollCursor: String? = null,
    @ColumnInfo(name = "created_at") val createdAt: Instant,
    @ColumnInfo(name = "updated_at") val updatedAt: Instant,
)
