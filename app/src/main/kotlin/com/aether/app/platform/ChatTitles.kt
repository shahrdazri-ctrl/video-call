package com.aether.app.platform

import com.aether.core.database.relation.ChatListItem

/** The name a chat goes by on platform surfaces (widgets, launcher and share-sheet shortcuts, the chat picker). */
internal object ChatTitles {
    fun of(item: ChatListItem): String? = item.chat.title?.takeIf { it.isNotBlank() }
        ?: item.group?.name?.takeIf { it.isNotBlank() }
        ?: item.channel?.name?.takeIf { it.isNotBlank() }
        ?: item.peer?.displayName?.takeIf { it.isNotBlank() }
        ?: item.peer?.username?.takeIf { it.isNotBlank() }?.let { "@$it" }
}
