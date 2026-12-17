package com.aether.feature.calls.ptt

import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.aether.core.webrtc.ptt.PttUiState
import com.aether.feature.calls.engine.CallTargetResolver
import com.aether.feature.calls.engine.PushToTalkEngine
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

enum class PttPhase { JOINING, UNAVAILABLE, IDLE, LOCAL_TALKING, REMOTE_TALKING }

@Immutable
data class PttScreenModel(
    val phase: PttPhase = PttPhase.JOINING,
    /** Who holds the floor when someone else talks (`null` = unknown account). */
    val talkerName: String? = null,
    /** The last press was refused because the floor is taken. */
    val busy: Boolean = false,
)

/** Walkie-talkie channel screen (Phase 158): joins the chat's room, maps floor state, and press/release. */
@HiltViewModel
class PushToTalkViewModel @Inject constructor(
    private val engine: PushToTalkEngine,
    private val targets: CallTargetResolver,
) : ViewModel() {
    private val availability = MutableStateFlow<Boolean?>(null)
    private val names = MutableStateFlow<Map<String, String>>(emptyMap())
    private var joinedChat: String? = null

    init {
        viewModelScope.launch {
            engine.state.map { it.talkerId }.distinctUntilChanged().collect { id ->
                if (id != null && id !in names.value) targets.participantName(id)?.let { n -> names.value = names.value + (id to n) }
            }
        }
    }

    val state: StateFlow<PttScreenModel> = combine(engine.state, availability, names) { ptt, available, known ->
        map(ptt, available, known)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS), PttScreenModel())

    fun join(chatId: String) {
        if (joinedChat == chatId) return
        joinedChat = chatId
        viewModelScope.launch {
            val room = targets.pushToTalkRoom(chatId)
            availability.value = room != null
            if (room != null) engine.join(room)
        }
    }

    fun press() = engine.press()
    fun release() = engine.release()

    fun leave() = engine.leave()

    override fun onCleared() = engine.leave()

    private companion object {
        const val STOP_TIMEOUT_MS = 5_000L

        fun map(ptt: PttUiState, available: Boolean?, names: Map<String, String>): PttScreenModel {
            if (available == false) return PttScreenModel(PttPhase.UNAVAILABLE)
            val phase = when {
                !ptt.connected -> PttPhase.JOINING
                ptt.localTalking -> PttPhase.LOCAL_TALKING
                ptt.talkerId != null -> PttPhase.REMOTE_TALKING
                else -> PttPhase.IDLE
            }
            return PttScreenModel(phase, ptt.talkerId?.let(names::get), ptt.busy)
        }
    }
}
