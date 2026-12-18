package com.aether.feature.stories.viewer

import com.aether.core.sync.chat.MessageRepository
import com.aether.core.sync.chat.OutgoingContent
import com.aether.core.sync.groups.GroupRepository
import javax.inject.Inject

/** Sends a private reply to a story author into the 1:1 chat (created on first use); returns that chat's id. */
fun interface StoryReplySender {
    suspend fun reply(authorId: String, text: String): String
}

class ChatStoryReplySender @Inject constructor(
    private val groups: GroupRepository,
    private val messages: MessageRepository,
) : StoryReplySender {
    override suspend fun reply(authorId: String, text: String): String {
        val chatId = groups.directChatWith(authorId)
        messages.send(chatId, OutgoingContent.Text(text.trim()))
        return chatId.toString()
    }
}
