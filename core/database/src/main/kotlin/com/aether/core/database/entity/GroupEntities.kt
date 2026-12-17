package com.aether.core.database.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey
import com.aether.core.common.id.Ulid
import com.aether.core.database.model.GroupRole
import com.aether.core.database.model.ImmutableBytes
import com.aether.core.database.model.MemberStatus
import java.time.Instant

/**
 * An E2EE group (up to [maxMembers] = 1,024). Every group owns exactly one [ChatEntity] timeline ([chatId]).
 * [permissions] is a [GroupPermissions] bitmask; [senderKeyEpoch] increments on every membership change so the
 * crypto layer knows when Sender Keys must be rotated (Phase 048).
 */
@Entity(
    tableName = "groups",
    foreignKeys = [
        ForeignKey(entity = ChatEntity::class, parentColumns = ["id"], childColumns = ["chat_id"], onDelete = ForeignKey.CASCADE),
        ForeignKey(
            entity = CommunityEntity::class,
            parentColumns = ["id"],
            childColumns = ["community_id"],
            onDelete = ForeignKey.SET_NULL,
        ),
    ],
    indices = [
        Index(value = ["chat_id"], unique = true),
        Index(value = ["community_id"]),
        Index(value = ["invite_link_token"], unique = true),
    ],
)
data class GroupEntity(
    @PrimaryKey @ColumnInfo(name = "id") val id: Ulid,
    @ColumnInfo(name = "chat_id") val chatId: Ulid,
    @ColumnInfo(name = "community_id") val communityId: Ulid? = null,
    @ColumnInfo(name = "name") val name: String,
    @ColumnInfo(name = "description") val description: String? = null,
    @ColumnInfo(name = "avatar_remote_id") val avatarRemoteId: String? = null,
    @ColumnInfo(name = "avatar_thumb_hash") val avatarThumbHash: ImmutableBytes? = null,
    @ColumnInfo(name = "created_by") val createdBy: String,
    @ColumnInfo(name = "member_count") val memberCount: Int = 0,
    @ColumnInfo(name = "max_members") val maxMembers: Int = MAX_MEMBERS,
    @ColumnInfo(name = "permissions") val permissions: Long = GroupPermissions.DEFAULT,
    /** 0 = off; otherwise one of 10, 30, 60, 300 seconds (Phase 111). */
    @ColumnInfo(name = "slow_mode_seconds") val slowModeSeconds: Int = 0,
    @ColumnInfo(name = "join_approval_required") val joinApprovalRequired: Boolean = false,
    @ColumnInfo(name = "invite_link_token") val inviteLinkToken: String? = null,
    /** Topic group that serves as a community's read-only announcement feed. */
    @ColumnInfo(name = "is_announcement") val isAnnouncement: Boolean = false,
    @ColumnInfo(name = "sender_key_epoch") val senderKeyEpoch: Long = 0,
    @ColumnInfo(name = "created_at") val createdAt: Instant,
    @ColumnInfo(name = "updated_at") val updatedAt: Instant,
    @ColumnInfo(name = "hlc") val hlc: Long = 0,
) {
    companion object {
        const val MAX_MEMBERS = 1_024
    }
}

/** Bit flags for [GroupEntity.permissions]: a set bit means "members (not only admins) may …". */
object GroupPermissions {
    const val SEND_MESSAGES = 1L shl 0
    const val SEND_MEDIA = 1L shl 1
    const val CREATE_POLLS = 1L shl 2
    const val EDIT_GROUP_INFO = 1L shl 3
    const val ADD_MEMBERS = 1L shl 4
    const val PIN_MESSAGES = 1L shl 5
    const val START_CALLS = 1L shl 6
    const val DEFAULT = SEND_MESSAGES or SEND_MEDIA or CREATE_POLLS or START_CALLS

    fun has(mask: Long, flag: Long): Boolean = mask and flag == flag
}

/**
 * Membership of one user in one group. No foreign key to `users`: large groups reference members whose profile
 * has not been fetched yet; the profile row arrives lazily.
 */
@Entity(
    tableName = "group_members",
    primaryKeys = ["group_id", "user_id"],
    foreignKeys = [
        ForeignKey(entity = GroupEntity::class, parentColumns = ["id"], childColumns = ["group_id"], onDelete = ForeignKey.CASCADE),
    ],
    indices = [Index(value = ["user_id"]), Index(value = ["group_id", "status", "role"])],
)
data class GroupMemberEntity(
    @ColumnInfo(name = "group_id") val groupId: Ulid,
    @ColumnInfo(name = "user_id") val userId: String,
    @ColumnInfo(name = "role") val role: GroupRole = GroupRole.MEMBER,
    @ColumnInfo(name = "status") val status: MemberStatus = MemberStatus.ACTIVE,
    @ColumnInfo(name = "added_by") val addedBy: String? = null,
    @ColumnInfo(name = "joined_at") val joinedAt: Instant,
    @ColumnInfo(name = "hlc") val hlc: Long = 0,
)

/** Umbrella grouping several topic groups plus a read-only announcement feed (Phase 113). */
@Entity(
    tableName = "communities",
    foreignKeys = [
        ForeignKey(
            entity = ChatEntity::class,
            parentColumns = ["id"],
            childColumns = ["announcement_chat_id"],
            onDelete = ForeignKey.SET_NULL,
        ),
    ],
    indices = [Index(value = ["announcement_chat_id"])],
)
data class CommunityEntity(
    @PrimaryKey @ColumnInfo(name = "id") val id: Ulid,
    @ColumnInfo(name = "name") val name: String,
    @ColumnInfo(name = "description") val description: String? = null,
    @ColumnInfo(name = "avatar_remote_id") val avatarRemoteId: String? = null,
    @ColumnInfo(name = "avatar_thumb_hash") val avatarThumbHash: ImmutableBytes? = null,
    @ColumnInfo(name = "announcement_chat_id") val announcementChatId: Ulid? = null,
    @ColumnInfo(name = "self_role") val selfRole: GroupRole = GroupRole.MEMBER,
    @ColumnInfo(name = "created_by") val createdBy: String,
    @ColumnInfo(name = "created_at") val createdAt: Instant,
    @ColumnInfo(name = "updated_at") val updatedAt: Instant,
)
