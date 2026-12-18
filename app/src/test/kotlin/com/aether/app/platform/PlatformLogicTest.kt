package com.aether.app.platform

import com.aether.app.platform.PlatformFixtures.NOW
import com.aether.app.platform.PlatformFixtures.direct
import com.aether.app.platform.PlatformFixtures.group
import com.aether.app.platform.picker.ChatPickerViewModel
import com.aether.app.platform.share.SharedContent
import com.aether.app.platform.share.SharedItem
import com.aether.app.platform.shortcuts.ShortcutRanking
import com.aether.app.platform.widget.ChatsWidgetState
import com.aether.core.database.model.ChatType
import com.aether.core.database.prefs.LockScreenPrivacy
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class PlatformLogicTest {
    @Test
    fun `shared text merges subject and body, streams keep only content uris`() {
        val content = requireNotNull(
            SharedContent.of(
                text = "  look at this ",
                subject = "Trip",
                streams = listOf(
                    "content://media/external/images/1" to "image/jpeg",
                    "file:///data/data/com.aether.messenger/databases/aether.db" to "application/octet-stream",
                    "content://media/external/images/1" to "image/jpeg",
                    "content://docs/2" to null,
                ),
                declaredType = "image/*",
            ),
        )
        assertEquals("Trip\nlook at this", content.text)
        assertEquals(listOf("content://media/external/images/1", "content://docs/2"), content.items.map { it.uri })
        assertNull(content.items[1].mimeType, "a wildcard declared type is not a real MIME type")
        assertTrue(content.items[0].isImage)
    }

    @Test
    fun `empty or file-only shares are rejected and the item count is capped`() {
        assertNull(SharedContent.of(" ", null, emptyList(), "text/plain"))
        assertNull(SharedContent.of(null, null, listOf("file:///sdcard/x.jpg" to "image/jpeg"), "image/jpeg"))
        val many = (1..50).map { "content://media/$it" to "video/mp4" }
        val capped = requireNotNull(SharedContent.of(null, null, many, "video/mp4"))
        assertEquals(SharedContent.MAX_ITEMS, capped.items.size)
        assertTrue(capped.items.all { it.isVideo })
        assertFalse(SharedItem("content://x", "image/gif").isImage, "GIFs are sent as files, not recompressed")
    }

    @Test
    fun `widget lists pinned and recent chats without vault or archived ones and totals unmuted unread`() {
        val items = listOf(
            direct(1, "Ada", unread = 3, pinned = true),
            direct(2, "Grace", unread = 5, muted = true),
            direct(3, "Vault", unread = 9, locked = true),
            direct(4, "Old", unread = 2, archived = true),
            direct(5, "Linus", markedUnread = true),
            direct(6, null),
            group(7, "Climbers", unread = 1),
        )
        val state = ChatsWidgetState.of(items, LockScreenPrivacy.ShowNameAndMessage, NOW)
        assertEquals(listOf("Ada", "Grace", "Linus", "Climbers"), state.chats.map { it.title })
        assertEquals(listOf(3, 5, 1, 1), state.chats.map { it.unread })
        assertTrue(state.chats[0].pinned)
        assertTrue(state.chats[1].muted)
        assertEquals(3 + 1 + 1, state.totalUnread)
        assertFalse(state.hideNames)
    }

    @Test
    fun `hide-all-content privacy leaves only the unread total on the home screen`() {
        val state = ChatsWidgetState.of(listOf(direct(1, "Ada", unread = 4)), LockScreenPrivacy.HideAllContent, NOW)
        assertTrue(state.hideNames)
        assertTrue(state.chats.isEmpty())
        assertEquals(4, state.totalUnread)
    }

    @Test
    fun `widget rows are capped`() {
        val items = (1..20).map { direct(it, "Chat $it") }
        assertEquals(ChatsWidgetState.MAX_ROWS, ChatsWidgetState.of(items, LockScreenPrivacy.ShowNameOnly, NOW).chats.size)
    }

    @Test
    fun `direct share targets are the top postable chats in list order`() {
        val items = listOf(
            direct(1, "Ada", pinned = true),
            group(2, "News", type = ChatType.CHANNEL),
            direct(3, "Vault", locked = true),
            group(4, "Climbers"),
            direct(5, null),
            direct(6, "Grace"),
            direct(7, "Linus"),
            direct(8, "Margaret"),
        )
        val top = ShortcutRanking.top(items)
        assertEquals(listOf("Ada", "Climbers", "Grace", "Linus"), top.map { it.title })
        assertEquals("peer-1", top[0].peerUserId)
        assertTrue(top[1].isGroup)
        assertEquals(PlatformFixtures.id(1).toString(), top[0].chatId)
    }

    @Test
    fun `the picker offers postable non-vault chats including archived ones`() {
        val items = listOf(
            direct(1, "Ada"),
            direct(2, "Old", archived = true),
            direct(3, "Vault", locked = true),
            group(4, "News", type = ChatType.CHANNEL),
            group(5, "Climbers"),
        )
        assertEquals(listOf("Ada", "Old", "Climbers"), ChatPickerViewModel.pickable(items).map { it.title })
    }
}
