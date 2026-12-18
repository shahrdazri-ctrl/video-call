package com.aether.core.database.dao

import app.cash.turbine.test
import com.aether.core.database.TestData
import com.aether.core.database.TestDatabases
import com.aether.core.database.entity.ChatFolderEntity
import com.aether.core.database.entity.ChatFolderMemberEntity
import com.aether.core.database.entity.DraftEntity
import com.aether.core.database.entity.FolderRules
import com.aether.core.database.model.ChatType
import com.aether.core.database.relation.MessageBundle
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class ChatDaoTest {
    private val data = TestData()
    private val db = TestDatabases.inMemory(data.clock)
    private val chats = db.chatDao()

    @After
    fun tearDown() = db.close()

    private suspend fun direct(peer: String, contact: Boolean = true) = data.chat(peer = peer).also {
        db.userDao().upsert(data.user(peer, isContact = contact))
        chats.insert(it)
    }

    private suspend fun group() = data.chat(type = ChatType.GROUP).also { chats.insert(it) }

    private suspend fun touch(chat: com.aether.core.database.entity.ChatEntity, body: String = "hi") {
        data.clock.advanceBy(1_000)
        db.messageDao().insertIncoming(MessageBundle(data.message(chat.id, body)), countAsUnread = true, mentionsSelf = false)
    }

    @Test
    fun unreadIdsFollowIncomingMessagesAndReads() = runTest {
        val a = direct("a")
        val b = direct("b")
        chats.observeUnreadIds().test {
            assertEquals(emptyList<Any>(), awaitItem())
            touch(a)
            assertEquals(listOf(a.id), awaitItem())
            touch(b)
            assertEquals(setOf(a.id, b.id), awaitItem().toSet())
            chats.markRead(a.id, null, data.now(), hlc = 1)
            assertEquals(listOf(b.id), awaitItem())
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun screenSecureIdsFollowThePerChatToggle() = runTest {
        val a = direct("a")
        val b = direct("b")
        chats.observeScreenSecureIds().test {
            assertEquals(emptyList<Any>(), awaitItem())
            chats.setScreenSecure(b.id, true, data.now())
            assertEquals(listOf(b.id), awaitItem())
            chats.setScreenSecure(a.id, true, data.now())
            assertEquals(setOf(a.id, b.id), awaitItem().toSet())
            chats.setScreenSecure(b.id, false, data.now())
            assertEquals(listOf(a.id), awaitItem())
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun chatListPutsPinnedFirstThenMostRecentActivity() = runTest {
        val a = direct("a")
        val b = direct("b")
        val c = group()
        touch(a)
        touch(b)
        touch(c)
        chats.setPinned(a.id, data.now(), data.now(), hlc = 1)

        val list = chats.observeChatList(archived = false, includeLocked = false).first()

        assertEquals(listOf(a.id, c.id, b.id), list.map { it.chat.id })
        assertEquals("a", list.first().peer?.id)
        assertEquals("hi", list.first().lastMessage?.body)
    }

    @Test
    fun archiveAndVaultAreSeparated() = runTest {
        val archived = direct("x")
        val locked = direct("y")
        val visible = direct("z")
        chats.setArchived(archived.id, true, data.now(), hlc = 1)
        chats.setLocked(locked.id, true, data.now(), hlc = 1)

        assertEquals(listOf(visible.id), chats.observeChatList(archived = false, includeLocked = false).first().map { it.chat.id })
        assertEquals(listOf(archived.id), chats.observeChatList(archived = true, includeLocked = false).first().map { it.chat.id })
        assertEquals(listOf(locked.id), chats.observeVault().first().map { it.chat.id })
        assertEquals(2, chats.observeChatList(archived = false, includeLocked = true).first().size)
    }

    @Test
    fun multiDeviceStateUpdatesAreLastWriterWins() = runTest {
        val chat = direct("p")
        assertEquals(1, chats.setArchived(chat.id, true, data.now(), hlc = 10))
        assertEquals(0, chats.setArchived(chat.id, false, data.now(), hlc = 9))
        assertTrue(chats.get(chat.id)!!.isArchived)
    }

    @Test
    fun markReadClearsCountersAndUnreadBadgeIgnoresMuted() = runTest {
        val a = direct("a")
        val b = direct("b")
        touch(a)
        touch(a)
        touch(b)
        chats.observeTotalUnread(data.now()).test {
            assertEquals(3, awaitItem())
            chats.setMuted(b.id, data.now().plusSeconds(3_600), notifyOnMentions = true, at = data.now(), hlc = 1)
            assertEquals(2, awaitItem())
            chats.markRead(a.id, chats.get(a.id)!!.lastMessageId, data.now(), hlc = 2)
            assertEquals(0, awaitItem())
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun smartFoldersCombineRulesWithExplicitMembership() = runTest {
        val contact = direct("friend", contact = true)
        val stranger = direct("stranger", contact = false)
        val team = group()
        val muted = group()
        chats.setMuted(muted.id, data.now().plusSeconds(60), false, data.now(), hlc = 1)
        val folder = ChatFolderEntity(
            id = data.ulid(),
            name = "Work",
            position = 0,
            includeRules = FolderRules.GROUPS,
            excludeRules = FolderRules.MUTED,
            createdAt = data.now(),
            updatedAt = data.now(),
        )
        db.folderDao().upsert(folder)
        db.folderDao().setMembership(ChatFolderMemberEntity(folder.id, contact.id))

        val ids = chats.observeFolder(folder.id, data.now()).first().map { it.chat.id }.toSet()
        assertEquals(setOf(team.id, contact.id), ids)

        db.folderDao().setMembership(ChatFolderMemberEntity(folder.id, team.id, isExcluded = true))
        assertEquals(setOf(contact.id), chats.observeFolder(folder.id, data.now()).first().map { it.chat.id }.toSet())

        val personal = folder.copy(id = data.ulid(), name = "Strangers", includeRules = FolderRules.NON_CONTACTS, excludeRules = 0)
        db.folderDao().upsert(personal)
        assertEquals(listOf(stranger.id), chats.observeFolder(personal.id, data.now()).first().map { it.chat.id })
    }

    @Test
    fun vaultProfilesOnlySeeTheirOwnLockedChats() = runTest {
        val real = direct("secret")
        val decoy = direct("cover")
        val unlocked = direct("open")
        val folders = db.folderDao()
        fun hidden(name: String) = ChatFolderEntity(
            id = data.ulid(),
            name = name,
            position = -1,
            isSystem = true,
            createdAt = data.now(),
            updatedAt = data.now(),
        )
        val realFolder = hidden("").also { folders.upsert(it) }
        val decoyFolder = hidden("").also { folders.upsert(it) }
        chats.setLocked(real.id, true, data.now(), hlc = 1)
        chats.setLocked(decoy.id, true, data.now(), hlc = 1)
        folders.setMembership(ChatFolderMemberEntity(realFolder.id, real.id))
        folders.setMembership(ChatFolderMemberEntity(decoyFolder.id, decoy.id))
        folders.setMembership(ChatFolderMemberEntity(realFolder.id, unlocked.id))

        assertEquals(listOf(real.id), chats.observeVaultOf(realFolder.id).first().map { it.chat.id })
        assertEquals(listOf(decoy.id), chats.observeVaultOf(decoyFolder.id).first().map { it.chat.id })
        assertEquals(realFolder, folders.get(realFolder.id))
        assertEquals(-1, folders.maxPosition())
    }

    @Test
    fun directChatIsCreatedOnce() = runTest {
        db.userDao().upsert(data.user("solo"))
        val first = chats.getOrCreateDirectChat("solo") { data.chat(peer = "solo") }
        val second = chats.getOrCreateDirectChat("solo") { data.chat(peer = "solo") }
        assertEquals(first.id, second.id)
    }

    @Test
    fun clearHistoryKeepsTheChatButDropsMessagesAndDraftsSurvive() = runTest {
        val chat = direct("h")
        touch(chat)
        db.draftDao().upsert(DraftEntity(chat.id, "unsent", updatedAt = data.now()))
        chats.clearHistory(chat.id, data.now())
        val item = chats.observeListItem(chat.id).first()!!
        assertNull(item.lastMessage)
        assertEquals(0, item.chat.unreadCount)
        assertEquals("unsent", item.draft?.text)
        assertEquals(0, db.messageDao().observeCount(chat.id).first())
    }
}
