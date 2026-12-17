package com.aether.core.sync.groups

import com.aether.core.common.id.Ulid
import com.aether.core.database.model.ChatType
import com.aether.core.database.model.GroupRole
import com.aether.core.database.model.MemberStatus
import com.aether.core.proto.wire.EncryptedMessage
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class GroupRepositoryTest {
    private val net = GroupNetwork()
    private val alice = net.device("alice")
    private val bob = net.device("bob")
    private val carol = net.device("carol")

    private fun setup() = runBlocking { net.connectAll() }

    @Test
    fun `creating a group stores it locally and builds it on every member from the snapshot`() = runBlocking<Unit> {
        setup()
        val icon = ByteArray(512) { it.toByte() }
        val id = alice.groups.createGroup(NewGroup("  Trip   to Lisbon ", "Flights & hotels", listOf(bob.userId, carol.userId), icon))

        val local = requireNotNull(alice.db.groupDao().get(id))
        assertEquals("Trip to Lisbon", local.name)
        assertEquals(id, local.chatId)
        assertEquals(3, local.memberCount)
        assertEquals(GroupRole.OWNER, alice.db.groupDao().member(id, alice.userId)?.role)
        assertEquals(ChatType.GROUP, alice.db.chatDao().get(id)?.type)

        assertTrue(net.deliverAll() >= 2)
        listOf(bob, carol).forEach { peer ->
            val remote = requireNotNull(peer.db.groupDao().get(id))
            assertEquals("Trip to Lisbon", remote.name)
            assertEquals("Flights & hotels", remote.description)
            assertEquals(3, remote.memberCount)
            assertEquals(GroupRole.OWNER, peer.db.groupDao().member(id, alice.userId)?.role)
            assertArrayEquals(icon, peer.avatars.read(id, remote.avatarRemoteId))
        }
        // Every member's chain reached the two others through pairwise sessions, so any member can now be read.
        listOf(alice, bob, carol).forEach { member ->
            assertEquals(2, member.sentFrames.count { it.send.type == EncryptedMessage.Type.SENDER_KEY_DISTRIBUTION })
        }
        assertTrue(listOf(alice, bob, carol).all { it.failures().none { reason -> reason.startsWith("SKDM_REJECTED") } })
    }

    @Test
    fun `group name is validated and size is capped at 1024`() = runBlocking<Unit> {
        setup()
        val blank = NewGroup("   ", null, listOf(bob.userId))
        assertThrows(GroupException.Invalid::class.java) { runBlocking { alice.groups.createGroup(blank) } }
        val tooMany = (0..GroupLimits.MAX_MEMBERS).map { alice.ulids.next().toString() }
        assertThrows(GroupException.Full::class.java) { runBlocking { alice.groups.createGroup(NewGroup("Big", null, tooMany)) } }
        val max = (1 until GroupLimits.MAX_MEMBERS).map { alice.ulids.next().toString() }
        val id = alice.groups.createGroup(NewGroup("Exactly full", null, max))
        assertEquals(GroupLimits.MAX_MEMBERS, alice.db.groupDao().get(id)?.memberCount)
    }

    @Test
    fun `roles follow the hierarchy locally and on peers`() = runBlocking<Unit> {
        setup()
        val id = alice.groups.createGroup(NewGroup("Team", null, listOf(bob.userId, carol.userId)))
        net.deliverAll()

        alice.groups.setRole(id, bob.userId, GroupRole.ADMIN)
        net.deliverAll()
        assertEquals(GroupRole.ADMIN, carol.db.groupDao().member(id, bob.userId)?.role)

        // An admin may not create other admins, and a member may not change roles at all.
        assertThrows(GroupException.PermissionDenied::class.java) { runBlocking { bob.groups.setRole(id, carol.userId, GroupRole.ADMIN) } }
        assertThrows(GroupException.PermissionDenied::class.java) { runBlocking { carol.groups.setRole(id, bob.userId, GroupRole.MEMBER) } }
        bob.groups.setRole(id, carol.userId, GroupRole.MODERATOR)
        net.deliverAll()
        assertEquals(GroupRole.MODERATOR, alice.db.groupDao().member(id, carol.userId)?.role)
    }

    @Test
    fun `forged admin events from plain members are rejected by peers`() = runBlocking<Unit> {
        setup()
        val id = alice.groups.createGroup(NewGroup("Club", null, listOf(bob.userId, carol.userId)))
        net.deliverAll()
        // Carol (member) edits her local database to pretend she is admin and kicks Bob.
        carol.db.groupDao().setRole(id, carol.userId, GroupRole.ADMIN, Long.MAX_VALUE)
        carol.groups.removeMember(id, bob.userId)
        net.deliverAll()
        assertEquals(MemberStatus.ACTIVE, alice.db.groupDao().member(id, bob.userId)?.status)
        assertEquals(MemberStatus.ACTIVE, bob.db.groupDao().member(id, bob.userId)?.status)
    }

    @Test
    fun `kicking bumps the sender key epoch everywhere and leaving hands over ownership`() = runBlocking<Unit> {
        setup()
        val id = alice.groups.createGroup(NewGroup("Book club", null, listOf(bob.userId, carol.userId)))
        net.deliverAll()
        val before = requireNotNull(alice.db.groupDao().get(id)).senderKeyEpoch

        alice.groups.removeMember(id, carol.userId)
        net.deliverAll()
        assertEquals(before + 1, alice.db.groupDao().get(id)?.senderKeyEpoch)
        assertEquals(before + 1, bob.db.groupDao().get(id)?.senderKeyEpoch)
        assertEquals(MemberStatus.REMOVED, carol.db.groupDao().member(id, carol.userId)?.status)
        assertEquals(2, bob.db.groupDao().get(id)?.memberCount)

        alice.groups.leave(id)
        net.deliverAll()
        assertEquals(GroupRole.OWNER, bob.db.groupDao().member(id, bob.userId)?.role)
        assertEquals(MemberStatus.LEFT, bob.db.groupDao().member(id, alice.userId)?.status)
        assertEquals(1, bob.db.groupDao().get(id)?.memberCount)
    }

    @Test
    fun `adding members sends them a snapshot and info edits propagate`() = runBlocking<Unit> {
        setup()
        val id = alice.groups.createGroup(NewGroup("Garden", null, listOf(bob.userId)))
        net.deliverAll()
        assertNull(carol.db.groupDao().get(id))

        assertEquals(listOf(carol.userId), alice.groups.addMembers(id, listOf(carol.userId, bob.userId)))
        net.deliverAll()
        assertNotNull(carol.db.groupDao().get(id))
        assertEquals(3, bob.db.groupDao().get(id)?.memberCount)

        alice.groups.updateInfo(id, "Community garden", "Saturdays 9am")
        net.deliverAll()
        assertEquals("Community garden", carol.db.groupDao().get(id)?.name)
        assertEquals("Community garden", carol.db.chatDao().get(id)?.title)

        // Bob is a plain member and editing info is admin-only unless the toggle allows it.
        assertThrows(GroupException.PermissionDenied::class.java) { runBlocking { bob.groups.updateInfo(id, "Hijacked", null) } }
    }

    @Test
    fun `observeGroup exposes self role and member previews`() = runBlocking<Unit> {
        setup()
        val id = alice.groups.createGroup(NewGroup("Preview", null, listOf(bob.userId, carol.userId)))
        val details = requireNotNull(alice.groups.observeGroup(id).first())
        assertEquals(GroupRole.OWNER, details.selfRole)
        assertTrue(details.isAdmin)
        assertEquals(3, details.previewMembers.size)
        assertEquals(alice.userId, details.previewMembers.first().userId)
        assertTrue(details.can(GroupAction.EDIT_GROUP_INFO))
        assertEquals(listOf(bob.userId, carol.userId).sorted(), alice.groups.recipients(id).sorted())
        assertFalse(alice.groups.observeContacts().first().any { it.userId == alice.userId })
        val chat: Ulid = alice.groups.directChatWith(bob.userId)
        assertEquals(chat, alice.groups.directChatWith(bob.userId))
    }
}
