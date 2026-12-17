package com.aether.feature.home.data

import com.aether.core.common.dispatchers.AetherDispatchers
import com.aether.core.common.id.Ulid
import com.aether.core.common.time.Clock
import com.aether.core.database.dao.ChatDao
import com.aether.core.database.dao.MessageDao
import com.aether.core.sync.chat.MessageText
import com.aether.core.sync.selfsync.AccountStateSync
import com.aether.core.sync.selfsync.ChatStateChange
import com.aether.feature.home.model.ChatSwipeAction
import com.aether.feature.home.model.PeekMessageUi
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.Locale
import javax.inject.Inject
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext

/** Clears a chat's unread state and sends read receipts (backed by `ChatRepository.markRead`). */
fun interface ReadMarker {
    suspend fun markRead(chatId: Ulid, lastMessageId: Ulid?, incoming: Map<String, List<Ulid>>)
}

/** Row-level chat actions of the Home hub (Phase 087). */
interface ChatListActions {
    suspend fun apply(chatId: String, action: ChatSwipeAction)

    /** The last [PEEK_SIZE] messages, oldest first. Reading them never marks anything read. */
    fun peek(chatId: String): Flow<List<PeekMessageUi>>

    companion object {
        const val PEEK_SIZE = 5
    }
}

/**
 * Room-backed actions. Pin, mute, archive and marked-unread are last-writer-wins chat state written through
 * [AccountStateSync], which mirrors them to the user's other linked devices (Phase 166); marking read goes through
 * [ReadMarker] so receipts respect privacy settings, while marking unread never tells the sender anything.
 */
class RoomChatListActions @Inject constructor(
    private val chats: ChatDao,
    private val messages: MessageDao,
    private val reads: ReadMarker,
    private val accountState: AccountStateSync,
    private val clock: Clock,
    private val dispatchers: AetherDispatchers,
) : ChatListActions {
    override suspend fun apply(chatId: String, action: ChatSwipeAction) {
        val id = Ulid.parseOrNull(chatId) ?: return
        val chat = withContext(dispatchers.io) { chats.get(id) } ?: return
        val at = Instant.ofEpochMilli(clock.nowMillis())
        when (action) {
            ChatSwipeAction.ToggleRead -> if (chat.unreadCount > 0 || chat.isMarkedUnread) {
                val incoming = if (chat.unreadCount == 0) {
                    emptyMap()
                } else {
                    withContext(dispatchers.io) { messages.observeLatest(id, chat.unreadCount).first() }
                        .filter { !it.message.isOutgoing && it.message.senderUserId != null }
                        .groupBy({ requireNotNull(it.message.senderUserId) }, { it.message.id })
                }
                reads.markRead(id, chat.lastMessageId, incoming)
            } else {
                change(id, ChatStateChange.MarkUnread(true))
            }
            ChatSwipeAction.TogglePin -> change(id, ChatStateChange.Pin(if (chat.pinnedAt == null) at else null))
            ChatSwipeAction.ToggleMute -> {
                val muted = chat.mutedUntil?.isAfter(at) == true
                change(id, ChatStateChange.Mute(if (muted) null else MUTED_FOREVER, notifyOnMentions = false))
            }
            ChatSwipeAction.ToggleArchive -> change(id, ChatStateChange.Archive(!chat.isArchived))
        }
    }

    private suspend fun change(id: Ulid, change: ChatStateChange) {
        withContext(dispatchers.io) { accountState.updateChat(id, change) }
    }

    override fun peek(chatId: String): Flow<List<PeekMessageUi>> {
        val id = Ulid.parseOrNull(chatId) ?: return flowOf(emptyList())
        val time = DateTimeFormatter.ofLocalizedTime(FormatStyle.SHORT).withLocale(Locale.getDefault())
        val zone = ZoneId.systemDefault()
        return messages.observeLatest(id, ChatListActions.PEEK_SIZE).map { latest ->
            latest.asReversed().map { item ->
                val message = item.message
                PeekMessageUi(
                    id = message.id.toString(),
                    sender = if (message.isOutgoing) null else item.sender?.displayName?.takeIf { it.isNotBlank() },
                    text = if (message.isRevoked) null else MessageText.of(message.type, message.body)?.trim()?.takeIf { it.isNotEmpty() },
                    kind = ChatRowMapper.previewKind(message.type),
                    time = time.format(message.timestamp.atZone(zone)),
                    outgoing = message.isOutgoing,
                )
            }
        }.flowOn(dispatchers.default)
    }

    companion object {
        /** "Until I unmute": the far end of the timestamp range Room stores. */
        val MUTED_FOREVER: Instant = Instant.parse("9999-12-31T23:59:59Z")
    }
}
