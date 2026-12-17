package com.aether.feature.home.data

import android.content.Context
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import androidx.test.core.app.ApplicationProvider
import com.aether.core.common.dispatchers.SingleAetherDispatchers
import com.aether.core.common.id.Ulid
import com.aether.core.common.time.FakeClock
import com.aether.core.database.AetherDatabase
import com.aether.core.database.AetherDatabaseBuilder
import com.aether.core.database.entity.ChatEntity
import com.aether.core.database.entity.MessageEntity
import com.aether.core.database.entity.UserEntity
import com.aether.core.database.model.ChatType
import com.aether.core.database.model.MessageStatus
import com.aether.core.database.model.MessageType
import com.aether.core.proto.WireIds.toByteString
import com.aether.feature.home.model.ChatSwipeAction
import com.aether.feature.home.model.PreviewKind
import java.time.Instant
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** Phase 087 — swipe actions write LWW chat state; Quick-Peek reads without marking anything read. */
@RunWith(RobolectricTestRunner::class)
class RoomChatListActionsTest {
    private val clock = FakeClock(Instant.parse("2026-12-17T15:00:00Z").toEpochMilli())
    private val db: AetherDatabase = AetherDatabaseBuilder.build(
        ApplicationProvider.getApplicationContext<Context>(),
        FrameworkSQLiteOpenHelperFactory(),
        name = null,
        clock = clock,
    ) { allowMainThreadQueries() }
    private val reads = mutableListOf<Triple<Ulid, Ulid?, Map<String, List<Ulid>>>>()
    private val actions = RoomChatListActions(
        db.chatDao(),
        db.messageDao(),
        { chat, last, incoming -> reads += Triple(chat, last, incoming) },
        accountStateSync(db, clock),
        clock,
        SingleAetherDispatchers(Dispatchers.Unconfined),
    )
    private val now = Instant.ofEpochMilli(clock.nowMillis())
    private val chatId = Ulid.parse("01HZY3J5X0T3V9G6M2Q8R4C7KD")

    @After
    fun tearDown() = db.close()

    private suspend fun seed(messages: Int, unread: Int) {
        db.userDao().upsertAll(
            listOf(UserEntity(id = "ada", displayName = "Ada", isContact = true, createdAt = now, updatedAt = now)),
        )
        db.chatDao().insert(ChatEntity(id = chatId, type = ChatType.DIRECT, peerUserId = "ada", createdAt = now, updatedAt = now))
        var last: MessageEntity? = null
        repeat(messages) { i ->
            val outgoing = i % 3 == 0
            val message = MessageEntity(
                id = Ulid.fromBytes(ByteArray(Ulid.BYTES) { b -> if (b == Ulid.BYTES - 1) (i + 1).toByte() else 1 }),
                chatId = chatId,
                senderUserId = if (outgoing) "me" else "ada",
                isOutgoing = outgoing,
                type = if (i == messages - 2) MessageType.IMAGE else MessageType.TEXT,
                body = "m$i",
                status = if (outgoing) MessageStatus.SENT else MessageStatus.RECEIVED,
                timestamp = now.plusSeconds(i.toLong()),
            )
            db.messageDao().insert(message)
            last = message
        }
        last?.let { db.messageDao().updateChatSummary(chatId, it.id, it.timestamp) }
        db.openHelper.writableDatabase.execSQL("UPDATE chats SET unread_count = $unread")
    }

    private suspend fun chat(id: Ulid = chatId) = db.chatDao().get(id)!!

    @Test
    fun pinMuteAndArchiveToggle() = runBlocking {
        seed(messages = 1, unread = 0)
        actions.apply(chatId.toString(), ChatSwipeAction.TogglePin)
        assertEquals(now, chat().pinnedAt)
        actions.apply(chatId.toString(), ChatSwipeAction.ToggleMute)
        assertEquals(RoomChatListActions.MUTED_FOREVER, chat().mutedUntil)
        actions.apply(chatId.toString(), ChatSwipeAction.ToggleArchive)
        assertTrue(chat().isArchived)

        actions.apply(chatId.toString(), ChatSwipeAction.TogglePin)
        actions.apply(chatId.toString(), ChatSwipeAction.ToggleMute)
        actions.apply(chatId.toString(), ChatSwipeAction.ToggleArchive)
        assertNull(chat().pinnedAt)
        assertNull(chat().mutedUntil)
        assertFalse(chat().isArchived)
        assertTrue("state changes carry a clock stamp for multi-device merge", chat().hlc > 0)
    }

    @Test
    fun everySwipeStateChangeIsMirroredToTheUsersOtherDevices(): Unit = runBlocking {
        val peer = Ulid.parse("01HZZZZZZZZZZZZZZZZZZZZZZB")
        val synced = Ulid.parse("01HZY3J5X0T3V9G6M2Q8R4C7KE")
        db.userDao().upsertAll(
            listOf(UserEntity(id = peer.toString(), displayName = "Bo", isContact = true, createdAt = now, updatedAt = now)),
        )
        db.chatDao().insert(ChatEntity(id = synced, type = ChatType.DIRECT, peerUserId = peer.toString(), createdAt = now, updatedAt = now))
        actions.apply(synced.toString(), ChatSwipeAction.TogglePin)
        actions.apply(synced.toString(), ChatSwipeAction.ToggleMute)
        actions.apply(synced.toString(), ChatSwipeAction.ToggleArchive)
        actions.apply(synced.toString(), ChatSwipeAction.ToggleRead)

        val ops = queuedSelfSync(db)
        assertEquals(4, ops.size)
        assertTrue(ops.all { it.hasChatState() && it.chatState.chat.peerUser == peer.toByteString() })
        assertTrue("each op is stamped later than the one before", ops.zipWithNext().all { (a, b) -> a.hlc < b.hlc })
        val last = ops.last().chatState
        assertEquals(now.toEpochMilli(), last.pinnedAt)
        assertEquals(RoomChatListActions.MUTED_FOREVER.toEpochMilli(), last.mutedUntil)
        assertTrue(last.archived)
        assertTrue(last.markedUnread)
        assertEquals("the state on the wire is the state in Room", chat(synced).hlc, ops.last().hlc)
    }

    @Test
    fun markingUnreadIsLocalAndMarkingReadSendsReceiptsForUnreadIncomingOnly() = runBlocking {
        seed(messages = 6, unread = 0)
        actions.apply(chatId.toString(), ChatSwipeAction.ToggleRead)
        assertTrue(chat().isMarkedUnread)
        assertTrue("marking unread tells nobody", reads.isEmpty())

        actions.apply(chatId.toString(), ChatSwipeAction.ToggleRead)
        assertEquals(emptyMap<String, List<Ulid>>(), reads.single().third)

        db.openHelper.writableDatabase.execSQL("UPDATE chats SET unread_count = 3, is_marked_unread = 0")
        actions.apply(chatId.toString(), ChatSwipeAction.ToggleRead)
        val (chat, last, incoming) = reads.last()
        assertEquals(chatId, chat)
        assertEquals(chat().lastMessageId, last)
        // Newest three are m5 (incoming), m4 (incoming), m3 (outgoing): receipts only for the incoming two.
        assertEquals(setOf("ada"), incoming.keys)
        assertEquals(2, incoming.getValue("ada").size)
    }

    @Test
    fun quickPeekShowsTheLastFiveOldestFirstWithoutReadingThem() = runBlocking {
        seed(messages = 7, unread = 4)
        val peek = actions.peek(chatId.toString()).first()
        assertEquals(listOf("m2", "m3", "m4", null, "m6"), peek.map { if (it.kind == PreviewKind.Photo) null else it.text })
        assertEquals(PreviewKind.Photo, peek[3].kind)
        assertEquals("Ada", peek.first().sender)
        assertTrue(peek[1].outgoing)
        assertNull(peek[1].sender)
        assertEquals(4, chat().unreadCount)
        assertTrue("peeking never marks read", reads.isEmpty())
        assertTrue(actions.peek("not-a-ulid").first().isEmpty())
    }
}
