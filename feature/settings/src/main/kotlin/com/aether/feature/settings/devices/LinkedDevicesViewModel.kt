package com.aether.feature.settings.devices

import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.aether.core.common.log.SafeLogger
import com.aether.core.common.time.Clock
import com.aether.core.database.entity.DeviceEntity
import com.aether.core.database.model.DevicePlatform
import com.aether.core.sync.account.DeviceLinkManager
import dagger.hilt.android.lifecycle.HiltViewModel
import java.io.IOException
import javax.inject.Inject
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.toImmutableList
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** What the Linked Devices screen needs from the device registry (bound to [DeviceLinkManager]). */
interface LinkedDevicesGateway {
    val devices: Flow<List<DeviceEntity>>
    val isPrimary: Flow<Boolean>

    suspend fun refresh()

    suspend fun revoke(deviceId: Int)
}

class ManagedLinkedDevices @Inject constructor(private val manager: DeviceLinkManager) : LinkedDevicesGateway {
    override val devices: Flow<List<DeviceEntity>> = manager.selfDevices
    override val isPrimary: Flow<Boolean> = manager.isPrimary

    override suspend fun refresh() {
        manager.refresh()
    }

    override suspend fun revoke(deviceId: Int) = manager.revoke(deviceId)
}

@Immutable
data class LinkedDeviceUi(
    val deviceId: Int,
    val name: String?,
    val platform: DevicePlatform,
    val isCurrent: Boolean,
    val linkedAtMillis: Long,
    val lastActiveAtMillis: Long?,
    val city: String?,
)

@Immutable
data class LinkedDevicesUiState(
    val devices: ImmutableList<LinkedDeviceUi> = persistentListOf(),
    val isPrimary: Boolean = false,
    val refreshing: Boolean = false,
    val removing: Int? = null,
    val offline: Boolean = false,
    val nowMillis: Long = 0,
)

/** Phase 164 — the account's devices from Room (SSOT), refreshed from the gateway, with one-tap remote logout. */
@HiltViewModel
class LinkedDevicesViewModel @Inject constructor(
    private val gateway: LinkedDevicesGateway,
    private val clock: Clock,
) : ViewModel() {
    private data class Local(val refreshing: Boolean = true, val removing: Int? = null, val offline: Boolean = false)

    private val local = MutableStateFlow(Local())

    val state: StateFlow<LinkedDevicesUiState> = combine(gateway.devices, gateway.isPrimary, local) { devices, primary, l ->
        LinkedDevicesUiState(
            devices = devices.filter { it.revokedAt == null }.map { it.toUi() }.toImmutableList(),
            isPrimary = primary,
            refreshing = l.refreshing,
            removing = l.removing,
            offline = l.offline,
            nowMillis = clock.nowMillis(),
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_MILLIS), LinkedDevicesUiState(refreshing = true))

    init {
        refresh()
    }

    fun refresh() {
        viewModelScope.launch {
            local.update { it.copy(refreshing = true) }
            val ok = attempt { gateway.refresh() }
            local.update { it.copy(refreshing = false, offline = !ok) }
        }
    }

    fun logOut(deviceId: Int) {
        if (local.value.removing != null) return
        local.update { it.copy(removing = deviceId) }
        viewModelScope.launch {
            val ok = attempt { gateway.revoke(deviceId) }
            local.update { it.copy(removing = null, offline = !ok) }
        }
    }

    private suspend fun attempt(block: suspend () -> Unit): Boolean = try {
        block()
        true
    } catch (e: IOException) {
        SafeLogger.w(TAG, e) { "linked devices request failed" }
        false
    }

    private fun DeviceEntity.toUi() = LinkedDeviceUi(
        deviceId = deviceId,
        name = name,
        platform = platform,
        isCurrent = isCurrentDevice,
        linkedAtMillis = linkedAt.toEpochMilli(),
        lastActiveAtMillis = lastActiveAt?.toEpochMilli(),
        city = lastLocationHint,
    )

    private companion object {
        const val TAG = "LinkedDevices"
        const val STOP_MILLIS = 5_000L
    }
}
