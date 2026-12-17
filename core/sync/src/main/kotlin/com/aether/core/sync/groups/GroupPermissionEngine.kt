package com.aether.core.sync.groups

import com.aether.core.database.entity.GroupPermissions
import com.aether.core.database.model.GroupRole

/**
 * Per-group permission toggles (Phase 111). Each action maps to a bit of `GroupEntity.permissions`; a set bit means
 * plain members may perform it. Owners and admins may always perform every action.
 */
enum class GroupAction(val flag: Long) {
    SEND_MESSAGES(GroupPermissions.SEND_MESSAGES),
    SEND_MEDIA(GroupPermissions.SEND_MEDIA),
    CREATE_POLLS(GroupPermissions.CREATE_POLLS),
    EDIT_GROUP_INFO(GroupPermissions.EDIT_GROUP_INFO),
    ADD_MEMBERS(GroupPermissions.ADD_MEMBERS),
    APPROVE_JOIN_REQUESTS(GroupPolicyFlags.APPROVE_JOIN_REQUESTS),
}

/** Flags that extend [GroupPermissions] (bits 0–6 live in `:core:database`). */
object GroupPolicyFlags {
    /** Members (not only admins/moderators) may approve pending join requests. */
    const val APPROVE_JOIN_REQUESTS = 1L shl 7

    /** New groups: members may chat, share media, create polls and start calls; admins manage everything else. */
    const val DEFAULT_PERMISSIONS = GroupPermissions.DEFAULT

    /** Every toggle exposed by the permissions screen, in display order. */
    val TOGGLES: List<GroupAction> = GroupAction.entries

    /** Mask of all toggle bits; unknown bits received from newer clients are preserved untouched. */
    val TOGGLE_MASK: Long = GroupAction.entries.fold(0L) { acc, action -> acc or action.flag }

    fun with(mask: Long, action: GroupAction, enabled: Boolean): Long = if (enabled) mask or action.flag else mask and action.flag.inv()
}

/** Slow Mode intervals (Phase 111); [seconds] is what `GroupEntity.slowModeSeconds` stores. */
enum class SlowMode(val seconds: Int) {
    OFF(0),
    TEN_SECONDS(10),
    THIRTY_SECONDS(30),
    ONE_MINUTE(60),
    FIVE_MINUTES(300),
    ;

    val millis: Long get() = seconds * 1_000L

    companion object {
        /** Unknown values (a newer client's interval) round up to the next supported step, never down. */
        fun fromSeconds(seconds: Int): SlowMode = when {
            seconds <= 0 -> OFF
            else -> entries.firstOrNull { it.seconds >= seconds } ?: FIVE_MINUTES
        }
    }
}

/**
 * Role hierarchy (owner > admin > moderator > member) and permission checks shared by the repositories (which
 * enforce them before writing) and the UI (which hides controls the local user cannot use). Every inbound group event
 * is validated with the same rules against the sender's locally known role, so a malicious member cannot grant
 * themselves powers by crafting events.
 */
object GroupPermissionEngine {
    /** Smaller = more privileged. */
    fun rank(role: GroupRole): Int = when (role) {
        GroupRole.OWNER -> 0
        GroupRole.ADMIN -> 1
        GroupRole.MODERATOR -> 2
        GroupRole.MEMBER -> 3
        GroupRole.UNKNOWN -> 4
    }

    fun isAdmin(role: GroupRole): Boolean = role == GroupRole.OWNER || role == GroupRole.ADMIN

    fun isStaff(role: GroupRole): Boolean = isAdmin(role) || role == GroupRole.MODERATOR

    /**
     * Whether [role] may perform [action] in a group whose toggles are [permissions]. Moderators share the members'
     * toggles except join approvals, which are part of their moderation duty.
     */
    fun can(role: GroupRole, permissions: Long, action: GroupAction): Boolean = when {
        role == GroupRole.UNKNOWN -> false
        isAdmin(role) -> true
        role == GroupRole.MODERATOR && action == GroupAction.APPROVE_JOIN_REQUESTS -> true
        else -> GroupPermissions.has(permissions, action.flag)
    }

    /** Announcement feeds (community announcements) are read-only for everyone except admins. */
    fun canPost(role: GroupRole, permissions: Long, isAnnouncement: Boolean, media: Boolean = false): Boolean = when {
        isAnnouncement -> isAdmin(role)
        media -> can(role, permissions, GroupAction.SEND_MESSAGES) && can(role, permissions, GroupAction.SEND_MEDIA)
        else -> can(role, permissions, GroupAction.SEND_MESSAGES)
    }

    /** Only admins may edit the permission toggles, slow mode and join approval. */
    fun canEditPolicy(role: GroupRole): Boolean = isAdmin(role)

    /** `@everyone` pings every member, so it is reserved to admins (Phase 112). */
    fun canMentionEveryone(role: GroupRole): Boolean = isAdmin(role)

    /** Admins are exempt from slow mode; moderators and members are throttled. */
    fun exemptFromSlowMode(role: GroupRole): Boolean = isAdmin(role)

    /** Removing someone requires strictly outranking them; moderators may remove plain members only. */
    fun canRemove(actor: GroupRole, target: GroupRole): Boolean =
        isStaff(actor) && target != GroupRole.OWNER && rank(actor) < rank(target)

    /** Read and append the Admin Action Log. */
    fun canReadAdminLog(role: GroupRole): Boolean = isAdmin(role)

    /**
     * Role changes: only the owner may transfer ownership or grant/revoke admin, and admins may move people between
     * moderator and member. The owner's own role only changes through an ownership transfer.
     */
    fun canChangeRole(actor: GroupRole, current: GroupRole, newRole: GroupRole): Boolean = when {
        newRole == current || newRole == GroupRole.UNKNOWN || current == GroupRole.OWNER -> false
        newRole == GroupRole.OWNER -> actor == GroupRole.OWNER
        actor == GroupRole.OWNER -> true
        actor == GroupRole.ADMIN -> current != GroupRole.ADMIN && newRole != GroupRole.ADMIN
        else -> false
    }

    /** Roles [actor] could assign to someone currently holding [current] (for the member action sheet). */
    fun assignableRoles(actor: GroupRole, current: GroupRole): List<GroupRole> =
        listOf(GroupRole.ADMIN, GroupRole.MODERATOR, GroupRole.MEMBER).filter { canChangeRole(actor, current, it) }
}
