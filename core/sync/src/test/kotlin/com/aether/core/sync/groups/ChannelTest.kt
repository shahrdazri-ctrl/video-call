package com.aether.core.sync.groups

import com.aether.core.common.id.Ulid
import com.aether.core.database.model.ChannelRole
import com.aether.core.database.model.MessageStatus
import com.aether.core.proto.WireIds
import com.aether.core.proto.WireIds.toByteString
import com.aether.core.proto.wire.EncryptedMessage
import com.aether.core.sync.chat.OutgoingContent
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** Phase 114 — broadcast channels: one ciphertext per post, private subscriber lists, delta counters. */
@RunWith(RobolectricTestRunner::class)
class ChannelTest {
    private val net = GroupNetwork()
    private val alice = net.device("alice")
    private val bob = net.device("bob")
    private val carol = net.device("carol")

    @Test
    fun persianHandleSurvivesSubscription() = runBlocking<Unit> {
        net.connectAll()
        val id = alice.channels.createChannel(NewChannel("کوهنوردی", null, "@كوه_۱۲", withDiscussion = false))
        val invite = requireNotNull(alice.channels.observeChannel(id).first()?.invite)
        bob.channels.subscribe(invite)
        net.deliverAll()
        assertEquals("کوه_12", bob.channels.observeChannel(id).first()?.channel?.handle)
    }

    private suspend fun channelWithSubscribers(): Ulid {
        net.connectAll()
        val id = alice.channels.createChannel(NewChannel("Daily Lisbon", "Tips & events", "daily_lisbon", withDiscussion = true))
        val invite = requireNotNull(alice.channels.observeChannel(id).first()?.invite)
        bob.channels.subscribe(ChannelInvite.parse(invite.uri)!!)
        carol.channels.subscribe(invite)
        assertTrue(bob.channels.observeChannel(id).first() == null)
        net.deliverAll()
        return id
    }

    @Test
    fun `subscribers receive the channel profile but never each other`() = runBlocking<Unit> {
        val id = channelWithSubscribers()
        assertEquals(2L, alice.db.channelDao().get(id)?.subscriberCount)
        val bobView = requireNotNull(bob.channels.observeChannel(id).first())
        assertTrue(bobView.subscribed)
        assertFalse(bobView.isOwner)
        assertEquals(ChannelRole.SUBSCRIBER, bobView.channel.selfRole)
        assertEquals("daily_lisbon", bobView.channel.handle)
        assertNotNull(GroupInvite.parse(requireNotNull(bobView.discussionInvite)))
        assertNull(bob.db.groupDao().member(id, carol.userId))
        assertEquals(setOf(alice.userId, bob.userId), bob.db.groupDao().activeMembers(id).map { it.userId }.toSet())
    }

    @Test
    fun `a post is one ciphertext and counters arrive as deltas`() = runBlocking<Unit> {
        val id = channelWithSubscribers()
        val before = alice.sentFrames.size
        val post = alice.channels.post(id, "Tram 28 is running again")
        net.deliverAll()
        val postEnvelopes = alice.sentFrames.drop(before)
            .filter { it.send.type == EncryptedMessage.Type.SENDER_KEY && it.send.id == post.toByteString() }
        assertEquals(1, postEnvelopes.size)
        assertEquals(2, WireIds.unpackIds(postEnvelopes.single().send.fanoutRecipients).size)
        listOf(bob, carol).forEach { assertNotNull(it.db.messageDao().get(post)) }

        bob.channels.markViewed(id, post)
        carol.channels.markViewed(id, post)
        bob.channels.markViewed(id, post)
        bob.messages.react(id, post, "\uD83D\uDD25", remove = false)
        net.deliverAll()
        assertEquals(1, alice.channels.flushStats(id))
        assertEquals(0, alice.channels.flushStats(id))
        net.deliverAll()

        val seen = bob.channels.observePosts(id).first().single { it.id == post }
        assertEquals(2, seen.views)
        assertEquals(mapOf("\uD83D\uDD25" to 1), seen.reactions)
        assertNotNull(seen.discussionRoot)
        assertEquals(seen, carol.channels.observePosts(id).first().single { it.id == post })
    }

    @Test
    fun `subscribers cannot post and unsubscribing locks them out`() = runBlocking<Unit> {
        val id = channelWithSubscribers()
        assertEquals(MessageStatus.FAILED, bob.db.messageDao().get(bob.messages.send(id, OutgoingContent.Text("hi")).messageId)?.status)
        assertThrows(GroupException.PermissionDenied::class.java) { runBlocking { bob.channels.post(id, "hijack") } }

        carol.channels.unsubscribe(id)
        net.deliverAll()
        assertEquals(1L, alice.db.channelDao().get(id)?.subscriberCount)
        val later = alice.channels.post(id, "Subscribers only")
        net.deliverAll()
        assertNotNull(bob.db.messageDao().get(later))
        assertNull(carol.db.messageDao().get(later))
    }
}
