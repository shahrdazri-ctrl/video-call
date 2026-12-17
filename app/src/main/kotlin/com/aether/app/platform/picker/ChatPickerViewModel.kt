package com.aether.app.platform.picker

import androidx.compose.runtime.Immutable
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.navigation.toRoute
import com.aether.app.platform.ChatTitles
import com.aether.app.platform.share.PendingShareStore
import com.aether.app.platform.share.ShareDelivery
import com.aether.app.platform.share.SharedContent
import com.aether.app.platform.share.SharedContentSender
import com.aether.core.common.dispatchers.AetherDispatchers
import com.aether.core.common.id.Ulid
import com.aether.core.common.navigation.AetherDestination
import com.aether.core.database.model.ChatType
import com.aether.core.database.relation.ChatListItem
import com.aether.core.sync.chat.ChatRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.toImmutableList
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

@Immutable
data class PickerChat(val chatId: String, val title: String, val isGroup: Boolean)

/** What the share preview card says about the pending content. */
@Immutable
data class SharePreview(val text: String?, val itemCount: Int)

@Immutable
data class ChatPickerState(
    val voiceNote: Boolean = false,
    val share: SharePreview? = null,
    val query: String = "",
    val chats: ImmutableList<PickerChat> = persistentListOf(),
    val selected: String? = null,
    val sending: Boolean = false,
    val failed: Boolean = false,
) {
    val canSend: Boolean get() = selected != null && !sending
}

sealed interface ChatPickerEffect {
    data class OpenChat(val chatId: String, val startVoiceNote: Boolean) : ChatPickerEffect
}

/**
 * Phase 178 — the conversation picker behind the share sheet's "Aether" entry, Direct Share, the camera shortcut and
 * the Quick Voice Note widget. Lists non-vault chats from Room; a share is delivered only after the user confirms.
 */
@HiltViewModel
class ChatPickerViewModel @Inject constructor(
    savedStateHandle: SavedStateHandle,
    chats: ChatRepository,
    private val pending: PendingShareStore,
    private val sender: SharedContentSender,
    dispatchers: AetherDispatchers,
) : ViewModel() {
    private val route = savedStateHandle.toRoute<AetherDestination.ChatPicker>()
    private val local = MutableStateFlow(ChatPickerState(voiceNote = route.voiceNote, selected = route.chatId))
    private val effects = Channel<ChatPickerEffect>(Channel.BUFFERED)
    val effect: Flow<ChatPickerEffect> = effects.receiveAsFlow()

    private val all = chats.observeChats().map(::pickable).flowOn(dispatchers.default)

    val state: StateFlow<ChatPickerState> = combine(local, all, pending.content) { ui, list, share ->
        val query = ui.query.trim()
        ui.copy(
            share = share?.takeUnless { ui.voiceNote }?.let { SharePreview(it.text?.take(PREVIEW_CHARS), it.items.size) },
            chats = (if (query.isEmpty()) list else list.filter { it.title.contains(query, ignoreCase = true) }).toImmutableList(),
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS), local.value)

    fun onQuery(query: String) = local.update { it.copy(query = query.take(MAX_QUERY)) }

    fun onPick(chatId: String) {
        val share = pending.content.value
        if (route.voiceNote || share == null) {
            effects.trySend(ChatPickerEffect.OpenChat(chatId, startVoiceNote = route.voiceNote))
        } else {
            local.update { it.copy(selected = chatId, failed = false) }
        }
    }

    fun onSend() {
        val chatId = local.value.selected ?: return
        val share = pending.content.value
        if (share == null) {
            effects.trySend(ChatPickerEffect.OpenChat(chatId, startVoiceNote = false))
            return
        }
        local.update { it.copy(sending = true, failed = false) }
        viewModelScope.launch {
            val delivered = deliver(chatId, share)
            local.update { it.copy(sending = false, failed = !delivered) }
            if (delivered) effects.send(ChatPickerEffect.OpenChat(chatId, startVoiceNote = false))
        }
    }

    /** Leaving the picker without sending abandons the share (its URI grants end with this task anyway). */
    fun onCancel() = pending.clear()

    private suspend fun deliver(chatId: String, share: SharedContent): Boolean {
        val id = Ulid.parseOrNull(chatId) ?: return false
        val result = sender.deliver(id, share)
        if (result != ShareDelivery.FAILED) pending.take(share)
        return result != ShareDelivery.FAILED
    }

    companion object {
        private const val PREVIEW_CHARS = 280
        private const val MAX_QUERY = 64
        private const val STOP_TIMEOUT_MS = 5_000L
        private val POSTABLE = setOf(ChatType.DIRECT, ChatType.GROUP, ChatType.NOTE_TO_SELF)

        /** Chats a share or voice note may go to: not locked in the vault, and ones the user can post in. */
        fun pickable(items: List<ChatListItem>): List<PickerChat> = items.mapNotNull { item ->
            if (item.chat.isLocked || item.chat.type !in POSTABLE) return@mapNotNull null
            ChatTitles.of(item)?.let { PickerChat(item.chat.id.toString(), it, item.chat.type == ChatType.GROUP) }
        }
    }
}
