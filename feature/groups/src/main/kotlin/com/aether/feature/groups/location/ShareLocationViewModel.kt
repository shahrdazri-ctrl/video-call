package com.aether.feature.groups.location

import androidx.annotation.StringRes
import androidx.compose.runtime.Immutable
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.navigation.toRoute
import com.aether.core.common.id.Ulid
import com.aether.core.common.navigation.AetherDestination
import com.aether.core.sync.location.LiveDuration
import com.aether.core.sync.location.LiveLocationRepository
import com.aether.core.sync.location.LiveShare
import com.aether.core.sync.location.LocationFix
import com.aether.feature.groups.R
import dagger.hilt.android.lifecycle.HiltViewModel
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import javax.inject.Inject
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

@Immutable
data class PositionUi(val latitude: Double, val longitude: Double, val accuracyMeters: Float?)

@Immutable
data class ShareLocationUiState(
    val permissionGranted: Boolean = false,
    val locating: Boolean = false,
    val position: PositionUi? = null,
    val label: String = "",
    val duration: LiveDuration = LiveDuration.HOUR_1,
    /** Formatted end time of our running live share in this chat, if any. */
    val liveUntil: String? = null,
    val working: Boolean = false,
    @StringRes val message: Int? = null,
)

interface ShareLocationActions {
    fun onPermissionResult(granted: Boolean)
    fun onRefresh()
    fun onLabel(value: String)
    fun onDuration(duration: LiveDuration)
    fun onSendPin()
    fun onStartLive()
    fun onStopLive()
}

/** Phase 115 — pick between a static pin of the current position and an opt-in live share (15 m / 1 h / 8 h). */
@HiltViewModel
class ShareLocationViewModel @Inject constructor(
    savedState: SavedStateHandle,
    private val locations: LiveLocationRepository,
) : ViewModel(), ShareLocationActions {
    private val chatId: Ulid? = Ulid.parseOrNull(savedState.toRoute<AetherDestination.ShareLocation>().chatId)
    private val local = MutableStateFlow(ShareLocationUiState(permissionGranted = locations.hasPermission()))
    private val done = Channel<Unit>(Channel.BUFFERED)

    /** Emits once a pin or live share was sent: the screen closes back to the chat. */
    val sent: Flow<Unit> = done.receiveAsFlow()

    private val share: Flow<LiveShare?> = chatId?.let { locations.observeShare(it) } ?: flowOf(null)

    val state: StateFlow<ShareLocationUiState> = combine(local, share) { ui, live ->
        ui.copy(liveUntil = live?.until?.let(::formatTime))
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS), local.value)

    init {
        if (local.value.permissionGranted) onRefresh()
    }

    override fun onPermissionResult(granted: Boolean) {
        local.update { it.copy(permissionGranted = granted, message = if (granted) null else R.string.groups_location_permission) }
        if (granted) onRefresh()
    }

    override fun onRefresh() {
        if (local.value.locating) return
        local.update { it.copy(locating = true) }
        viewModelScope.launch {
            val fix = locations.currentFix()
            local.update {
                it.copy(
                    locating = false,
                    position = fix?.let { f -> PositionUi(f.latitude, f.longitude, f.accuracyMeters) } ?: it.position,
                    message = if (fix == null) R.string.groups_location_unavailable else it.message,
                )
            }
        }
    }

    override fun onLabel(value: String) = local.update { it.copy(label = value.take(MAX_LABEL)) }

    override fun onDuration(duration: LiveDuration) = local.update { it.copy(duration = duration) }

    override fun onSendPin() = act { chat, fix -> locations.sendPin(chat, fix, local.value.label) }

    override fun onStartLive() = act { chat, fix -> locations.startLive(chat, local.value.duration, fix) }

    override fun onStopLive() {
        val chat = chatId ?: return
        viewModelScope.launch { locations.stopLive(chat) }
    }

    fun onMessageShown() = local.update { it.copy(message = null) }

    private fun act(block: suspend (Ulid, LocationFix) -> Ulid?) {
        val chat = chatId ?: return
        val position = local.value.position ?: return
        if (local.value.working) return
        local.update { it.copy(working = true) }
        viewModelScope.launch {
            val fix = LocationFix(position.latitude, position.longitude, position.accuracyMeters, atMillis = System.currentTimeMillis())
            val result = runCatching { block(chat, fix) }.getOrNull()
            local.update { it.copy(working = false, message = if (result == null) R.string.groups_location_failed else null) }
            if (result != null) done.send(Unit)
        }
    }

    private fun formatTime(instant: Instant): String =
        DateTimeFormatter.ofLocalizedTime(FormatStyle.SHORT).withZone(ZoneId.systemDefault()).format(instant)

    private companion object {
        const val STOP_TIMEOUT_MILLIS = 5_000L
        const val MAX_LABEL = 80
    }
}
