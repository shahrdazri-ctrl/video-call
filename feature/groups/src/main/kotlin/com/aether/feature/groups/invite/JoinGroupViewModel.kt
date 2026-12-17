package com.aether.feature.groups.invite

import androidx.annotation.StringRes
import androidx.compose.runtime.Immutable
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.navigation.toRoute
import com.aether.core.common.navigation.AetherDestination
import com.aether.core.sync.groups.GroupInvite
import com.aether.core.sync.groups.GroupInviteRepository
import com.aether.core.sync.groups.JoinState
import com.aether.feature.groups.common.GroupErrors
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

@Immutable
data class JoinGroupUiState(
    val valid: Boolean = true,
    val groupId: String? = null,
    val joinState: JoinState = JoinState.IDLE,
    val working: Boolean = false,
    @StringRes val message: Int? = null,
)

/** Phase 112 — opened from an `aether://join/…` link or a scanned QR code. */
@HiltViewModel
class JoinGroupViewModel @Inject constructor(
    savedStateHandle: SavedStateHandle,
    private val invites: GroupInviteRepository,
) : ViewModel() {
    private val invite: GroupInvite? = GroupInvite.parse(savedStateHandle.toRoute<AetherDestination.JoinGroup>().inviteCode)
    private val local = MutableStateFlow(JoinGroupUiState(valid = invite != null, groupId = invite?.groupId?.toString()))

    val state: StateFlow<JoinGroupUiState> = combine(
        local,
        invite?.let { invites.observeJoinState(it.groupId) } ?: flowOf(JoinState.IDLE),
    ) { ui, join -> ui.copy(joinState = join) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS), local.value)

    fun onRequestJoin() {
        val target = invite ?: return
        local.update { it.copy(working = true) }
        viewModelScope.launch {
            runCatching { invites.requestToJoin(target) }
                .onSuccess { local.update { it.copy(working = false) } }
                .onFailure { error -> local.update { it.copy(working = false, message = GroupErrors.messageFor(error)) } }
        }
    }

    fun onMessageShown() = local.update { it.copy(message = null) }

    private companion object {
        const val STOP_TIMEOUT_MS = 5_000L
    }
}
