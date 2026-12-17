package com.aether.core.sync.groups

import com.aether.core.database.entity.GroupPermissions
import com.aether.core.database.model.GroupRole
import java.time.Instant
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** Phase 111 — group policy propagation, inbound enforcement and the encrypted Admin Action Log. */
@RunWith(RobolectricTestRunner::class)
class GroupPolicyAndAdminLogTest {
    private val net = GroupNetwork()
    private val alice = net.device("alice")
    private val bob = net.device("bob")
    private val carol = net.device("carol")

    private suspend fun newGroup(): com.aether.core.common.id.Ulid {
        net.connectAll()
        val id = alice.groups.createGroup(NewGroup("Ops", null, listOf(bob.userId, carol.userId)))
        net.deliverAll()
        return id
    }

    @Test
    fun `admins change the policy and every member converges`() = runBlocking<Unit> {
        val id = newGroup()
        val toggles = GroupPermissions.SEND_MESSAGES or GroupPermissions.CREATE_POLLS
        alice.groups.setPolicy(id, toggles, SlowMode.ONE_MINUTE, joinApproval = true)
        net.deliverAll()
        listOf(alice, bob, carol).forEach { device ->
            val group = requireNotNull(device.db.groupDao().get(id))
            assertEquals(toggles, group.permissions and GroupPolicyFlags.TOGGLE_MASK)
            assertEquals(60, group.slowModeSeconds)
            assertTrue(group.joinApprovalRequired)
        }
        assertThrows(GroupException.PermissionDenied::class.java) {
            runBlocking { bob.groups.setPolicy(id, 0, SlowMode.OFF, joinApproval = false) }
        }
    }

    @Test
    fun `forged policy events and disallowed posts are dropped by peers`() = runBlocking<Unit> {
        val id = newGroup()
        // Carol pretends locally to be an admin and mutes everyone.
        carol.db.groupDao().setRole(id, carol.userId, GroupRole.ADMIN, Long.MAX_VALUE)
        carol.groups.setPolicy(id, 0, SlowMode.FIVE_MINUTES, joinApproval = false)
        net.deliverAll()
        assertEquals(GroupPermissions.DEFAULT, bob.db.groupDao().get(id)?.permissions)

        alice.groups.setPolicy(id, 0, SlowMode.OFF, joinApproval = false)
        net.deliverAll()
        val before = bob.db.messageDao().countNewerThan(id, Instant.EPOCH)
        // A modified client bypasses its own guard; Bob still refuses the post.
        carol.sendGroupText(id, "can you hear me?")
        alice.sendGroupText(id, "admins may still post")
        net.deliverAll()
        assertEquals(before + 1, bob.db.messageDao().countNewerThan(id, Instant.EPOCH))
    }

    @Test
    fun `the admin log is encrypted, shared with promoted admins and invisible to members`() = runBlocking<Unit> {
        val id = newGroup()
        alice.groups.setRole(id, bob.userId, GroupRole.ADMIN)
        net.deliverAll()
        assertTrue(bob.adminLog.hasKey(id))
        assertFalse(carol.adminLog.hasKey(id))

        alice.groups.setPolicy(id, GroupPermissions.SEND_MESSAGES, SlowMode.TEN_SECONDS, joinApproval = false)
        alice.groups.removeMember(id, carol.userId)
        net.deliverAll()

        val aliceLog = alice.groups.observeAdminLog(id).first()
        assertEquals(
            listOf(AdminAction.MEMBER_REMOVED, AdminAction.POLICY_CHANGED, AdminAction.ROLE_CHANGED, AdminAction.GROUP_CREATED),
            aliceLog.map { it.action },
        )
        val bobLog = bob.groups.observeAdminLog(id).first()
        // Bob was already an admin when his own promotion was logged; earlier history stays with the older admins.
        assertEquals(listOf(AdminAction.MEMBER_REMOVED, AdminAction.POLICY_CHANGED, AdminAction.ROLE_CHANGED), bobLog.map { it.action })
        assertEquals(listOf(carol.userId), bobLog.first().targets)
        assertEquals(alice.userId, bobLog.first().actor)
        assertTrue(carol.groups.observeAdminLog(id).first().isEmpty())

        // Stored entries are sealed: the plaintext user id never appears on disk.
        val onDisk = requireNotNull(bob.adminLogDir.listFiles()).single().readBytes().decodeToString(throwOnInvalidSequence = false)
        assertFalse(onDisk.contains(carol.userId))

        // Bob writes his own entries, which reach Alice.
        net.clock.advanceBy(1_000)
        bob.groups.updateInfo(id, "Ops room", null)
        net.deliverAll()
        assertEquals(AdminAction.INFO_CHANGED, alice.groups.observeAdminLog(id).first().first().action)
    }
}
