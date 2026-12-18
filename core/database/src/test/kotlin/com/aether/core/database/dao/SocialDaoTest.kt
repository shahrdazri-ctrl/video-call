package com.aether.core.database.dao

import com.aether.core.common.id.Ulid
import com.aether.core.database.TestData
import com.aether.core.database.TestDatabases
import com.aether.core.database.entity.CallLogEntity
import com.aether.core.database.entity.ChecklistItemEntity
import com.aether.core.database.entity.DraftEntity
import com.aether.core.database.entity.GroupEntity
import com.aether.core.database.entity.GroupMemberEntity
import com.aether.core.database.entity.PinnedMessageEntity
import com.aether.core.database.entity.PollEntity
import com.aether.core.database.entity.ReactionEntity
import com.aether.core.database.entity.StoryEntity
import com.aether.core.database.entity.StoryViewEntity
import com.aether.core.database.entity.SyncStateEntity
import com.aether.core.database.model.AudienceListType
import com.aether.core.database.model.BandwidthCategory
import com.aether.core.database.model.CallDirection
import com.aether.core.database.model.CallOutcome
import com.aether.core.database.model.CallType
import com.aether.core.database.model.ChatType
import com.aether.core.database.model.ChunkState
import com.aether.core.database.model.GroupRole
import com.aether.core.database.model.MemberStatus
import com.aether.core.database.model.MessageType
import com.aether.core.database.model.NetworkClass
import com.aether.core.database.model.StoryAudience
import com.aether.core.database.model.StoryMediaType
import com.aether.core.database.model.TransferState
import com.aether.core.database.relation.CallQuality
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class SocialDaoTest {
    private val data = TestData()
    private val db = TestDatabases.inMemory(data.clock)
    private val chat = data.chat(type = ChatType.GROUP)

    @After
    fun tearDown() = db.close()

    private suspend fun message(type: MessageType = MessageType.TEXT, body: String? = "x"): Ulid {
        if (db.chatDao().get(chat.id) == null) db.chatDao().insert(chat)
        data.clock.advanceBy(1_000)
        return data.message(chat.id, body, type = type).also { db.messageDao().insert(it) }.id
    }

    private fun member(group: Ulid, user: String, status: MemberStatus = MemberStatus.ACTIVE, role: GroupRole = GroupRole.MEMBER) =
        GroupMemberEntity(group, user, role, status, joinedAt = data.now())

    @Test
    fun membershipRemovalBumpsSenderKeyEpoch() = runTest {
        val group = GroupEntity(
            id = data.ulid(),
            chatId = chat.id,
            name = "Crew",
            createdBy = "alice",
            createdAt = data.now(),
            updatedAt = data.now(),
        )
        val groups = db.groupDao()
        groups.create(chat, group, listOf(member(group.id, "alice", role = GroupRole.OWNER), member(group.id, "bob")))
        assertEquals(2, groups.get(group.id)!!.memberCount)

        assertEquals(0, groups.applyMembershipChanges(group.id, listOf(member(group.id, "carol")), data.now()))
        assertEquals(1, groups.applyMembershipChanges(group.id, listOf(member(group.id, "bob", MemberStatus.REMOVED)), data.now()))
        val stored = groups.observeWithMembers(group.id).first()!!
        assertEquals(1, stored.group.senderKeyEpoch)
        assertEquals(2, stored.group.memberCount)
        val active = stored.members.filter { it.member.status == MemberStatus.ACTIVE }.map { it.member.userId }.toSet()
        assertEquals(setOf("alice", "carol"), active)

        groups.applyMembershipChanges(group.id, listOf(member(group.id, "dave", MemberStatus.PENDING_APPROVAL)), data.now())
        assertEquals(listOf("dave"), groups.observeJoinRequests(group.id).first().map { it.member.userId })
    }

    @Test
    fun pollBallotsAreLastWriterWinsAndRespectPollRules() = runTest {
        val pollId = data.ulid()
        val polls = db.pollDao()
        polls.create(PollEntity(pollId, message(MessageType.POLL), "Where?", createdAt = data.now()), listOf("Beach", "Hills", "City"))

        assertTrue(polls.castVote(pollId, "bob", setOf(0), data.now(), hlc = 5, pending = false))
        assertFalse(polls.castVote(pollId, "bob", setOf(0, 1), data.now(), hlc = 6, pending = false)) // single choice
        assertFalse(polls.castVote(pollId, "bob", setOf(2), data.now(), hlc = 4, pending = false)) // stale
        assertFalse(polls.castVote(pollId, "bob", setOf(9), data.now(), hlc = 7, pending = false)) // unknown option
        assertTrue(polls.castVote(pollId, "bob", setOf(1), data.now(), hlc = 8, pending = true))
        assertTrue(polls.castVote(pollId, "amy", setOf(1), data.now(), hlc = 1, pending = false))

        assertEquals(listOf(0, 2, 0), polls.observeTally(pollId).first().map { it.votes })
        polls.close(pollId, data.now())
        assertFalse(polls.castVote(pollId, "zed", setOf(0), data.now(), hlc = 99, pending = false))
        assertEquals(setOf(1), polls.observe(pollId).first()!!.choicesOf("bob"))
    }

    @Test
    fun checklistReplicasConvergeThroughTheDao() = runTest {
        val listMessage = message(MessageType.CHECKLIST)
        val item = ChecklistItemEntity(
            id = data.ulid(),
            messageId = listMessage,
            text = "Tent",
            textHlc = 1,
            position = "a0",
            createdBy = "amy",
            createdAt = data.now(),
        )
        val checklist = db.checklistDao()
        checklist.merge(listOf(item))
        checklist.merge(
            listOf(item.copy(isChecked = true, checkedBy = "bob", checkedHlc = 3), item.copy(text = "Tent + pegs", textHlc = 2)),
        )
        checklist.merge(listOf(item.copy(text = "old", textHlc = 1)))

        val stored = checklist.observeItems(listMessage).first().single()
        assertEquals("Tent + pegs", stored.text)
        assertTrue(stored.isChecked)

        checklist.merge(listOf(item.copy(isDeleted = true, deletedHlc = 4)))
        assertTrue(checklist.observeItems(listMessage).first().isEmpty())
        assertEquals(1, checklist.replica(listMessage).size)
    }

    @Test
    fun atMostFivePinsOldestEvicted() = runTest {
        val pins = db.pinDao()
        val ids = (1..6).map { message() }
        val evicted = ids.flatMap { id ->
            data.clock.advanceBy(1_000)
            pins.pin(PinnedMessageEntity(chat.id, id, "alice", data.now(), hlc = 1))
        }
        assertEquals(listOf(ids.first()), evicted)
        assertEquals(ids.drop(1).reversed(), pins.observePinned(chat.id).first().map { it.message.id })
    }

    @Test
    fun reactionRemovalLeavesTombstoneThatBeatsALateOlderAdd() = runTest {
        val id = message()
        val reactions = db.reactionDao()
        assertTrue(reactions.react(ReactionEntity(id, "bob", "👍", data.now(), hlc = 10), exclusive = true))
        assertEquals(1, reactions.remove(id, "bob", "👍", hlc = 20))
        assertEquals(20L, reactions.tombstoneOf(id, "bob")?.hlc)
        // An add stamped before the removal (e.g. delivered late by another device) must not resurrect it.
        assertFalse(reactions.react(ReactionEntity(id, "bob", "👍", data.now(), hlc = 15), exclusive = true))
        assertTrue(reactions.observeSummary(id, "me").first().isEmpty())
        // A genuinely newer add wins over the tombstone.
        assertTrue(reactions.react(ReactionEntity(id, "bob", "🎉", data.now(), hlc = 30), exclusive = true))
        assertEquals(listOf("🎉"), reactions.observeForMessage(id).first().map { it.emoji })
    }

    @Test
    fun removalArrivingBeforeItsAddStillWins() = runTest {
        val id = message()
        val reactions = db.reactionDao()
        assertEquals(0, reactions.remove(id, "bob", "👍", hlc = 20))
        assertFalse(reactions.react(ReactionEntity(id, "bob", "👍", data.now(), hlc = 10), exclusive = true))
        assertTrue(reactions.observeForMessage(id).first().isEmpty())
    }

    @Test
    fun staleRemovalDoesNotDeleteANewerReaction() = runTest {
        val id = message()
        val reactions = db.reactionDao()
        reactions.react(ReactionEntity(id, "bob", "👍", data.now(), hlc = 30), exclusive = true)
        assertEquals(0, reactions.remove(id, "bob", "👍", hlc = 20))
        assertEquals(listOf("👍"), reactions.observeForMessage(id).first().map { it.emoji })
    }

    @Test
    fun unpinTombstoneBeatsStalePinAndNewerPinWins() = runTest {
        val pins = db.pinDao()
        val id = message()
        pins.pin(PinnedMessageEntity(chat.id, id, "alice", data.now(), hlc = 10))
        assertEquals(1, pins.unpin(chat.id, id, hlc = 20))
        assertTrue(pins.pin(PinnedMessageEntity(chat.id, id, "alice", data.now(), hlc = 15)).isEmpty())
        assertTrue(pins.observePinned(chat.id).first().isEmpty())
        pins.pin(PinnedMessageEntity(chat.id, id, "bob", data.now(), hlc = 25))
        assertEquals(listOf(id), pins.observePinned(chat.id).first().map { it.message.id })
        assertEquals(0, pins.unpin(chat.id, id, hlc = 22))
        assertEquals(1, pins.observePinned(chat.id).first().size)
    }

    @Test
    fun exclusiveReactionsReplaceAndSummarise() = runTest {
        val id = message()
        val reactions = db.reactionDao()
        reactions.react(ReactionEntity(id, "me", "👍", data.now(), hlc = 1), exclusive = true)
        reactions.react(ReactionEntity(id, "me", "❤️", data.now(), hlc = 2), exclusive = true)
        assertFalse(reactions.react(ReactionEntity(id, "me", "😂", data.now(), hlc = 1), exclusive = true))
        reactions.react(ReactionEntity(id, "bob", "❤️", data.now(), hlc = 1), exclusive = true)

        val summary = reactions.observeSummary(id, "me").first().single()
        assertEquals("❤️", summary.emoji)
        assertEquals(2, summary.count)
        assertTrue(summary.includesSelf)
    }

    @Test
    fun receiptsOnlyFillMissingTimestamps() = runTest {
        val id = message()
        val receipts = db.readReceiptDao()
        receipts.record(id, "bob", deliveredAt = data.now(), readAt = null, playedAt = null)
        val readAt = data.now().plusSeconds(5)
        receipts.record(id, "bob", deliveredAt = readAt, readAt = readAt, playedAt = null)
        receipts.record(id, "amy", deliveredAt = null, readAt = readAt, playedAt = null)

        val rows = receipts.observeForMessage(id).first().associateBy { it.userId }
        assertEquals(data.now(), rows.getValue("bob").deliveredAt)
        assertEquals(readAt, rows.getValue("bob").readAt)
        assertEquals(readAt, rows.getValue("amy").deliveredAt)
        assertEquals(2, receipts.readCount(id))
    }

    @Test
    fun chunkLedgerResumesFromTheFirstIncompleteChunk() = runTest {
        val attachment = data.attachment(message(MessageType.DOCUMENT), sizeBytes = 200_000)
        val dao = db.attachmentDao()
        dao.upsert(attachment)
        assertEquals(4, dao.prepareChunks(attachment.id, attachment.sizeBytes, 65_536, data.now()))
        assertEquals(listOf(65_536, 65_536, 65_536, 3_392), dao.chunks(attachment.id).map { it.sizeBytes })

        dao.completeChunk(attachment.id, 0, byteArrayOf(1), data.now())
        dao.markChunk(attachment.id, 1, ChunkState.IN_FLIGHT, null, data.now())
        // Process death: prepare again must not reset progress, in-flight chunks go back to pending.
        dao.prepareChunks(attachment.id, attachment.sizeBytes, 65_536, data.now())
        dao.resetInFlightChunks(data.now())

        assertEquals(listOf(1, 2, 3), dao.pendingChunks(attachment.id, 10).map { it.chunkIndex })
        assertEquals(65_536L, dao.get(attachment.id)!!.transferredBytes)
        assertEquals(4, dao.get(attachment.id)!!.totalChunks)
    }

    @Test
    fun bandwidthCountersAccumulate() = runTest {
        val dao = db.bandwidthDao()
        dao.record(100, BandwidthCategory.MESSAGES, NetworkClass.CELLULAR, 10, 20, 40, 60)
        dao.record(100, BandwidthCategory.MESSAGES, NetworkClass.CELLULAR, 5, 5, 10, 10)
        dao.record(101, BandwidthCategory.VOICE_CALLS, NetworkClass.WIFI, 1_000, 1_000, 1_000, 1_000)

        val totals = dao.observeTotalsByCategory(100).first().associateBy { it.category }
        assertEquals(40L, totals.getValue(BandwidthCategory.MESSAGES).bytesWire)
        assertEquals(80L, totals.getValue(BandwidthCategory.MESSAGES).bytesSaved)
        assertEquals(2, dao.observeRange(100, 101).first().size)
    }

    @Test
    fun storiesRingAudienceViewsAndExpiry() = runTest {
        val stories = db.storyDao()
        fun story(author: String, outgoing: Boolean = false) = StoryEntity(
            id = data.ulid(),
            authorUserId = author,
            isOutgoing = outgoing,
            mediaType = StoryMediaType.TEXT_CARD,
            body = "hello",
            audience = StoryAudience.CLOSE_FRIENDS,
            createdAt = data.now(),
            expiresAt = data.now().plusSeconds(86_400),
            localPath = "/s/$author",
        )
        val seen = story("amy").also { stories.upsert(it) }
        val mine = story("me", outgoing = true).also { stories.upsert(it) }
        data.clock.advanceBy(1_000)
        stories.upsert(story("bob"))
        stories.markSeen(seen.id, data.now())
        stories.recordView(StoryViewEntity(mine.id, "amy", data.now()))
        stories.recordView(StoryViewEntity(mine.id, "amy", data.now(), reactionEmoji = "😍"))

        assertEquals(listOf("me", "bob", "amy"), stories.observeAuthors(data.now()).first().map { it.authorUserId })
        val myStory = stories.observeByAuthor("me", data.now()).first().single()
        assertEquals(1, myStory.story.viewCount)
        assertEquals("😍", myStory.views.single().reactionEmoji)

        stories.setAudience(AudienceListType.CLOSE_FRIENDS, listOf("amy", "bob", "amy"), data.now())
        assertEquals(setOf("amy", "bob"), stories.audience(AudienceListType.CLOSE_FRIENDS).toSet())

        data.clock.advanceBy(86_400_000)
        assertEquals(3, stories.purgeExpired(data.now()).size)
        assertTrue(stories.observeAuthors(data.now()).first().isEmpty())
    }

    @Test
    fun storyPublishingQueueSweepScheduleAndPreviewPaths() = runTest {
        val stories = db.storyDao()
        val base = StoryEntity(
            id = data.ulid(),
            authorUserId = "me",
            isOutgoing = true,
            mediaType = StoryMediaType.IMAGE,
            audience = StoryAudience.ALL_CONTACTS,
            createdAt = data.now(),
            expiresAt = data.now().plusSeconds(86_400),
            localPath = "/s/main",
            transferState = TransferState.PENDING_UPLOAD,
        )
        stories.upsert(base)
        val received = base.copy(
            id = data.ulid(),
            authorUserId = "amy",
            isOutgoing = false,
            transferState = TransferState.REMOTE,
            expiresAt = data.now().plusSeconds(3_600),
            localPath = null,
        )
        stories.upsert(received)
        stories.setPreviewPath(received.id, "/s/preview")

        assertEquals(listOf(base.id), stories.unpublished(data.now()).map { it.id })
        stories.setTransferState(base.id, TransferState.UPLOADED)
        assertTrue(stories.unpublished(data.now()).isEmpty())
        assertEquals(data.now().plusSeconds(3_600), stories.nextExpiry())
        assertEquals(listOf(received.id), stories.activeByAuthor("amy", data.now()).map { it.id })

        data.clock.advanceBy(3_600_000)
        assertEquals(listOf("/s/preview"), stories.purgeExpired(data.now()))
        assertEquals(1, stories.delete(base.id))
        assertNull(stories.nextExpiry())
    }

    @Test
    fun syncCursorsDraftsAndCallLogs() = runTest {
        val sync = db.syncStateDao()
        sync.recordFailure(SyncStateEntity.SCOPE_MAILBOX, data.now())
        assertEquals(2, sync.recordFailure(SyncStateEntity.SCOPE_MAILBOX, data.now()))
        sync.recordSuccess(SyncStateEntity.SCOPE_MAILBOX, "cursor-42", hlc = 7, at = data.now())
        val state = sync.get(SyncStateEntity.SCOPE_MAILBOX)!!
        assertEquals("cursor-42", state.cursor)
        assertEquals(0, state.consecutiveFailures)
        sync.recordSuccess(SyncStateEntity.SCOPE_MAILBOX, "cursor-43", hlc = 3, at = data.now())
        assertEquals(7, sync.get(SyncStateEntity.SCOPE_MAILBOX)!!.lastHlc)

        db.chatDao().insert(chat)
        val drafts = db.draftDao()
        assertTrue(drafts.mergeRemote(DraftEntity(chat.id, "from tablet", updatedAt = data.now(), hlc = 5)))
        assertFalse(drafts.mergeRemote(DraftEntity(chat.id, "older", updatedAt = data.now(), hlc = 4)))
        assertTrue(drafts.mergeRemote(DraftEntity(chat.id, " ", updatedAt = data.now(), hlc = 6)))
        assertNull(drafts.get(chat.id))

        val calls = db.callLogDao()
        val call = CallLogEntity(
            id = data.ulid(),
            callId = "call-1",
            chatId = chat.id,
            direction = CallDirection.INCOMING,
            type = CallType.VIDEO,
            outcome = CallOutcome.MISSED,
            startedAt = data.now(),
            isRead = false,
        )
        calls.upsert(call)
        assertEquals(1, calls.observeUnreadMissedCount().first())
        calls.markAllRead()
        assertEquals(0, calls.observeUnreadMissedCount().first())
        assertEquals(call.id, calls.findByCallId("call-1")?.id)
        val connected = data.now().plusSeconds(1)
        assertTrue(calls.finish(call.id, CallOutcome.ANSWERED, connected, connected.plusSeconds(90), CallQuality(qualityScore = 4.2f)))
        assertEquals(90, calls.get(call.id)!!.durationSeconds)
    }
}
