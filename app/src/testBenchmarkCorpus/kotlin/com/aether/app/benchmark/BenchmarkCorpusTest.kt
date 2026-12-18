package com.aether.app.benchmark

import com.aether.core.database.model.AttachmentKind
import com.aether.core.database.model.MessageType
import com.aether.core.designsystem.placeholder.ThumbHash
import java.time.Instant
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class BenchmarkCorpusTest {
    private val now = Instant.parse("2026-12-01T12:00:00Z")
    private val corpus = BenchmarkCorpus.plan(selfId = "self", now = now)

    @Test
    fun `ids mirrored by the benchmark module stay stable`() {
        assertEquals("01BENCH0000000000000001000", BenchmarkCorpus.PROFILE_CHAT_ID.toString())
        assertEquals("01BENCH0000000000000010000", BenchmarkCorpus.SCROLL_CHAT_ID.toString())
        assertEquals("com.aether.benchmark.action.SEED", BenchmarkCorpus.ACTION_SEED)
    }

    @Test
    fun `chat and message counts match the spec journeys`() {
        val byChat = corpus.messages.groupBy { it.chatId }
        assertEquals(BenchmarkCorpus.HOME_CHATS + 2, corpus.chats.size)
        assertEquals(BenchmarkCorpus.PROFILE_CHAT_MESSAGES, byChat.getValue(BenchmarkCorpus.PROFILE_CHAT_ID).size)
        assertEquals(BenchmarkCorpus.SCROLL_CHAT_MESSAGES, byChat.getValue(BenchmarkCorpus.SCROLL_CHAT_ID).size)
        val pinned = corpus.chats.filter { it.pinnedAt != null }.map { it.id }.toSet()
        assertEquals(setOf(BenchmarkCorpus.PROFILE_CHAT_ID, BenchmarkCorpus.SCROLL_CHAT_ID), pinned)
    }

    @Test
    fun `the scroll conversation mixes text, thumbhash images, voice notes and reactions`() {
        val scroll = corpus.messages.filter { it.chatId == BenchmarkCorpus.SCROLL_CHAT_ID }
        val share = { type: MessageType -> scroll.count { it.type == type }.toDouble() / scroll.size }
        assertEquals(BenchmarkCorpus.IMAGE_SHARE, share(MessageType.IMAGE), TOLERANCE)
        assertEquals(BenchmarkCorpus.VOICE_SHARE, share(MessageType.VOICE_NOTE), TOLERANCE)
        val ids = scroll.map { it.id }.toSet()
        val reacted = corpus.reactions.map { it.messageId }.filter { it in ids }.toSet()
        assertEquals(BenchmarkCorpus.REACTION_SHARE, reacted.size.toDouble() / scroll.size, TOLERANCE)

        val attachments = corpus.attachments.associateBy { it.messageId }
        scroll.filter { it.type == MessageType.IMAGE }.forEach { message ->
            val image = attachments.getValue(message.id)
            assertEquals(AttachmentKind.IMAGE, image.kind)
            val decoded = ThumbHash.decode(image.thumbHash!!.toByteArray())
            assertTrue(decoded.width > 0 && decoded.height > 0)
        }
        scroll.filter { it.type == MessageType.VOICE_NOTE }.forEach { message ->
            assertTrue(attachments.getValue(message.id).waveform!!.size > 0)
        }
    }

    @Test
    fun `rows are referentially consistent`() {
        val messages = corpus.messages.associateBy { it.id }
        assertEquals(corpus.messages.size, messages.size, "message ids are unique")
        val users = corpus.users.map { it.id }.toSet()
        corpus.chats.forEach { chat ->
            assertTrue(chat.peerUserId in users)
            val last = messages.getValue(chat.lastMessageId!!)
            assertEquals(chat.id, last.chatId)
            val newest = corpus.messages.filter { it.chatId == chat.id }.maxOf { it.timestamp }
            assertEquals(newest, chat.lastMessageAt)
        }
        assertTrue(corpus.attachments.all { it.messageId in messages })
        assertTrue(corpus.reactions.all { it.messageId in messages })
        assertTrue(corpus.messages.all { !it.timestamp.isAfter(now) })
        assertEquals(corpus.messages.sortedBy { it.timestamp }.map { it.id }, corpus.messages.sortedBy { it.id }.map { it.id })
    }

    @Test
    fun `planning is deterministic`() {
        val again = BenchmarkCorpus.plan(selfId = "self", now = now)
        assertEquals(corpus.messages, again.messages)
        assertEquals(corpus.attachments, again.attachments)
        assertEquals(corpus.reactions, again.reactions)
    }

    private companion object {
        const val TOLERANCE = 0.02
    }
}
