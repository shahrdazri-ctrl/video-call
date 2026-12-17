package com.aether.feature.home.model

import androidx.compose.runtime.Immutable
import com.aether.core.designsystem.avatar.AvatarUiModel
import com.aether.core.designsystem.icon.MessageTickStatus
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.persistentListOf

enum class ChatKind { Direct, Group, Channel, NoteToSelf }

/** What the last message was, for the localized preview line. */
enum class PreviewKind {
    Text, Photo, Video, Voice, VideoCircle, Document, Sticker, Gif, Location,
    Contact, Poll, Checklist, Call, Album, Event, StoryReply, Other,
}

/** The row's second line, before localization. */
@Immutable
sealed interface ChatPreview {
    data object Empty : ChatPreview

    data object Deleted : ChatPreview

    /** [sender] is "you" when [fromSelf], a member's name in groups, null in 1:1 chats. */
    data class Message(val kind: PreviewKind, val text: String?, val fromSelf: Boolean, val sender: String?) : ChatPreview
}

enum class ActivityKind { Typing, RecordingVoice, RecordingVideo }

/** Live "typing… / recording…" line that replaces the preview; [actor] is set in groups. */
@Immutable
data class LiveActivity(val kind: ActivityKind, val actor: String?)

@Immutable
data class ChatRowUi(
    val id: String,
    val title: String,
    val avatar: AvatarUiModel,
    val kind: ChatKind,
    val preview: ChatPreview,
    val timeLabel: String,
    val unread: Int,
    val mentions: Int,
    val markedUnread: Boolean,
    val muted: Boolean,
    val pinned: Boolean,
    val draft: String?,
    val activity: LiveActivity?,
    /** Delivery ticks for an outgoing last message. */
    val tick: MessageTickStatus?,
    val archived: Boolean = false,
) {
    val hasUnread: Boolean get() = unread > 0 || markedUnread
}

@Immutable
data class StoryChipUi(val authorId: String, val name: String, val avatar: AvatarUiModel, val isSelf: Boolean, val unseen: Int)

@Immutable
data class HomeUiState(
    val loading: Boolean = true,
    val pinned: ImmutableList<ChatRowUi> = persistentListOf(),
    val chats: ImmutableList<ChatRowUi> = persistentListOf(),
    val stories: ImmutableList<StoryChipUi> = persistentListOf(),
    val archivedCount: Int = 0,
    val totalUnread: Int = 0,
    val self: AvatarUiModel? = null,
) {
    val isEmpty: Boolean get() = !loading && pinned.isEmpty() && chats.isEmpty()
}
