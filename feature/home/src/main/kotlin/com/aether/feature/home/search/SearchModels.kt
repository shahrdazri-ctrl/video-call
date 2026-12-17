package com.aether.feature.home.search

import androidx.compose.runtime.Immutable
import com.aether.core.database.model.MessageType
import com.aether.core.designsystem.avatar.AvatarUiModel
import com.aether.feature.home.model.ChatKind
import com.aether.feature.home.model.PreviewKind
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.persistentListOf

/** Phase 088 chip filters. Media chips narrow by message type; Links and Unread by message properties. */
enum class SearchFilter(val types: Set<MessageType>) {
    Photos(setOf(MessageType.IMAGE, MessageType.ALBUM, MessageType.GIF)),
    Videos(setOf(MessageType.VIDEO, MessageType.VIDEO_CIRCLE)),
    Links(emptySet()),
    Documents(setOf(MessageType.DOCUMENT)),
    Audio(setOf(MessageType.VOICE_NOTE)),
    Unread(emptySet()),
}

@Immutable
data class PersonResultUi(val userId: String, val name: String, val username: String?, val avatar: AvatarUiModel, val chatId: String?)

@Immutable
data class ChatResultUi(val chatId: String, val title: String, val avatar: AvatarUiModel, val kind: ChatKind)

/** A message hit; [matches] are the highlighted ranges inside [text]. */
@Immutable
data class MessageResultUi(
    val id: String,
    val chatId: String,
    val chatTitle: String,
    val sender: String?,
    val text: String,
    val matches: ImmutableList<IntRange>,
    val kind: PreviewKind,
    val time: String,
)

@Immutable
data class SearchUiState(
    val query: String = "",
    val filter: SearchFilter? = null,
    /** Searching inside one chat (opened from a conversation) rather than everywhere. */
    val scopedTitle: String? = null,
    val searching: Boolean = false,
    val people: ImmutableList<PersonResultUi> = persistentListOf(),
    val chats: ImmutableList<ChatResultUi> = persistentListOf(),
    val messages: ImmutableList<MessageResultUi> = persistentListOf(),
) {
    val idle: Boolean get() = query.isBlank() && filter == null
    val noResults: Boolean get() = !idle && !searching && people.isEmpty() && chats.isEmpty() && messages.isEmpty()
}

/** One search request: free text plus at most one chip, optionally inside one chat. */
data class SearchRequest(val text: String, val filter: SearchFilter?, val chatId: String?)

/** Everything found for a [SearchRequest], ready for the UI. */
data class SearchResults(
    val people: List<PersonResultUi> = emptyList(),
    val chats: List<ChatResultUi> = emptyList(),
    val messages: List<MessageResultUi> = emptyList(),
)
