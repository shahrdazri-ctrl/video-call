package com.aether.app.platform

import com.aether.core.common.id.Ulid
import com.aether.core.database.entity.ChatEntity
import com.aether.core.database.entity.GroupEntity
import com.aether.core.database.entity.UserEntity
import com.aether.core.database.model.ChatType
import com.aether.core.database.relation.ChatListItem
import java.time.Instant

/** Room rows for platform-surface tests (test source set only). */
internal object PlatformFixtures {
    val NOW: Instant = Instant.parse("2026-12-17T10:00:00Z")

    private const val CROCKFORD = "0123456789ABCDEFGHJKMNPQRSTVWXYZ"

    fun id(n: Int): Ulid = Ulid.parse("01HZX3J5Q9V6T8W2K4M7N1P0" + CROCKFORD[n / CROCKFORD.length] + CROCKFORD[n % CROCKFORD.length])

    fun direct(
        n: Int,
        name: String?,
        unread: Int = 0,
        pinned: Boolean = false,
        muted: Boolean = false,
        archived: Boolean = false,
        locked: Boolean = false,
        markedUnread: Boolean = false,
    ): ChatListItem {
        val peer = "peer-$n"
        val chat = ChatEntity(
            id = id(n),
            type = ChatType.DIRECT,
            peerUserId = peer,
            unreadCount = unread,
            isMarkedUnread = markedUnread,
            pinnedAt = if (pinned) NOW else null,
            mutedUntil = if (muted) NOW.plusSeconds(3_600) else null,
            isArchived = archived,
            isLocked = locked,
            createdAt = NOW,
            updatedAt = NOW,
        )
        val user = name?.let { UserEntity(id = peer, displayName = it, createdAt = NOW, updatedAt = NOW) }
        return ChatListItem(chat, user, null, null, null, null)
    }

    fun group(n: Int, name: String, type: ChatType = ChatType.GROUP, unread: Int = 0): ChatListItem {
        val chat = ChatEntity(id = id(n), type = type, unreadCount = unread, createdAt = NOW, updatedAt = NOW)
        val group = GroupEntity(id = id(n + 50), chatId = chat.id, name = name, createdBy = "peer-1", createdAt = NOW, updatedAt = NOW)
        return ChatListItem(chat, null, null, null, group, null)
    }
}
