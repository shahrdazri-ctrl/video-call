package com.aether.feature.home.data

import android.content.Context
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import androidx.test.core.app.ApplicationProvider
import com.aether.core.common.dispatchers.SingleAetherDispatchers
import com.aether.core.common.id.Ulid
import com.aether.core.common.id.UlidGenerator
import com.aether.core.common.time.FakeClock
import com.aether.core.database.AetherDatabase
import com.aether.core.database.AetherDatabaseBuilder
import com.aether.core.database.entity.ChatEntity
import com.aether.core.database.entity.ChatFolderMemberEntity
import com.aether.core.database.entity.DraftEntity
import com.aether.core.database.entity.MessageEntity
import com.aether.core.database.entity.StoryEntity
import com.aether.core.database.entity.UserEntity
import com.aether.core.database.model.ChatType
import com.aether.core.database.model.MessageStatus
import com.aether.core.database.model.MessageType
import com.aether.core.database.model.StoryAudience
import com.aether.core.database.model.StoryMediaType
import com.aether.core.designsystem.avatar.StoryRingState
import com.aether.core.sync.chat.ChatActivity
import com.aether.feature.home.model.ActivityKind
import com.aether.feature.home.model.ChatPreview
import com.aether.feature.home.model.FolderRule
import com.aether.feature.home.model.FolderUi
import com.aether.feature.home.model.HomeTab
import java.time.Instant
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class RoomHomeRepositoryTest {
    private val clock = FakeClock(Instant.parse("2026-12-17T15:00:00Z").toEpochMilli())
    private val db: AetherDatabase = AetherDatabaseBuilder.build(
        ApplicationProvider.getApplicationContext<Context>(),
        FrameworkSQLiteOpenHelperFactory(),
        name = null,
        clock = clock,
    ) { allowMainThreadQueries() }
    private val live = MutableStateFlow<Map<String, Map<String, ChatActivity>>>(emptyMap())
    private val repository = RoomHomeRepository(
        db.chatDao(),
        db.storyDao(),
        db.userDao(),
        { live },
        db.folderDao(),
        UlidGenerator(clock),
        accountStateSync(db, clock),
        clock,
        SingleAetherDispatchers(Dispatchers.Unconfined),
    )
    private val now = Instant.ofEpochMilli(clock.nowMillis())
    private val adaChat = Ulid.parse("01HZY3J5X0T3V9G6M2Q8R4C7KD")
    private val graceChat = Ulid.parse("01HZY3J5X0T3V9G6M2Q8R4C7KE")

    @After
    fun tearDown() = db.close()

    private fun user(id: String, name: String, self: Boolean = false) =
        UserEntity(id = id, displayName = name, isSelf = self, isContact = !self, createdAt = now, updatedAt = now)

    private suspend fun seed() {
        db.userDao().upsertAll(listOf(user("me", "Me", self = true), user("ada", "Ada"), user("grace", "Grace")))
        db.chatDao().insert(ChatEntity(id = adaChat, type = ChatType.DIRECT, peerUserId = "ada", createdAt = now, updatedAt = now))
        db.chatDao().insert(
            ChatEntity(
                id = graceChat,
                type = ChatType.DIRECT,
                peerUserId = "grace",
                pinnedAt = now,
                unreadCount = 4,
                createdAt = now,
                updatedAt = now,
            ),
        )
        val message = MessageEntity(
            id = Ulid.parse("01HZY3J5X0T3V9G6M2Q8R4C7KF"),
            chatId = adaChat,
            senderUserId = "ada",
            isOutgoing = false,
            type = MessageType.TEXT,
            body = "Tea at five?",
            status = MessageStatus.RECEIVED,
            timestamp = now,
        )
        db.messageDao().insert(message)
        db.messageDao().updateChatSummary(adaChat, message.id, now)
        db.draftDao().upsert(DraftEntity(chatId = graceChat, text = "On my way", updatedAt = now))
        db.storyDao().upsert(
            StoryEntity(
                id = Ulid.parse("01HZY3J5X0T3V9G6M2Q8R4C7KG"),
                authorUserId = "ada",
                isOutgoing = false,
                mediaType = StoryMediaType.IMAGE,
                body = "hi",
                audience = StoryAudience.ALL_CONTACTS,
                createdAt = now,
                expiresAt = now.plusSeconds(3_600),
            ),
        )
    }

    @Test
    fun theArchiveListsOnlyArchivedNonVaultChats() = runBlocking {
        seed()
        assertEquals(emptyList<Any>(), repository.observeArchived().first())
        db.chatDao().setArchived(adaChat, archived = true, at = now, hlc = 1)
        val archived = repository.observeArchived().first()
        assertEquals(listOf(adaChat.toString()), archived.map { it.id })
        assertEquals("Ada", archived.single().title)
        assertTrue(archived.single().archived)
        assertEquals(1, repository.observeHome().first().archivedCount)
        db.chatDao().setLocked(adaChat, locked = true, at = now, hlc = 2)
        assertEquals(emptyList<Any>(), repository.observeArchived().first())
    }

    @Test
    fun homeReflectsTheDatabaseAndLiveActivity() = runBlocking {
        seed()
        live.value = mapOf("ada" to mapOf("ada" to ChatActivity.TYPING))
        val home = repository.observeHome().first()

        assertEquals(listOf(graceChat.toString(), adaChat.toString()), home.rows.map { it.id })
        val grace = home.rows.first()
        assertTrue(grace.pinned)
        assertEquals("On my way", grace.draft)
        assertEquals(4, home.totalUnread)

        val ada = home.rows.last()
        assertEquals("Ada", ada.title)
        assertEquals(ChatPreview.Message(com.aether.feature.home.model.PreviewKind.Text, "Tea at five?", false, null), ada.preview)
        assertEquals(ActivityKind.Typing, ada.activity?.kind)

        assertEquals(listOf("ada"), home.stories.map { it.authorId })
        assertEquals(StoryRingState.Unseen, home.stories.single().avatar.story)
        assertEquals("me", home.self?.id)
    }

    private val teamChat = Ulid.parse("01HZY3J5X0T3V9G6M2Q8R4C7KH")
    private val newsChat = Ulid.parse("01HZY3J5X0T3V9G6M2Q8R4C7KJ")

    private suspend fun seedGroupAndChannel() {
        db.chatDao().insert(ChatEntity(id = teamChat, type = ChatType.GROUP, title = "Team", createdAt = now, updatedAt = now))
        db.chatDao().insert(
            ChatEntity(
                id = newsChat,
                type = ChatType.CHANNEL,
                title = "News",
                mutedUntil = now.plusSeconds(3_600),
                createdAt = now,
                updatedAt = now,
            ),
        )
    }

    private suspend fun ids(tab: HomeTab, vault: String? = null) = repository.observeHome(tab, vault).first().rows.map { it.id }.toSet()

    @Test
    fun builtInTabsFilterTheMainList() = runBlocking {
        seed()
        seedGroupAndChannel()
        assertEquals(setOf(adaChat, graceChat, teamChat, newsChat).map { it.toString() }.toSet(), ids(HomeTab.All))
        assertEquals(setOf(graceChat.toString()), ids(HomeTab.Unread))
        assertEquals(setOf(adaChat, graceChat).map { it.toString() }.toSet(), ids(HomeTab.Personal))
        assertEquals(setOf(teamChat.toString()), ids(HomeTab.Groups))
        assertEquals(setOf(newsChat.toString()), ids(HomeTab.Channels))
    }

    @Test
    fun customFoldersAssignChatsByRule() = runBlocking {
        seed()
        seedGroupAndChannel()
        val rules = FolderRule.mask(listOf(FolderRule.Groups, FolderRule.Channels))
        repository.saveFolder(FolderUi("", "  Quiet ", "🌙", rules, FolderRule.Muted.bit))
        val folder = repository.observeFolders().first().single()
        assertEquals("Quiet", folder.name)
        assertEquals(setOf(teamChat.toString()), ids(HomeTab.Folder(folder.id)))

        repository.saveFolder(folder.copy(name = "Loud", exclude = 0))
        val renamed = repository.observeFolders().first().single()
        assertEquals(folder.id, renamed.id)
        assertEquals("Loud", renamed.name)
        assertEquals(setOf(teamChat, newsChat).map { it.toString() }.toSet(), ids(HomeTab.Folder(folder.id)))

        repository.saveFolder(FolderUi("", "Second", null, FolderRule.Unread.bit, 0))
        assertEquals(listOf("Loud", "Second"), repository.observeFolders().first().map { it.name })

        repository.deleteFolder(folder.id)
        assertEquals(listOf("Second"), repository.observeFolders().first().map { it.name })
        assertTrue(ids(HomeTab.Folder(folder.id)).isEmpty())

        // Phase 166: create, rename, create, delete — each mirrored to the user's other devices with its HLC.
        val ops = queuedSelfSync(db).map { it.folder }
        assertEquals(listOf("Quiet", "Loud", "Second", "Loud"), ops.map { it.name })
        assertEquals(listOf(false, false, false, true), ops.map { it.deleted })
        assertEquals(folder.id, Ulid.fromBytes(ops.last().folderId.toByteArray()).toString())
        assertEquals("🌙", ops.first().emoji)
    }

    @Test
    fun eachVaultProfileSeesOnlyItsOwnHiddenChats() = runBlocking {
        seed()
        val real = repository.vaultFolderOf("profile-a")
        assertEquals(real, repository.vaultFolderOf("profile-a"))
        val decoy = repository.vaultFolderOf("profile-b")
        assertNotEquals(real, decoy)
        assertTrue("hidden folders are not tabs", repository.observeFolders().first().isEmpty())

        db.chatDao().setLocked(adaChat, true, now, hlc = 1)
        db.folderDao().setMembership(ChatFolderMemberEntity(Ulid.parse(real), adaChat))

        assertEquals(setOf(adaChat.toString()), ids(HomeTab.Vault, real))
        assertTrue(ids(HomeTab.Vault, decoy).isEmpty())
        assertTrue("locked vault shows nothing", ids(HomeTab.Vault, null).isEmpty())
        assertEquals(setOf(graceChat.toString()), ids(HomeTab.All))
        assertEquals(setOf(graceChat.toString()), ids(HomeTab.Personal))
    }

    @Test
    fun aNewMessageUpdatesTheRow() = runBlocking {
        seed()
        val message = MessageEntity(
            id = Ulid.parse("01HZY3J5X0T3V9G6M2Q8R4C7KH"),
            chatId = graceChat,
            senderUserId = "me",
            isOutgoing = true,
            type = MessageType.VOICE_NOTE,
            status = MessageStatus.SENT,
            timestamp = now.plusSeconds(5),
        )
        db.messageDao().insert(message)
        db.messageDao().updateChatSummary(graceChat, message.id, message.timestamp)
        val grace = repository.observeHome().first().rows.first { it.id == graceChat.toString() }
        assertEquals(ChatPreview.Message(com.aether.feature.home.model.PreviewKind.Voice, null, true, null), grace.preview)
    }
}
