package com.aether.feature.groups.invite

import androidx.annotation.StringRes
import androidx.compose.runtime.Immutable
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.navigation.toRoute
import com.aether.core.common.dispatchers.AetherDispatchers
import com.aether.core.common.id.Ulid
import com.aether.core.common.navigation.AetherDestination
import com.aether.core.designsystem.avatar.AvatarUiModel
import com.aether.core.sync.groups.GroupAction
import com.aether.core.sync.groups.GroupInviteRepository
import com.aether.core.sync.groups.GroupRepository
import com.aether.feature.groups.common.GroupAvatarUi
import com.aether.feature.groups.common.GroupErrors
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.toImmutableList
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Immutable
data class JoinRequestUi(val userId: String, val name: String, val username: String?, val avatarPath: String?)

@Immutable
data class GroupInviteUiState(
    val loading: Boolean = true,
    val groupName: String = "",
    val avatar: GroupAvatarUi? = null,
    val isAdmin: Boolean = false,
    val canApprove: Boolean = false,
    val joinApproval: Boolean = false,
    val link: String? = null,
    val qr: QrMatrix? = null,
    val requests: ImmutableList<JoinRequestUi> = persistentListOf(),
    val working: Boolean = false,
    @StringRes val message: Int? = null,
)

/** What the invite screen can ask for (implemented by [GroupInviteViewModel]; fakes in tests). */
interface GroupInviteActions {
    fun onResetLink()

    fun onRevokeLink()

    fun onApprove(userId: String)

    fun onDecline(userId: String)
}

/** Phase 112 — revocable invite link, branded QR code and the join-approval queue. */
@HiltViewModel
class GroupInviteViewModel @Inject constructor(
    savedStateHandle: SavedStateHandle,
    private val invites: GroupInviteRepository,
    private val groups: GroupRepository,
    private val dispatchers: AetherDispatchers,
) : ViewModel(), GroupInviteActions {
    val groupId: Ulid = Ulid.parse(savedStateHandle.toRoute<AetherDestination.GroupInvite>().groupId)

    private val local = MutableStateFlow(GroupInviteUiState())

    private val link = invites.observeInvite(groupId).map { it?.uri }.distinctUntilChanged()
    private val qr = link.map { uri -> uri?.let { withContext(dispatchers.default) { QrMatrix.encode(it) } } }

    val state: StateFlow<GroupInviteUiState> = combine(
        local,
        groups.observeGroup(groupId),
        combine(link, qr) { l, q -> l to q },
        invites.observeJoinRequests(groupId),
    ) { ui, details, (uri, matrix), requests ->
        if (details == null) return@combine ui
        val group = details.group
        ui.copy(
            loading = false,
            groupName = group.name,
            avatar = GroupAvatarUi(
                id = group.id.toString(),
                name = group.name,
                imagePath = groups.avatarPath(group),
                members = details.previewMembers.map { AvatarUiModel(it.userId, it.displayName, it.avatarPath) }.toImmutableList(),
            ),
            isAdmin = details.isAdmin,
            canApprove = details.can(GroupAction.APPROVE_JOIN_REQUESTS),
            joinApproval = group.joinApprovalRequired,
            link = uri,
            qr = matrix,
            requests = requests.map { JoinRequestUi(it.userId, it.displayName, it.username, it.avatarPath) }.toImmutableList(),
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS), GroupInviteUiState())

    override fun onResetLink() = run { invites.resetLink(groupId) }

    override fun onRevokeLink() = run { invites.revokeLink(groupId) }

    override fun onApprove(userId: String) = run { invites.approve(groupId, userId) }

    override fun onDecline(userId: String) = run { invites.decline(groupId, userId) }

    fun onMessageShown() = local.update { it.copy(message = null) }

    private fun run(block: suspend () -> Unit) {
        local.update { it.copy(working = true) }
        viewModelScope.launch {
            runCatching { block() }
                .onSuccess { local.update { it.copy(working = false) } }
                .onFailure { error -> local.update { it.copy(working = false, message = GroupErrors.messageFor(error)) } }
        }
    }

    private companion object {
        const val STOP_TIMEOUT_MS = 5_000L
    }
}
