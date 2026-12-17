package com.aether.feature.groups.permissions

import androidx.annotation.StringRes
import androidx.compose.runtime.Immutable
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.navigation.toRoute
import com.aether.core.common.id.Ulid
import com.aether.core.common.navigation.AetherDestination
import com.aether.core.sync.groups.AdminAction
import com.aether.core.sync.groups.AdminLogEntry
import com.aether.core.sync.groups.GroupAction
import com.aether.core.sync.groups.GroupDetails
import com.aether.core.sync.groups.GroupPolicyFlags
import com.aether.core.sync.groups.GroupRepository
import com.aether.core.sync.groups.SlowMode
import com.aether.feature.groups.common.GroupErrors
import dagger.hilt.android.lifecycle.HiltViewModel
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import javax.inject.Inject
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.toImmutableList
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

@Immutable
data class PermissionToggleUi(val action: GroupAction, val enabled: Boolean)

/** Someone named in the log: the local user, a current member, or (`name == null`) someone who has since left. */
@Immutable
data class LogPersonUi(val name: String?, val isSelf: Boolean = false)

/** One rendered Admin Action Log row; names are resolved and the time is pre-formatted by the view model. */
@Immutable
data class AdminLogRowUi(
    val id: String,
    val actor: LogPersonUi,
    val action: AdminAction,
    val targets: ImmutableList<LogPersonUi>,
    val detail: String?,
    val time: String,
)

@Immutable
data class GroupPermissionsUiState(
    val loading: Boolean = true,
    val groupName: String = "",
    val canEdit: Boolean = false,
    val toggles: ImmutableList<PermissionToggleUi> = persistentListOf(),
    val slowMode: SlowMode = SlowMode.OFF,
    val joinApproval: Boolean = false,
    val log: ImmutableList<AdminLogRowUi> = persistentListOf(),
    val working: Boolean = false,
    @StringRes val message: Int? = null,
)

/** What the permissions screen can ask for (implemented by [GroupPermissionsViewModel]; fakes in tests). */
interface GroupPermissionsActions {
    fun onToggle(action: GroupAction, enabled: Boolean)

    fun onSlowMode(mode: SlowMode)

    fun onJoinApproval(enabled: Boolean)
}

/** Phase 111 — permission toggles, Slow Mode, join approval and the encrypted Admin Action Log. */
@HiltViewModel
class GroupPermissionsViewModel @Inject constructor(
    savedStateHandle: SavedStateHandle,
    private val groups: GroupRepository,
) : ViewModel(), GroupPermissionsActions {
    val groupId: Ulid = Ulid.parse(savedStateHandle.toRoute<AetherDestination.GroupPermissions>().groupId)

    private val local = MutableStateFlow(GroupPermissionsUiState())
    private var current: GroupDetails? = null
    private val timeFormat = DateTimeFormatter.ofLocalizedDateTime(FormatStyle.SHORT).withZone(ZoneId.systemDefault())

    val state: StateFlow<GroupPermissionsUiState> = combine(
        local,
        groups.observeGroup(groupId),
        groups.observeActiveMembers(groupId),
        groups.observeAdminLog(groupId),
    ) { ui, details, members, log ->
        current = details
        if (details == null) return@combine ui
        val names = members.associate { it.userId to LogPersonUi(it.displayName, it.isSelf) }
        ui.copy(
            loading = false,
            groupName = details.group.name,
            canEdit = details.isAdmin,
            toggles = GroupPolicyFlags.TOGGLES
                .map { PermissionToggleUi(it, details.group.permissions and it.flag != 0L) }
                .toImmutableList(),
            slowMode = SlowMode.fromSeconds(details.group.slowModeSeconds),
            joinApproval = details.group.joinApprovalRequired,
            log = if (details.isAdmin) log.map { it.toRow(names) }.toImmutableList() else persistentListOf(),
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS), GroupPermissionsUiState())

    override fun onToggle(action: GroupAction, enabled: Boolean) = update { group ->
        val policy = group.group
        Triple(
            GroupPolicyFlags.with(policy.permissions, action, enabled),
            SlowMode.fromSeconds(policy.slowModeSeconds),
            policy.joinApprovalRequired,
        )
    }

    override fun onSlowMode(mode: SlowMode) = update { group ->
        Triple(group.group.permissions, mode, group.group.joinApprovalRequired)
    }

    override fun onJoinApproval(enabled: Boolean) = update { group ->
        Triple(group.group.permissions, SlowMode.fromSeconds(group.group.slowModeSeconds), enabled)
    }

    fun onMessageShown() = local.update { it.copy(message = null) }

    private fun update(policy: (GroupDetails) -> Triple<Long, SlowMode, Boolean>) {
        val group = current ?: return
        val (toggles, slowMode, approval) = policy(group)
        local.update { it.copy(working = true) }
        viewModelScope.launch {
            runCatching { groups.setPolicy(groupId, toggles, slowMode, approval) }
                .onSuccess { local.update { it.copy(working = false) } }
                .onFailure { error -> local.update { it.copy(working = false, message = GroupErrors.messageFor(error)) } }
        }
    }

    private fun AdminLogEntry.toRow(names: Map<String, LogPersonUi>) = AdminLogRowUi(
        id = id,
        actor = names[actor] ?: FORMER,
        action = action,
        targets = targets.map { names[it] ?: FORMER }.toImmutableList(),
        detail = detail,
        time = timeFormat.format(at),
    )

    companion object {
        private const val STOP_TIMEOUT_MS = 5_000L
        private val FORMER = LogPersonUi(name = null)
    }
}
