package com.aether.feature.settings.ui

import com.aether.core.database.relation.ChatListItem

/** Best available human title of a chat row: explicit title, group/channel name, then the 1:1 peer's name. */
internal fun ChatListItem.displayTitle(): String? = chat.title ?: group?.name ?: channel?.name ?: peer?.displayName
