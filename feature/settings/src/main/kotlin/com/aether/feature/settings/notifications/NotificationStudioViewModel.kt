package com.aether.feature.settings.notifications

import android.content.Context
import android.media.RingtoneManager
import androidx.compose.runtime.Immutable
import androidx.core.net.toUri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.aether.core.common.dispatchers.AetherDispatchers
import com.aether.core.database.dao.ChatDao
import com.aether.core.database.model.ChatType
import com.aether.core.database.prefs.ChatNotificationSettings
import com.aether.core.database.prefs.LockScreenPrivacy
import com.aether.core.database.prefs.NotificationPreferences
import com.aether.core.database.prefs.NotificationPreferencesRepository
import com.aether.core.database.prefs.VibrationPattern
import com.aether.feature.settings.ui.displayTitle
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.toImmutableList
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/** A notification tone; [uri] `null` = system default, [ChatNotificationSettings.SILENT_TONE] = silent. */
@Immutable
data class ToneUi(val uri: String?, val title: String?) {
    val isSilent: Boolean get() = uri == ChatNotificationSettings.SILENT_TONE
    val isDefault: Boolean get() = uri == null
}

@Immutable
data class CustomChatUi(
    val chatId: String,
    val title: String?,
    val tone: ToneUi,
    val vibration: VibrationPattern?,
    val highPriority: Boolean,
    val channelId: String,
)

@Immutable
data class ChatOption(val chatId: String, val title: String?)

@Immutable
data class NotificationStudioUiState(
    val lockScreenPrivacy: LockScreenPrivacy = LockScreenPrivacy.ShowNameAndMessage,
    val messageTone: ToneUi = ToneUi(null, null),
    val groupTone: ToneUi = ToneUi(null, null),
    val messageVibration: VibrationPattern = VibrationPattern.DEFAULT,
    val groupVibration: VibrationPattern = VibrationPattern.DEFAULT,
    val inAppSounds: Boolean = true,
    val customChats: ImmutableList<CustomChatUi> = persistentListOf(),
    val chatOptions: ImmutableList<ChatOption> = persistentListOf(),
)

/** Resolves ringtone titles (a content-provider query, so always called off the main thread). */
class ToneTitleResolver @Inject constructor(@ApplicationContext private val context: Context) {
    private val cache = ConcurrentHashMap<String, String>()

    fun title(uri: String?): String? {
        if (uri.isNullOrEmpty()) return null
        cache[uri]?.let { return it }
        val title = runCatching { RingtoneManager.getRingtone(context, uri.toUri())?.getTitle(context) }.getOrNull()
        return title?.also { cache[uri] = it }
    }
}

@HiltViewModel
class NotificationStudioViewModel @Inject constructor(
    private val repository: NotificationPreferencesRepository,
    private val channelManager: NotificationChannelManager,
    private val toneTitles: ToneTitleResolver,
    val vibrationPreviewer: VibrationPreviewer,
    dispatchers: AetherDispatchers,
    chatDao: ChatDao,
) : ViewModel() {

    private val chats: Flow<List<Pair<ChatOption, Boolean>>> = chatDao.observeChatList(
        archived = false,
        includeLocked = false,
    ).map { list ->
        list.map { ChatOption(it.chat.id.value, it.displayTitle()) to (it.chat.type == ChatType.GROUP) }
    }

    val state: StateFlow<NotificationStudioUiState> = combine(repository.preferences, chats) { prefs, chats ->
        prefs.toUiState(chats.map { it.first }, toneTitles::title)
    }.flowOn(dispatchers.io).stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS), NotificationStudioUiState())

    init {
        // Keep Android channels in lock-step with the stored preferences while the studio is open.
        viewModelScope.launch(dispatchers.io) {
            combine(
                repository.preferences,
                chats,
            ) { prefs, chats -> prefs to chats.associate { it.first.chatId to (it.first.title ?: "") } }
                .collect { (prefs, titles) -> channelManager.sync(prefs, titles.filterValues { it.isNotEmpty() }) }
        }
    }

    fun setLockScreenPrivacy(mode: LockScreenPrivacy) = launch { repository.setLockScreenPrivacy(mode) }
    fun setInAppSounds(enabled: Boolean) = launch { repository.setInAppSounds(enabled) }
    fun setMessageTone(uri: String?) = launch { repository.setMessageTone(uri) }
    fun setGroupTone(uri: String?) = launch { repository.setGroupTone(uri) }
    fun setMessageVibration(pattern: VibrationPattern) = launch { repository.setMessageVibration(pattern) }
    fun setGroupVibration(pattern: VibrationPattern) = launch { repository.setGroupVibration(pattern) }
    fun customizeChat(chatId: String) = launch { repository.updateChat(chatId) { it } }
    fun setChatTone(chatId: String, uri: String?) = launch { repository.updateChat(chatId) { it.copy(toneUri = uri) } }
    fun setChatVibration(
        chatId: String,
        pattern: VibrationPattern?,
    ) = launch { repository.updateChat(chatId) { it.copy(vibration = pattern) } }
    fun setChatHighPriority(chatId: String, enabled: Boolean) = launch { repository.updateChat(chatId) { it.copy(highPriority = enabled) } }
    fun removeChat(chatId: String) = launch { repository.removeChat(chatId) }

    private fun launch(block: suspend () -> Unit) {
        viewModelScope.launch { block() }
    }

    private companion object {
        const val STOP_TIMEOUT_MILLIS = 5_000L
    }
}

internal fun NotificationPreferences.toUiState(chats: List<ChatOption>, toneTitle: (String?) -> String?): NotificationStudioUiState {
    val titles = chats.associate { it.chatId to it.title }
    return NotificationStudioUiState(
        lockScreenPrivacy = lockScreenPrivacy,
        messageTone = ToneUi(messageToneUri, toneTitle(messageToneUri)),
        groupTone = ToneUi(groupToneUri, toneTitle(groupToneUri)),
        messageVibration = messageVibration,
        groupVibration = groupVibration,
        inAppSounds = inAppSounds,
        customChats = this.chats.map { (chatId, settings) ->
            CustomChatUi(
                chatId = chatId,
                title = titles[chatId],
                tone = ToneUi(settings.toneUri, toneTitle(settings.toneUri)),
                vibration = settings.vibration,
                highPriority = settings.highPriority,
                channelId = settings.channelId(chatId),
            )
        }.sortedBy { it.title.orEmpty().lowercase() }.toImmutableList(),
        chatOptions = chats.filter { it.chatId !in this.chats }.toImmutableList(),
    )
}
