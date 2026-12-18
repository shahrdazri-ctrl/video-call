package com.aether.app.platform.widget

import androidx.compose.runtime.Immutable
import com.aether.app.platform.ChatTitles
import com.aether.core.database.prefs.LockScreenPrivacy
import com.aether.core.database.relation.ChatListItem
import java.time.Instant
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.toImmutableList

/** One row of the chats widget. Never carries message text: a home screen is visible to anyone holding the phone. */
@Immutable
data class WidgetChat(val chatId: String, val title: String, val unread: Int, val pinned: Boolean, val muted: Boolean)

/** Everything the home-screen widgets render, derived from the encrypted database and Notification Studio. */
@Immutable
sealed interface ChatsWidgetState {
    /** Not registered on this device (or the database is locked): the widget invites the user to open Aether. */
    data object SignedOut : ChatsWidgetState

    /**
     * [chats] are the pinned chats first, then the most recent; [hideNames] mirrors Notification Studio's "hide all
     * content" so the widget then shows only the unread total.
     */
    data class Ready(val chats: ImmutableList<WidgetChat>, val totalUnread: Int, val hideNames: Boolean) : ChatsWidgetState

    companion object {
        const val MAX_ROWS = 8

        /** Pure mapping (unit-tested): chat-list rows in list order → widget rows and the unread total. */
        fun of(items: List<ChatListItem>, privacy: LockScreenPrivacy, now: Instant, limit: Int = MAX_ROWS): Ready {
            val rows = items.asSequence()
                .filter { !it.chat.isLocked && !it.chat.isArchived }
                .mapNotNull { item ->
                    val chat = item.chat
                    ChatTitles.of(item)?.let { title ->
                        val unread = if (chat.isMarkedUnread && chat.unreadCount == 0) 1 else chat.unreadCount
                        WidgetChat(
                            chatId = chat.id.toString(),
                            title = title,
                            unread = unread,
                            pinned = chat.pinnedAt != null,
                            muted = chat.mutedUntil?.isAfter(now) == true,
                        )
                    }
                }
                .toList()
            val total = rows.filterNot { it.muted }.sumOf { it.unread }
            val hide = privacy == LockScreenPrivacy.HideAllContent
            return Ready(if (hide) persistentListOf() else rows.take(limit).toImmutableList(), total, hide)
        }
    }
}
