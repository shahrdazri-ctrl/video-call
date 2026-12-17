package com.aether.core.sync.chat

import com.aether.core.common.dispatchers.SingleAetherDispatchers
import com.aether.core.common.id.Ulid
import com.aether.core.database.model.OutboxKind
import com.aether.core.proto.wire.Content
import com.aether.core.sync.outbox.OutboxPayload
import com.aether.core.sync.testing.ChatHarness
import com.aether.core.sync.testing.Fixtures
import java.time.Duration
import java.time.Instant
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** Phase 117 — granular per-chat mute with the mention/reply override. */
@RunWith(RobolectricTestRunner::class)
class ChatMuteRepositoryTest {
    private val h = ChatHarness()
    private val clock = h.clock
    private val db = h.db
    private val repo = ChatMuteRepository(db.chatDao(), h.accountState, clock, SingleAetherDispatchers(Dispatchers.Unconfined))
    private val chatRow = h.fx.chat()
    private val chat: Ulid = chatRow.id
    private fun now() = Instant.ofEpochMilli(clock.nowMillis())

    @After
    fun tearDown() = h.close()

    private suspend fun insert() {
        db.userDao().upsertAll(listOf(h.fx.user(Fixtures.SELF), h.fx.user(Fixtures.PEER)))
        db.chatDao().insert(chatRow)
    }

    private suspend fun selfSyncedMutes(): List<Long> = db.outboxDao().ready(Instant.parse("9999-01-01T00:00:00Z"), Int.MAX_VALUE)
        .filter { it.kind == OutboxKind.SELF_SYNC }
        .map { row ->
            val payload = OutboxPayload.decode(row.payload.toByteArray()) as OutboxPayload.Envelope
            Content.parseFrom(payload.content).selfSync.chatState.mutedUntil
        }

    @Test
    fun `timed mutes expire on their own and always lasts`() = runBlocking<Unit> {
        insert()
        repo.mute(chat, MuteDuration.HOURS_8, notifyOnMentions = true)
        val state = repo.observe(chat).first()
        assertEquals(now().plus(Duration.ofHours(8)), state.mutedUntil)
        assertTrue(state.notifyOnMentions)
        assertFalse(state.forever)
        clock.advanceBy(Duration.ofHours(8).toMillis() + 1)
        assertEquals(MuteState.UNMUTED, repo.observe(chat).first())

        repo.mute(chat, MuteDuration.ALWAYS, notifyOnMentions = false)
        clock.advanceBy(Duration.ofDays(365).toMillis())
        assertTrue(repo.observe(chat).first().forever)
        repo.setMentionOverride(chat, true)
        assertTrue(repo.observe(chat).first().notifyOnMentions)
        repo.unmute(chat)
        assertFalse(repo.observe(chat).first().muted)
    }

    @Test
    fun `every mute change is mirrored to the user's linked devices`() = runBlocking<Unit> {
        insert()
        val start = now()
        repo.mute(chat, MuteDuration.HOUR_1, notifyOnMentions = false)
        repo.mute(chat, MuteDuration.ALWAYS, notifyOnMentions = true)
        repo.unmute(chat)
        assertFalse(repo.setMentionOverride(chat, true))
        assertEquals(
            listOf(start.plus(Duration.ofHours(1)).toEpochMilli(), ChatMuteRepository.FOREVER.toEpochMilli(), 0L),
            selfSyncedMutes(),
        )
    }

    @Test
    fun `muted chats alert only for mentions and replies when the override is on`() {
        val now = Instant.parse("2026-12-17T10:00:00Z")
        val until = now.plusSeconds(3_600)
        assertTrue(ChatMuteRepository.shouldNotify(null, now, false, false))
        assertFalse(ChatMuteRepository.shouldNotify(until, now, false, true))
        assertFalse(ChatMuteRepository.shouldNotify(until, now, true, false))
        assertTrue(ChatMuteRepository.shouldNotify(until, now, true, true))
        assertTrue(ChatMuteRepository.shouldNotify(now.minusSeconds(1), now, false, false))
    }
}
