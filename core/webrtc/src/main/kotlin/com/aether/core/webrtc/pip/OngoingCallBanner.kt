package com.aether.core.webrtc.pip

import com.aether.core.common.time.Clock
import com.aether.core.webrtc.session.CallManager
import com.aether.core.webrtc.session.CallPhase
import com.aether.core.webrtc.session.CallUiState
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf

/** The pulsing emerald "Tap to return to call" bar shown above chats while a call runs in the background. */
data class CallBannerModel(
    val callId: String,
    val peerName: String,
    /** "در حال تماس…", "در حال زنگ خوردن…", "اتصال دوباره…", "در انتظار" or the elapsed `m:ss` / `h:mm:ss`. */
    val status: String,
    val muted: Boolean,
    val video: Boolean,
    /** The pulse animates while the call is live; it stops (solid bar) while reconnecting or on hold. */
    val pulsing: Boolean,
) {
    companion object {
        fun of(state: CallUiState, nowMillis: Long): CallBannerModel? {
            val status = when (state.phase) {
                CallPhase.CALLING -> "در حال تماس…"
                CallPhase.RINGING_REMOTE -> "در حال زنگ خوردن…"
                CallPhase.CONNECTING -> "در حال اتصال…"
                CallPhase.RECONNECTING -> "اتصال دوباره…"
                CallPhase.ON_HOLD -> "در انتظار"
                CallPhase.CONNECTED -> elapsed(nowMillis - (state.connectedAtMillis ?: nowMillis))
                // Ringing calls use the full-screen incoming UI, not the banner.
                CallPhase.RINGING_LOCAL, CallPhase.ENDED -> return null
            }
            return CallBannerModel(
                callId = state.callId,
                peerName = state.peer.displayName,
                status = status,
                muted = state.micMuted,
                video = state.videoCall,
                pulsing = state.phase == CallPhase.CONNECTED,
            )
        }

        fun elapsed(millis: Long): String {
            val total = (millis / MILLIS).coerceAtLeast(0)
            val h = total / SECONDS_PER_HOUR
            val m = total % SECONDS_PER_HOUR / SECONDS_PER_MINUTE
            val s = total % SECONDS_PER_MINUTE
            return if (h > 0) "%d:%02d:%02d".format(h, m, s) else "%d:%02d".format(m, s)
        }

        private const val MILLIS = 1_000L
        private const val SECONDS_PER_MINUTE = 60L
        private const val SECONDS_PER_HOUR = 3_600L
    }
}

/**
 * Drives the in-app ongoing-call banner (Phase 152): visible while a call is active and the call screen is not in the
 * foreground (the call Activity reports [setCallScreenVisible]; PiP counts as not visible inside the app). The
 * elapsed timer ticks once a second only while the banner is shown.
 */
@Singleton
class OngoingCallBanner internal constructor(
    callState: Flow<CallUiState?>,
    private val clock: Clock,
) {
    @Inject
    constructor(manager: CallManager, clock: Clock) : this(manager.callState, clock)

    private val callScreenVisible = MutableStateFlow(false)
    val isCallScreenVisible: StateFlow<Boolean> = callScreenVisible.asStateFlow()

    fun setCallScreenVisible(visible: Boolean) {
        callScreenVisible.value = visible
    }

    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    val banner: Flow<CallBannerModel?> = combine(callState, callScreenVisible) { state, visible -> state.takeUnless { visible } }
        .flatMapLatest { state ->
            if (state == null) {
                flowOf<CallBannerModel?>(null)
            } else {
                flow<CallBannerModel?> {
                    while (true) {
                        emit(CallBannerModel.of(state, clock.nowMillis()))
                        if (state.phase != CallPhase.CONNECTED) break
                        delay(TICK_MS)
                    }
                }
            }
        }
        .distinctUntilChanged()

    private companion object {
        const val TICK_MS = 1_000L
    }
}
