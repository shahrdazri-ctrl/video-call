package com.aether.core.sync.groups

import com.aether.core.common.id.Ulid
import com.aether.core.database.entity.GroupEntity
import com.aether.core.database.model.GroupRole
import com.aether.core.database.model.MemberStatus
import java.time.Instant

/** The local account, resolved lazily (registration may complete after the graph is built). */
fun interface SelfUserId {
    suspend operator fun invoke(): String
}

/** A group as the UI renders it, with the local user's own standing. */
data class GroupDetails(
    val group: GroupEntity,
    val selfRole: GroupRole,
    val selfStatus: MemberStatus,
    /** First members (by role, then join time) for the collage avatar. */
    val previewMembers: List<GroupMemberSummary>,
    val pendingJoinRequests: Int,
) {
    val id: Ulid get() = group.id
    val isMember: Boolean get() = selfStatus == MemberStatus.ACTIVE
    val isAdmin: Boolean get() = isMember && GroupPermissionEngine.isAdmin(selfRole)
    val isStaff: Boolean get() = isMember && GroupPermissionEngine.isStaff(selfRole)

    fun can(action: GroupAction): Boolean = isMember && GroupPermissionEngine.can(selfRole, group.permissions, action)
}

/** One row of the virtualized member list. */
data class GroupMemberSummary(
    val userId: String,
    val displayName: String,
    val username: String?,
    val avatarPath: String?,
    val role: GroupRole,
    val status: MemberStatus,
    val joinedAt: Instant,
    val isSelf: Boolean,
)

/** A contact offered by the create-group picker. */
data class ContactCandidate(
    val userId: String,
    val displayName: String,
    val username: String?,
    val avatarPath: String?,
    val about: String?,
)

/** Everything the create flow collects. */
data class NewGroup(
    val name: String,
    val description: String?,
    val memberIds: List<String>,
    /** Compressed square JPEG (≤ [GroupLimits.MAX_AVATAR_BYTES]), or `null` for the member collage. */
    val avatarJpeg: ByteArray? = null,
    val communityId: Ulid? = null,
    val isAnnouncement: Boolean = false,
    val permissions: Long? = null,
)

object GroupLimits {
    const val MAX_MEMBERS = GroupEntity.MAX_MEMBERS
    const val MAX_NAME_LENGTH = 100
    const val MAX_DESCRIPTION_LENGTH = 2_048
    const val MAX_AVATAR_BYTES = 48 * 1024

    fun normalizeName(name: String): String = name.trim().replace(WHITESPACE, " ")

    fun validName(name: String): Boolean = normalizeName(name).let { it.isNotEmpty() && it.length <= MAX_NAME_LENGTH }

    private val WHITESPACE = Regex("\\s+")
}

/** Why a group operation was refused (never contains PII; may be logged). */
sealed class GroupException(message: String) : IllegalStateException(message) {
    class NotFound : GroupException("group not found")

    class PermissionDenied(val action: String) : GroupException("permission denied: $action")

    class Invalid(reason: String) : GroupException(reason)

    class Full(limit: Int) : GroupException("group is full ($limit)")
}
