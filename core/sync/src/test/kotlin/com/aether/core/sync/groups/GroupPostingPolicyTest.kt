package com.aether.core.sync.groups

import com.aether.core.common.id.Ulid
import com.aether.core.database.entity.ChatEntity
import com.aether.core.database.entity.GroupEntity
import com.aether.core.database.entity.GroupMemberEntity
import com.aether.core.database.entity.GroupPermissions
import com.aether.core.database.model.ChatType
import com.aether.core.database.model.GroupRole
import com.aether.core.database.model.MemberStatus
import com.aether.core.database.model.MessageStatus
import com.aether.core.sync.chat.Mentions
import com.aether.core.sync.chat.OutgoingContent
import com.aether.core.sync.chat.OutgoingMention
import com.aether.core.sync.testing.ChatHarness
import com.aether.core.sync.testing.Fixtures
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** Phase 111 — permission toggles and Slow Mode are enforced before a group message is queued. */
@RunWith(RobolectricTestRunner::class)
class GroupPostingPolicyTest {
    private val h = ChatHarness(guard = { db -> GroupPostingPolicy(db.groupDao(), db.messageDao()) { Fixtures.SELF } })

    @After
    fun tearDown() = h.close()

    private suspend fun seedGroup(
        role: GroupRole = GroupRole.MEMBER,
        permissions: Long = GroupPermissions.DEFAULT,
        slowMode: SlowMode = SlowMode.OFF,
        announcement: Boolean = false,
    ): Ulid {
        val id = h.fx.ulids.next()
        val at = h.fx.now()
        h.db.userDao().upsertAll(listOf(h.fx.user(Fixtures.SELF), h.fx.user(Fixtures.PEER)))
        h.db.groupDao().create(
            ChatEntity(id = id, type = ChatType.GROUP, title = "Team", createdAt = at, updatedAt = at),
            GroupEntity(
                id = id,
                chatId = id,
                name = "Team",
                createdBy = Fixtures.PEER,
                permissions = permissions,
                slowModeSeconds = slowMode.seconds,
                isAnnouncement = announcement,
                createdAt = at,
                updatedAt = at,
            ),
            listOf(
                GroupMemberEntity(id, Fixtures.PEER, GroupRole.OWNER, MemberStatus.ACTIVE, joinedAt = at),
                GroupMemberEntity(id, Fixtures.SELF, role, MemberStatus.ACTIVE, joinedAt = at),
            ),
        )
        return id
    }

    private suspend fun status(id: Ulid) = h.db.messageDao().get(id)?.status

    private val poll = OutgoingContent.Poll("Lunch?", listOf("Pizza", "Sushi"))

    @Test
    fun `slow mode schedules the next post for when the interval has elapsed`() = runBlocking<Unit> {
        val group = seedGroup(slowMode = SlowMode.THIRTY_SECONDS)
        val first = h.messages.send(group, OutgoingContent.Text("one")).messageId
        assertEquals(MessageStatus.QUEUED, status(first))
        val sentAt = requireNotNull(h.db.messageDao().get(first)).timestamp

        h.clock.advanceBy(5_000)
        val second = h.messages.send(group, OutgoingContent.Text("two")).messageId
        assertEquals(MessageStatus.SCHEDULED, status(second))
        assertEquals(sentAt.plusSeconds(30), h.db.messageDao().get(second)?.scheduledAt)

        // A third post queues behind the throttled one.
        val third = h.messages.send(group, OutgoingContent.Text("three")).messageId
        assertEquals(sentAt.plusSeconds(60), h.db.messageDao().get(third)?.scheduledAt)
    }

    @Test
    fun `disabled toggles store the post as failed and never queue it`() = runBlocking<Unit> {
        val group = seedGroup(permissions = GroupPermissions.SEND_MESSAGES)
        val denied = h.messages.send(group, poll).messageId
        assertEquals(MessageStatus.FAILED, status(denied))
        assertNull(h.db.outboxDao().get(denied))
        assertEquals(MessageStatus.QUEUED, status(h.messages.send(group, OutgoingContent.Text("still fine")).messageId))

        val muted = seedGroup(permissions = 0)
        assertEquals(MessageStatus.FAILED, status(h.messages.send(muted, OutgoingContent.Text("hello")).messageId))
    }

    @Test
    fun `admins are exempt from toggles and slow mode while announcement feeds are admin-only`() = runBlocking<Unit> {
        val group = seedGroup(role = GroupRole.ADMIN, permissions = 0, slowMode = SlowMode.FIVE_MINUTES)
        assertEquals(MessageStatus.QUEUED, status(h.messages.send(group, OutgoingContent.Text("one")).messageId))
        assertEquals(MessageStatus.QUEUED, status(h.messages.send(group, OutgoingContent.Text("two")).messageId))
        assertEquals(MessageStatus.QUEUED, status(h.messages.send(group, poll).messageId))

        val feed = seedGroup(announcement = true)
        assertEquals(MessageStatus.FAILED, status(h.messages.send(feed, OutgoingContent.Text("hi all")).messageId))
    }

    @Test
    fun `only admins may mention everyone`() = runBlocking<Unit> {
        val everyone = OutgoingContent.Text("@everyone hi", listOf(OutgoingMention(0, 9, Mentions.EVERYONE)))
        val asMember = seedGroup()
        assertEquals(MessageStatus.FAILED, status(h.messages.send(asMember, everyone).messageId))
        val asAdmin = seedGroup(role = GroupRole.ADMIN)
        val sent = h.messages.send(asAdmin, everyone).messageId
        assertEquals(MessageStatus.QUEUED, status(sent))
        assertEquals(listOf(Mentions.EVERYONE), h.db.messageDao().getWithRelations(sent)?.mentions?.map { it.userId })
    }

    @Test
    fun `direct chats are never restricted`() = runBlocking<Unit> {
        val chat = h.fx.seedChat(h.db)
        assertEquals(MessageStatus.QUEUED, status(h.messages.send(chat.id, OutgoingContent.Text("a")).messageId))
        assertEquals(MessageStatus.QUEUED, status(h.messages.send(chat.id, OutgoingContent.Text("b")).messageId))
    }

    @Test
    fun `unknown slow mode intervals round up`() {
        assertEquals(SlowMode.OFF, SlowMode.fromSeconds(0))
        assertEquals(SlowMode.THIRTY_SECONDS, SlowMode.fromSeconds(11))
        assertEquals(SlowMode.FIVE_MINUTES, SlowMode.fromSeconds(3_600))
    }
}
