package com.aether.core.webrtc.ice

import com.aether.core.common.log.SafeLogger
import com.aether.core.webrtc.net.NetworkHandover
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/** ICE connectivity reduced to what the restart logic needs. */
enum class IceLinkState { NEW, CHECKING, CONNECTED, DISCONNECTED, FAILED, CLOSED }

/** Measurement of one handover: time from the network change until media flows again. */
data class HandoverBlip(val handover: NetworkHandover, val blipMs: Long)

/**
 * Seamless network handover (Phase 145). On every [NetworkHandover] (debounced, since Android often reports
 * Wi-Fi → none → cellular in quick succession) the controller triggers an ICE restart via [restartIce]; it also restarts
 * when ICE reports FAILED, or DISCONNECTED for longer than [disconnectGraceMs]. The audio blip — handover until ICE is
 * CONNECTED again — is published in [lastBlip] (target < 1.2 s).
 */
class IceRestartController(
    private val scope: CoroutineScope,
    private val nowMillis: () -> Long,
    private val restartIce: suspend () -> Unit,
    private val debounceMs: Long = DEBOUNCE_MS,
    private val disconnectGraceMs: Long = DISCONNECT_GRACE_MS,
) {
    private val _lastBlip = MutableStateFlow<HandoverBlip?>(null)
    val lastBlip: StateFlow<HandoverBlip?> = _lastBlip.asStateFlow()

    private var pendingHandover: NetworkHandover? = null
    private var debounceJob: Job? = null
    private var disconnectJob: Job? = null
    private var linkState = IceLinkState.NEW
    var restarts: Int = 0
        private set

    fun observe(handovers: Flow<NetworkHandover>): Job = scope.launch { handovers.collect(::onHandover) }

    fun onHandover(handover: NetworkHandover) {
        if (handover.toTransport == null) {
            // Connectivity lost: nothing to restart onto yet; remember when the blip started.
            if (pendingHandover == null) pendingHandover = handover
            return
        }
        if (pendingHandover == null) pendingHandover = handover
        debounceJob?.cancel()
        debounceJob = scope.launch {
            delay(debounceMs)
            restart("handover ${handover.fromTransport} -> ${handover.toTransport}")
        }
    }

    fun onIceState(state: IceLinkState) {
        linkState = state
        when (state) {
            IceLinkState.CONNECTED -> {
                disconnectJob?.cancel()
                pendingHandover?.let { handover ->
                    val blip = HandoverBlip(handover, (nowMillis() - handover.atMonotonicMillis).coerceAtLeast(0))
                    _lastBlip.value = blip
                    SafeLogger.i(TAG) { "handover blip ${blip.blipMs} ms" }
                }
                pendingHandover = null
            }
            IceLinkState.DISCONNECTED -> {
                if (disconnectJob?.isActive == true) return
                disconnectJob = scope.launch {
                    delay(disconnectGraceMs)
                    if (linkState == IceLinkState.DISCONNECTED) restart("disconnected for $disconnectGraceMs ms")
                }
            }
            IceLinkState.FAILED -> scope.launch { restart("ice failed") }
            else -> Unit
        }
    }

    fun cancel() {
        debounceJob?.cancel()
        disconnectJob?.cancel()
    }

    private suspend fun restart(reason: String) {
        restarts++
        SafeLogger.i(TAG) { "ICE restart #$restarts: $reason" }
        restartIce()
    }

    companion object {
        const val DEBOUNCE_MS = 300L
        const val DISCONNECT_GRACE_MS = 1_500L
        private const val TAG = "IceRestart"
    }
}
