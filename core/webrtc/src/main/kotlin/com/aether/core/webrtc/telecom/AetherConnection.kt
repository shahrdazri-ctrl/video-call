package com.aether.core.webrtc.telecom

import android.net.Uri
import android.os.Build
import android.telecom.CallAudioState
import android.telecom.CallEndpoint
import android.telecom.Connection
import android.telecom.DisconnectCause
import android.telecom.TelecomManager
import android.telecom.VideoProfile
import androidx.annotation.RequiresApi
import com.aether.core.common.log.SafeLogger

/**
 * Self-managed Telecom connection for one Aether call (Phase 147). Every callback is forwarded to
 * [TelecomCallEvents]; the media engine drives the connection state back through [markActive] / [markDisconnected].
 */
class AetherConnection internal constructor(
    val info: TelecomCallInfo,
    private val registry: TelecomCallRegistry,
) : Connection() {
    private val events: TelecomCallEvents? get() = registry.events

    init {
        connectionProperties = PROPERTY_SELF_MANAGED
        connectionCapabilities = CAPABILITY_HOLD or CAPABILITY_SUPPORT_HOLD or CAPABILITY_MUTE or
            (if (info.video) CAPABILITY_SUPPORTS_VT_LOCAL_BIDIRECTIONAL or CAPABILITY_SUPPORTS_VT_REMOTE_BIDIRECTIONAL else 0)
        audioModeIsVoip = true
        videoState = if (info.video) VideoProfile.STATE_BIDIRECTIONAL else VideoProfile.STATE_AUDIO_ONLY
        setAddress(Uri.fromParts(PhoneAccountRegistrar.URI_SCHEME, info.peerId, null), TelecomManager.PRESENTATION_ALLOWED)
        setCallerDisplayName(info.displayName, TelecomManager.PRESENTATION_ALLOWED)
        registry.attach(info.callId, this)
    }

    override fun onShowIncomingCallUi() {
        events?.onShowIncomingCallUi(info.callId)
    }

    override fun onAnswer(videoState: Int) {
        events?.onAnswer(info.callId, VideoProfile.isVideo(videoState) && info.video)
    }

    override fun onAnswer() = onAnswer(if (info.video) VideoProfile.STATE_BIDIRECTIONAL else VideoProfile.STATE_AUDIO_ONLY)

    override fun onReject() {
        events?.onReject(info.callId)
    }

    override fun onReject(rejectReason: Int) = onReject()

    override fun onDisconnect() {
        events?.onDisconnect(info.callId)
    }

    override fun onAbort() {
        events?.onDisconnect(info.callId)
    }

    override fun onHold() {
        setOnHold()
        events?.onHold(info.callId, held = true)
    }

    override fun onUnhold() {
        setActive()
        events?.onHold(info.callId, held = false)
    }

    override fun onSilence() {
        events?.onSilence(info.callId)
    }

    @Deprecated("Deprecated in API 34; onCallEndpointChanged/onMuteStateChanged are used there")
    override fun onCallAudioStateChanged(state: CallAudioState?) {
        if (state == null || Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) return
        events?.onMuteRequested(info.callId, state.isMuted)
        events?.onAudioEndpoint(info.callId, routeOf(state.route))
    }

    @RequiresApi(Build.VERSION_CODES.UPSIDE_DOWN_CAKE)
    override fun onCallEndpointChanged(callEndpoint: CallEndpoint) {
        val endpoint = when (callEndpoint.endpointType) {
            CallEndpoint.TYPE_EARPIECE -> TelecomAudioEndpoint.EARPIECE
            CallEndpoint.TYPE_SPEAKER -> TelecomAudioEndpoint.SPEAKER
            CallEndpoint.TYPE_WIRED_HEADSET -> TelecomAudioEndpoint.WIRED_HEADSET
            CallEndpoint.TYPE_BLUETOOTH -> TelecomAudioEndpoint.BLUETOOTH
            CallEndpoint.TYPE_STREAMING -> TelecomAudioEndpoint.STREAMING
            else -> TelecomAudioEndpoint.UNKNOWN
        }
        events?.onAudioEndpoint(info.callId, endpoint)
    }

    @RequiresApi(Build.VERSION_CODES.UPSIDE_DOWN_CAKE)
    override fun onMuteStateChanged(isMuted: Boolean) {
        events?.onMuteRequested(info.callId, isMuted)
    }

    /** Media is flowing (outgoing answered, or incoming accepted). */
    fun markActive() {
        if (state != STATE_ACTIVE) setActive()
    }

    fun markDialing() = setDialing()

    fun markDisconnected(reason: Int) {
        if (state == STATE_DISCONNECTED) return
        setDisconnected(DisconnectCause(reason))
        destroy()
        registry.remove(info.callId)
        SafeLogger.i(TAG) { "telecom connection closed (cause=$reason)" }
    }

    fun setVideo(enabled: Boolean) {
        videoState = if (enabled) VideoProfile.STATE_BIDIRECTIONAL else VideoProfile.STATE_AUDIO_ONLY
    }

    private fun routeOf(route: Int): TelecomAudioEndpoint = when (route) {
        CallAudioState.ROUTE_EARPIECE -> TelecomAudioEndpoint.EARPIECE
        CallAudioState.ROUTE_SPEAKER -> TelecomAudioEndpoint.SPEAKER
        CallAudioState.ROUTE_WIRED_HEADSET -> TelecomAudioEndpoint.WIRED_HEADSET
        CallAudioState.ROUTE_BLUETOOTH -> TelecomAudioEndpoint.BLUETOOTH
        else -> TelecomAudioEndpoint.UNKNOWN
    }

    private companion object {
        const val TAG = "AetherConnection"
    }
}
