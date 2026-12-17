package com.aether.core.sync.groups

import com.aether.core.database.entity.GroupPermissions
import com.aether.core.database.model.GroupRole
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.EnumSource

class GroupPermissionEngineTest {
    @ParameterizedTest
    @EnumSource(GroupAction::class)
    fun `admins and owners can do everything even with every toggle off`(action: GroupAction) {
        assertTrue(GroupPermissionEngine.can(GroupRole.OWNER, 0L, action))
        assertTrue(GroupPermissionEngine.can(GroupRole.ADMIN, 0L, action))
        assertFalse(GroupPermissionEngine.can(GroupRole.MEMBER, 0L, action))
        assertFalse(GroupPermissionEngine.can(GroupRole.UNKNOWN, -1L, action))
    }

    @ParameterizedTest
    @EnumSource(GroupAction::class)
    fun `members follow the toggle`(action: GroupAction) {
        assertTrue(GroupPermissionEngine.can(GroupRole.MEMBER, action.flag, action))
        assertFalse(GroupPermissionEngine.can(GroupRole.MEMBER, GroupPolicyFlags.TOGGLE_MASK and action.flag.inv(), action))
    }

    @Test
    fun `moderators always approve join requests but otherwise follow toggles`() {
        assertTrue(GroupPermissionEngine.can(GroupRole.MODERATOR, 0L, GroupAction.APPROVE_JOIN_REQUESTS))
        assertFalse(GroupPermissionEngine.can(GroupRole.MODERATOR, 0L, GroupAction.EDIT_GROUP_INFO))
        assertTrue(GroupPermissionEngine.can(GroupRole.MODERATOR, GroupPermissions.EDIT_GROUP_INFO, GroupAction.EDIT_GROUP_INFO))
    }

    @Test
    fun `defaults let members chat and share media but not manage`() {
        val defaults = GroupPolicyFlags.DEFAULT_PERMISSIONS
        assertTrue(GroupPermissionEngine.can(GroupRole.MEMBER, defaults, GroupAction.SEND_MESSAGES))
        assertTrue(GroupPermissionEngine.can(GroupRole.MEMBER, defaults, GroupAction.SEND_MEDIA))
        assertTrue(GroupPermissionEngine.can(GroupRole.MEMBER, defaults, GroupAction.CREATE_POLLS))
        assertFalse(GroupPermissionEngine.can(GroupRole.MEMBER, defaults, GroupAction.EDIT_GROUP_INFO))
        assertFalse(GroupPermissionEngine.can(GroupRole.MEMBER, defaults, GroupAction.ADD_MEMBERS))
        assertFalse(GroupPermissionEngine.can(GroupRole.MEMBER, defaults, GroupAction.APPROVE_JOIN_REQUESTS))
    }

    @Test
    fun `removal requires strictly outranking the target and never touches the owner`() {
        assertTrue(GroupPermissionEngine.canRemove(GroupRole.OWNER, GroupRole.ADMIN))
        assertTrue(GroupPermissionEngine.canRemove(GroupRole.ADMIN, GroupRole.MODERATOR))
        assertTrue(GroupPermissionEngine.canRemove(GroupRole.MODERATOR, GroupRole.MEMBER))
        assertFalse(GroupPermissionEngine.canRemove(GroupRole.ADMIN, GroupRole.ADMIN))
        assertFalse(GroupPermissionEngine.canRemove(GroupRole.MODERATOR, GroupRole.MODERATOR))
        assertFalse(GroupPermissionEngine.canRemove(GroupRole.MEMBER, GroupRole.MEMBER))
        assertFalse(GroupPermissionEngine.canRemove(GroupRole.ADMIN, GroupRole.OWNER))
    }

    @Test
    fun `role changes follow the hierarchy`() {
        assertEquals(
            listOf(GroupRole.ADMIN, GroupRole.MODERATOR),
            GroupPermissionEngine.assignableRoles(GroupRole.OWNER, GroupRole.MEMBER),
        )
        assertEquals(listOf(GroupRole.MODERATOR), GroupPermissionEngine.assignableRoles(GroupRole.ADMIN, GroupRole.MEMBER))
        assertEquals(emptyList<GroupRole>(), GroupPermissionEngine.assignableRoles(GroupRole.ADMIN, GroupRole.ADMIN))
        assertEquals(emptyList<GroupRole>(), GroupPermissionEngine.assignableRoles(GroupRole.MODERATOR, GroupRole.MEMBER))
        assertTrue(GroupPermissionEngine.canChangeRole(GroupRole.OWNER, GroupRole.ADMIN, GroupRole.OWNER))
        assertFalse(GroupPermissionEngine.canChangeRole(GroupRole.ADMIN, GroupRole.MEMBER, GroupRole.OWNER))
        assertFalse(GroupPermissionEngine.canChangeRole(GroupRole.OWNER, GroupRole.OWNER, GroupRole.MEMBER))
    }

    @Test
    fun `everyone mentions, policy edits and announcement posting are admin-only`() {
        assertTrue(GroupPermissionEngine.canMentionEveryone(GroupRole.ADMIN))
        assertFalse(GroupPermissionEngine.canMentionEveryone(GroupRole.MODERATOR))
        assertFalse(GroupPermissionEngine.canEditPolicy(GroupRole.MODERATOR))
        assertTrue(GroupPermissionEngine.canPost(GroupRole.ADMIN, 0L, isAnnouncement = true))
        assertFalse(GroupPermissionEngine.canPost(GroupRole.MEMBER, -1L, isAnnouncement = true))
        assertFalse(GroupPermissionEngine.canPost(GroupRole.MEMBER, GroupPermissions.SEND_MESSAGES, isAnnouncement = false, media = true))
    }
}
