package com.aether.core.webrtc.session

import com.aether.core.common.log.SafeLogger
import com.aether.core.common.toHex
import com.aether.core.proto.wire.CallSignal
import com.aether.core.webrtc.audio.AudioRoute
import com.aether.core.webrtc.degradation.DegradationMonitor
import com.aether.core.webrtc.degradation.DegradationState
import com.aether.core.webrtc.e2ee.CallKeyEnvelope
import com.aether.core.webrtc.e2ee.CallMediaKeyRing
import com.aether.core.webrtc.ice.IceCandidateSpec
import com.aether.core.webrtc.ice.IceLinkState
import com.aether.core.webrtc.ice.IceRestartController
import com.aether.core.webrtc.ice.TrickleIceBatcher
import com.aether.core.webrtc.net.CallNetworkProfile
import com.aether.core.webrtc.screenshare.ScreenShareRequest
import com.aether.core.webrtc.sdp.OpusProfiles
import com.aether.core.webrtc.stats.CallStatsSample
import com.aether.core.webrtc.stats.LinkMetrics
import com.aether.core.webrtc.util.monotonicMillis
import com.google.protobuf.ByteString
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/**
 * State machine of one 1:1 call (Phases 149–150): signaling (offer/answer/trickle ICE/ICE restart/hangup), media
 * controls, the Audio-First degradation loop, handover restarts, E2EE key distribution and mid-call voice ↔ video
 * escalation with consent. All mutable state is confined to [CallSessionDeps.dispatcher] (single-threaded).
 */
class CallSessionController(
    val callId: ByteArray,
    val direction: CallDirectionKind,
    val peer: CallPeer,
    initialVideo: Boolean,
    private val deps: CallSessionDeps,
    initialRemoteDevice: Int = 0,
) {
    val callIdHex: String = callId.toHex()
    private val scope = CoroutineScope(SupervisorJob() + deps.dispatcher)
    private val localParticipantId = participantId(deps.identity.userId, deps.identity.deviceId)

    private val _state = MutableStateFlow(
        CallUiState(
            callId = callIdHex,
            peer = peer,
            direction = direction,
            phase = if (direction == CallDirectionKind.OUTGOING) CallPhase.CALLING else CallPhase.RINGING_LOCAL,
            videoCall = initialVideo,
            localVideoEnabled = initialVideo && direction == CallDirectionKind.OUTGOING,
            remoteVideoActive = false,
        ),
    )
    val state: StateFlow<CallUiState> = _state.asStateFlow()

    private val _appData = MutableSharedFlow<ByteArray>(extraBufferCapacity = APP_DATA_BUFFER)

    /** Non-control data-channel messages (Watch-Together, Phase 159). */
    val appData: SharedFlow<ByteArray> = _appData.asSharedFlow()

    /** Sends an application message (> 2 bytes, own magic byte) over the E2EE data channel. */
    fun sendAppData(bytes: ByteArray): Boolean {
        require(bytes.size > 2) { "app messages must not look like control messages" }
        return session?.sendData(bytes) ?: false
    }

    private val _videoTracks = MutableStateFlow(CallVideoTracks())
    val videoTracks: StateFlow<CallVideoTracks> = _videoTracks.asStateFlow()

    private var session: PeerSession? = null
    private var remoteDevice: Int = initialRemoteDevice
    // A call may initially ring all devices (device 0). The native receiver has a fixed key-provider id.
    private val receiverId = participantId(peer.userId, initialRemoteDevice)
    private var answeredBy: String? = null
    private var pendingRemoteOffer: String? = null
    private val pendingCandidates = ArrayList<IceCandidateSpec>()
    private var monitor: DegradationMonitor? = null
    private var iceRestart: IceRestartController? = null
    private var batcher: TrickleIceBatcher? = null
    private val keyRing = CallMediaKeyRing(localParticipantId)
    private var profile: CallNetworkProfile = deps.network.profile.value
    private var degradation: DegradationState? = null
    private var makingOffer = false
    private var switchingCamera = false
    private var projectionGeneration = 0L

    private val sendingVisuals: Boolean get() = state.value.localVideoEnabled || state.value.screenSharing

    private fun refreshVideo() {
        val current = state.value
        session?.setVideoSendAllowed(
            sendingVisuals && !current.audioOnlySaver && current.phase != CallPhase.ON_HOLD &&
                profile.allowsVideo && degradation?.videoAllowed != false,
        )
    }

    private var timeoutJob: Job? = null
    private var reconnectJob: Job? = null
    private val qualityAccumulator = CallQualityAccumulator()

    /** Running quality summary of this call (written to the call log when it ends). */
    val quality: CallQualityAccumulator get() = qualityAccumulator

    // ---------------------------------------------------------------------------------------------- lifecycle

    /** Outgoing: opens the media session and sends the offer. */
    fun start() = launch {
        check(direction == CallDirectionKind.OUTGOING) { "start() is for outgoing calls" }
        deps.audioRouting.start()
        val s = openSession()
        if (state.value.videoCall && !enableCamera(s, true)) {
            _state.update { it.copy(videoCall = false) }
        }
        makingOffer = true
        val sdp = try {
            s.createOffer(withVideo = state.value.videoCall)
        } finally {
            makingOffer = false
        }
        send { setOffer(CallSignal.SdpOffer.newBuilder().setSdp(sdp).setVideo(state.value.videoCall)) }
        // Offers are live-only. A phone waking for a push may have missed both the offer and early ICE.
        scope.launch {
            for (wait in OFFER_RETRY_DELAYS) {
                delay(wait)
                if (state.value.phase != CallPhase.CALLING) return@launch
                val offer = s.pendingOffer() ?: sdp
                send { setOffer(CallSignal.SdpOffer.newBuilder().setSdp(offer).setVideo(state.value.videoCall)) }
            }
        }
        timeoutJob = scope.launch {
            delay(deps.timeouts.noAnswerMs)
            if (state.value.phase == CallPhase.CALLING || state.value.phase == CallPhase.RINGING_REMOTE) {
                sendHangup(CallSignal.HangupDetail.Reason.TIMEOUT)
                end(CallEndReason.NO_ANSWER)
            }
        }
    }

    /** Incoming: registers the caller's offer, tells the caller we are ringing and arms the ring timeout. */
    fun ring(offer: CallSignal) = launch {
        check(direction == CallDirectionKind.INCOMING) { "ring() is for incoming calls" }
        remoteDevice = offer.fromDevice
        pendingRemoteOffer = offer.offer.sdp
        deps.audioRouting.start()
        send { setRinging(CallSignal.RingingNotice.getDefaultInstance()) }
        timeoutJob = scope.launch {
            delay(deps.timeouts.ringMs)
            if (state.value.phase == CallPhase.RINGING_LOCAL) end(CallEndReason.MISSED)
        }
    }

    fun answer(withVideo: Boolean) = launch {
        if (state.value.phase != CallPhase.RINGING_LOCAL) return@launch
        val offer = pendingRemoteOffer ?: return@launch
        timeoutJob?.cancel()
        val video = withVideo && state.value.videoCall && profile.allowsVideo
        _state.update { it.copy(phase = CallPhase.CONNECTING, videoCall = video, localVideoEnabled = video) }
        val s = openSession()
        s.setRemoteOffer(offer)
        pendingRemoteOffer = null
        val sending = video && enableCamera(s, true)
        val sdp = s.createAnswer(withVideo = sending)
        send { setAnswer(CallSignal.SdpAnswer.newBuilder().setSdp(sdp)) }
        deps.audioRouting.activate()
    }

    fun decline() = launch {
        if (state.value.phase != CallPhase.RINGING_LOCAL) return@launch
        sendHangup(CallSignal.HangupDetail.Reason.DECLINED)
        end(CallEndReason.DECLINED)
    }

    fun hangUp() = launch {
        if (!state.value.isActive) return@launch
        sendHangup(CallSignal.HangupDetail.Reason.NORMAL)
        val reason = when (state.value.phase) {
            CallPhase.CALLING, CallPhase.RINGING_REMOTE -> CallEndReason.CANCELLED
            CallPhase.RINGING_LOCAL -> CallEndReason.DECLINED
            else -> CallEndReason.HANGUP_LOCAL
        }
        end(reason)
    }

    /** Busy elsewhere (another call active): reject without ringing. */
    fun rejectBusy(offer: CallSignal) = launch {
        remoteDevice = offer.fromDevice
        sendHangup(CallSignal.HangupDetail.Reason.BUSY)
        end(CallEndReason.MISSED)
    }

    /** Telecom/platform failure: end without signaling more than a FAILED hangup. */
    fun fail() = launch {
        sendHangup(CallSignal.HangupDetail.Reason.FAILED)
        end(CallEndReason.FAILED)
    }

    // ---------------------------------------------------------------------------------------------- controls

    fun setMuted(muted: Boolean) = launch {
        session?.setMicrophoneEnabled(!muted)
        _state.update { it.copy(micMuted = muted) }
        session?.sendData(CallControlMessage.Muted(muted).encode())
    }

    fun toggleMute() = launch { setMutedNow(!state.value.micMuted) }

    private fun setMutedNow(muted: Boolean) {
        session?.setMicrophoneEnabled(!muted)
        _state.update { it.copy(micMuted = muted) }
        session?.sendData(CallControlMessage.Muted(muted).encode())
    }

    fun selectAudioRoute(route: AudioRoute) = launch { deps.audioRouting.select(route) }

    fun flipCamera() = launch {
        val s = session ?: return@launch
        if (!state.value.localVideoEnabled || switchingCamera) return@launch
        switchingCamera = true
        try {
            val switched = withTimeoutOrNull(CAMERA_SWITCH_TIMEOUT) { s.switchCamera() }
            if (switched == true && state.value.localVideoEnabled) {
                _state.update { it.copy(cameraFacing = s.cameraFacing) }
            }
        } finally {
            switchingCamera = false
        }
    }

    /**
     * Camera on/off. On a video call this just toggles the camera; on a voice call turning it on starts the
     * consented escalation of Phase 150 ([requestVideoUpgrade]).
     */
    fun setVideoEnabled(enabled: Boolean) = launch {
        val s = session ?: return@launch
        val current = state.value
        when {
            current.screenSharing -> return@launch
            enabled && !current.videoCall -> requestVideoUpgradeNow(s)
            current.videoCall -> {
                enableCamera(s, enabled)
                if (!enabled && !current.remoteVideoActive) downgradeToVoiceNow(s)
            }
        }
    }

    fun setAudioOnlySaver(enabled: Boolean) = launch {
        _state.update { it.copy(audioOnlySaver = enabled) }
        refreshVideo()
        monitor?.setUserSaver(enabled)
    }

    /** GSM call-waiting hold from Telecom: silence both directions until resumed. */
    fun setHeld(held: Boolean) = launch {
        val s = session ?: return@launch
        s.setMicrophoneEnabled(!held && !state.value.micMuted)
        s.sendData(CallControlMessage.Held(held).encode())
        _state.update { it.copy(phase = if (held) CallPhase.ON_HOLD else CallPhase.CONNECTED) }
        refreshVideo()
    }

    // ---------------------------------------------------------------------------------------------- Phase 155

    /**
     * Presents the screen instead of the camera. On a voice call this also offers video to the peer (who sees the
     * usual consent prompt). Call through [CallManager.startScreenShare], which first moves the foreground service to
     * the mediaProjection type.
     */
    fun startScreenShare(request: ScreenShareRequest) = launch {
        val s = session ?: return@launch
        val phase = state.value.phase
        if (phase != CallPhase.CONNECTED && phase != CallPhase.RECONNECTING) return@launch
        if (!profile.allowsVideo || state.value.screenSharing || state.value.audioOnlySaver) return@launch
        val generation = ++projectionGeneration
        val started = s.startScreenShare(request) {
            scope.launch { if (projectionGeneration == generation) stopScreenShareNow() }
        }
        if (!started) return@launch
        _state.update { it.copy(screenSharing = true, localVideoEnabled = false) }
        refreshVideo()
        s.sendData(CallControlMessage.Presenting(true).encode())
        s.sendData(CallControlMessage.CameraOn(true).encode())
        if (!state.value.videoCall && !state.value.outgoingVideoRequestPending) {
            _state.update { it.copy(outgoingVideoRequestPending = true, videoRequestDeclined = false) }
            renegotiate(s, withVideo = true)
        }
    }

    fun stopScreenShare() = launch { stopScreenShareNow() }

    private fun stopScreenShareNow() {
        if (!state.value.screenSharing) return
        projectionGeneration++
        session?.stopScreenShare()
        session?.sendData(CallControlMessage.Presenting(false).encode())
        session?.sendData(CallControlMessage.CameraOn(false).encode())
        _state.update { it.copy(screenSharing = false) }
        refreshVideo()
    }

    // ---------------------------------------------------------------------------------------------- Phase 150

    /** Accepts the peer's request to turn on video (consent prompt → "Accept"). */
    fun acceptVideoUpgrade() = launch {
        val s = session ?: return@launch
        val offer = pendingRemoteOffer ?: return@launch
        if (state.value.incomingVideoRequest == null) return@launch
        pendingRemoteOffer = null
        s.setRemoteOffer(offer)
        // Watching a presentation does not imply sharing the viewer's camera.
        val sendCamera = state.value.incomingVideoRequest?.presenting == false && !state.value.remotePresenting && enableCamera(s, true)
        val sdp = s.createAnswer(withVideo = sendCamera)
        send { setAnswer(CallSignal.SdpAnswer.newBuilder().setSdp(sdp)) }
        _state.update { it.copy(incomingVideoRequest = null, videoCall = true, remoteVideoActive = true) }
    }

    /** Declines the escalation ("Audio Only"): answers without sending our video; the peer may still show theirs. */
    fun declineVideoUpgrade() = launch {
        val s = session ?: return@launch
        val offer = pendingRemoteOffer ?: return@launch
        if (state.value.incomingVideoRequest == null) return@launch
        pendingRemoteOffer = null
        s.setRemoteOffer(offer)
        val sdp = s.createAnswer(withVideo = false)
        send { setAnswer(CallSignal.SdpAnswer.newBuilder().setSdp(sdp)) }
        _state.update { it.copy(incomingVideoRequest = null) }
    }

    fun requestVideoUpgrade() = launch { session?.let { requestVideoUpgradeNow(it) } }

    fun downgradeToVoice() = launch { session?.let { downgradeToVoiceNow(it) } }

    private suspend fun requestVideoUpgradeNow(s: PeerSession) {
        if (!profile.allowsVideo || state.value.outgoingVideoRequestPending || state.value.screenSharing) return
        if (!enableCamera(s, true)) return
        _state.update { it.copy(outgoingVideoRequestPending = true, videoRequestDeclined = false) }
        renegotiate(s, withVideo = true)
    }

    private suspend fun downgradeToVoiceNow(s: PeerSession) {
        stopScreenShareNow()
        enableCamera(s, false)
        _state.update { it.copy(videoCall = false, localVideoEnabled = false, remoteVideoActive = false) }
        renegotiate(s, withVideo = false)
    }

    private suspend fun renegotiate(s: PeerSession, withVideo: Boolean) {
        makingOffer = true
        val sdp = try {
            s.createOffer(withVideo = withVideo)
        } finally {
            makingOffer = false
        }
        // RFC 4796. The separate data channel can arrive after the offer, especially on a weak link.
        val offer = if (state.value.screenSharing) sdp.withSlidesContent() else sdp
        send { setOffer(CallSignal.SdpOffer.newBuilder().setSdp(offer).setVideo(withVideo)) }
    }

    // ---------------------------------------------------------------------------------------------- signals

    fun onSignal(signal: CallSignal) = launch {
        when (signal.payloadCase) {
            CallSignal.PayloadCase.OFFER -> onRemoteOffer(signal)
            CallSignal.PayloadCase.ANSWER -> onRemoteAnswer(signal)
            CallSignal.PayloadCase.ICE -> signal.ice.candidatesList.forEach {
                addCandidate(IceCandidateSpec(it.candidate, it.sdpMid.ifEmpty { null }, it.sdpMlineIndex))
            }
            CallSignal.PayloadCase.ICE_RESTART -> onRemoteIceRestart(signal.iceRestart.sdp)
            CallSignal.PayloadCase.HANGUP -> onRemoteHangup(signal.hangup.reason)
            CallSignal.PayloadCase.RINGING -> if (state.value.phase == CallPhase.CALLING) {
                remoteDevice = signal.fromDevice
                _state.update { it.copy(phase = CallPhase.RINGING_REMOTE) }
            }
            else -> Unit
        }
    }

    private suspend fun onRemoteOffer(signal: CallSignal) {
        val s = session
        if (s == null) {
            // Duplicate initial offer while ringing: keep the latest.
            if (state.value.phase == CallPhase.RINGING_LOCAL) pendingRemoteOffer = signal.offer.sdp
            return
        }
        // Perfect negotiation: the impolite caller ignores a colliding offer; the polite callee rolls back.
        if (makingOffer && direction == CallDirectionKind.OUTGOING) return
        val wantsVideo = signal.offer.video
        val current = state.value
        if (wantsVideo && !current.videoCall) {
            // Phase 150: escalation needs explicit consent before we answer.
            pendingRemoteOffer = signal.offer.sdp
            val slides = signal.offer.sdp.lineSequence().any { it == SLIDES }
            _state.update {
                it.copy(
                    incomingVideoRequest = VideoUpgradeRequest(peer.displayName, presenting = slides || it.remotePresenting),
                    remotePresenting = slides || it.remotePresenting,
                )
            }
            return
        }
        s.setRemoteOffer(signal.offer.sdp)
        if (!wantsVideo && current.videoCall) {
            stopScreenShareNow()
            enableCamera(s, false)
            _state.update { it.copy(videoCall = false, localVideoEnabled = false, remoteVideoActive = false) }
        }
        val sdp = s.createAnswer(withVideo = sendingVisuals)
        send { setAnswer(CallSignal.SdpAnswer.newBuilder().setSdp(sdp)) }
    }

    private suspend fun onRemoteAnswer(signal: CallSignal) {
        val s = session ?: return
        val current = state.value
        val firstAnswer = current.phase == CallPhase.CALLING || current.phase == CallPhase.RINGING_REMOTE
        if (firstAnswer) {
            remoteDevice = signal.fromDevice
            val id = participantId(peer.userId, remoteDevice)
            answeredBy = id
            keyRing.current(id)?.let { if (id != receiverId) keyRing.installRemote(receiverId, it.keyIndex, it.material) }
        }
        s.setRemoteAnswer(signal.answer.sdp)
        when {
            current.phase == CallPhase.CALLING || current.phase == CallPhase.RINGING_REMOTE -> {
                timeoutJob?.cancel()
                _state.update { it.copy(phase = CallPhase.CONNECTING) }
                deps.audioRouting.activate()
                // The callee is now collecting keys. Earlier envelopes can arrive before the phone rings.
                distributeKey()
            }
            current.outgoingVideoRequestPending -> {
                val accepted = s.remoteOffersVideo(signal.answer.sdp)
                _state.update {
                    it.copy(
                        outgoingVideoRequestPending = false,
                        videoCall = true,
                        remoteVideoActive = accepted,
                        videoRequestDeclined = !accepted,
                    )
                }
            }
        }
    }

    private suspend fun onRemoteIceRestart(sdp: String) {
        val s = session ?: return
        s.setRemoteOffer(sdp)
        val answer = s.createAnswer(withVideo = sendingVisuals)
        send { setAnswer(CallSignal.SdpAnswer.newBuilder().setSdp(answer)) }
    }

    private fun onRemoteHangup(reason: CallSignal.HangupDetail.Reason) {
        val phase = state.value.phase
        val endReason = when (reason) {
            CallSignal.HangupDetail.Reason.BUSY -> CallEndReason.BUSY
            CallSignal.HangupDetail.Reason.DECLINED -> CallEndReason.DECLINED
            CallSignal.HangupDetail.Reason.TIMEOUT ->
                if (phase == CallPhase.RINGING_LOCAL) CallEndReason.MISSED else CallEndReason.NO_ANSWER
            CallSignal.HangupDetail.Reason.FAILED -> CallEndReason.FAILED
            CallSignal.HangupDetail.Reason.ANSWERED_ELSEWHERE -> {
                // Only devices that are still ringing stop; the device that answered keeps its call.
                if (phase != CallPhase.RINGING_LOCAL) return
                CallEndReason.ANSWERED_ELSEWHERE
            }
            else -> if (phase == CallPhase.RINGING_LOCAL) CallEndReason.MISSED else CallEndReason.HANGUP_REMOTE
        }
        end(endReason)
    }

    private fun addCandidate(candidate: IceCandidateSpec) {
        val s = session
        if (s == null) pendingCandidates += candidate else s.addRemoteCandidate(candidate)
    }

    // ---------------------------------------------------------------------------------------------- media

    private suspend fun openSession(): PeerSession {
        session?.let { return it }
        val servers = deps.iceServers(callId)
        if (direction == CallDirectionKind.INCOMING) answeredBy = participantId(peer.userId, remoteDevice)
        val s = deps.peerSessionFactory.create(
            PeerSessionConfig(
                iceServers = servers,
                profile = profile,
                polite = direction == CallDirectionKind.INCOMING,
                localParticipantId = localParticipantId,
                remoteParticipantId = receiverId,
                keyRing = keyRing,
                relayOnly = deps.relayOnly(),
            ),
        )
        session = s
        pendingCandidates.forEach(s::addRemoteCandidate)
        pendingCandidates.clear()
        s.applyAudio(OpusProfiles.forProfile(profile), profile)
        wireSession(s)
        if (direction == CallDirectionKind.INCOMING) distributeKey() else keyRing.rotateLocal()
        return s
    }

    private fun wireSession(s: PeerSession) {
        val window = if (profile == CallNetworkProfile.SURVIVAL_2G) {
            TrickleIceBatcher.WINDOW_2G_MS
        } else {
            TrickleIceBatcher.WINDOW_DEFAULT_MS
        }
        val trickle = TrickleIceBatcher(scope, window) { batch -> sendCandidates(batch) }
        batcher = trickle
        val restart = IceRestartController(scope, nowMillis = { deps.clock.monotonicMillis() }, restartIce = { restartIce() })
        iceRestart = restart
        restart.observe(deps.network.handovers)
        scope.launch {
            restart.lastBlip.collect { blip -> if (blip != null) _state.update { it.copy(lastHandoverBlipMs = blip.blipMs) } }
        }
        scope.launch { s.events.collect { onPeerEvent(it, trickle, restart) } }
        scope.launch { s.videoTracks.collect { tracks -> _videoTracks.value = tracks } }
        val degradationMonitor = DegradationMonitor(source = { s.stats() }, clock = deps.clock)
        monitor = degradationMonitor
        degradationMonitor.setProfile(profile)
        degradationMonitor.start(scope)
        scope.launch { degradationMonitor.state.collect(::onDegradation) }
        scope.launch {
            degradationMonitor.metrics.collect { metrics ->
                val sample = degradationMonitor.latestSample.value
                if (metrics != null && sample != null) onMetrics(sample, metrics)
            }
        }
        scope.launch {
            deps.network.profile.collect { newProfile ->
                if (newProfile == profile) return@collect
                profile = newProfile
                s.applyNetworkProfile(newProfile)
                degradationMonitor.setProfile(newProfile)
            }
        }
        scope.launch { deps.audioRouting.state.collect(::onAudioRoutes) }
        scope.launch(start = kotlinx.coroutines.CoroutineStart.UNDISPATCHED) {
            deps.keyDistributor.incoming.collect { incoming ->
                if (!incoming.envelope.callId.contentEquals(callId)) return@collect
                val sender = incoming.fromParticipant
                if (sender.substringBefore(':') != peer.userId.toHex() || sender == localParticipantId) return@collect
                val device = sender.substringAfter(':', "").toIntOrNull() ?: return@collect
                if (device <= 0 || (answeredBy != null && sender != answeredBy)) return@collect
                // Keys can race the SDP answer. Only bind the authenticated answering device to the receiver.
                val target = if (answeredBy == sender) receiverId else sender
                keyRing.installRemote(target, incoming.envelope.keyIndex, incoming.envelope.material)
            }
        }
    }

    private fun onPeerEvent(event: PeerEvent, trickle: TrickleIceBatcher, restart: IceRestartController) {
        when (event) {
            is PeerEvent.LocalCandidate -> trickle.add(event.candidate)
            is PeerEvent.IceState -> {
                restart.onIceState(event.state)
                onIceState(event.state)
            }
            is PeerEvent.DataReceived -> when (val msg = CallControlMessage.decode(event.bytes)) {
                is CallControlMessage.Muted -> _state.update { it.copy(remoteMuted = msg.muted) }
                is CallControlMessage.CameraOn -> _state.update { it.copy(remoteVideoActive = msg.on && it.videoCall) }
                is CallControlMessage.Presenting -> _state.update {
                    val request = it.incomingVideoRequest
                    it.copy(
                        remotePresenting = msg.active,
                        incomingVideoRequest = if (msg.active) request?.copy(presenting = true) else request,
                    )
                }
                is CallControlMessage.Held -> Unit
                null -> _appData.tryEmit(event.bytes)
            }
            PeerEvent.DataChannelOpen -> {
                session?.sendData(CallControlMessage.Muted(state.value.micMuted).encode())
                session?.sendData(CallControlMessage.Presenting(state.value.screenSharing).encode())
                session?.sendData(CallControlMessage.CameraOn(sendingVisuals).encode())
            }
        }
    }

    private fun onIceState(ice: IceLinkState) {
        val phase = state.value.phase
        if (phase == CallPhase.ENDED) return
        when (ice) {
            IceLinkState.CONNECTED -> {
                reconnectJob?.cancel()
                if (phase == CallPhase.CONNECTING || phase == CallPhase.RECONNECTING) {
                    _state.update {
                        it.copy(
                            phase = CallPhase.CONNECTED,
                            connectedAtMillis = it.connectedAtMillis ?: deps.clock.nowMillis(),
                            remoteVideoActive = if (it.connectedAtMillis == null) it.videoCall else it.remoteVideoActive,
                        )
                    }
                }
            }
            IceLinkState.DISCONNECTED, IceLinkState.FAILED -> onIceLost(phase)
            else -> Unit
        }
    }

    private fun onIceLost(phase: CallPhase) {
        if (phase != CallPhase.CONNECTED && phase != CallPhase.CONNECTING) return
        if (phase == CallPhase.CONNECTED) _state.update { it.copy(phase = CallPhase.RECONNECTING) }
        if (reconnectJob?.isActive == true) return
        reconnectJob = scope.launch {
            delay(deps.timeouts.reconnectMs)
            sendHangup(CallSignal.HangupDetail.Reason.FAILED)
            end(CallEndReason.FAILED)
        }
    }

    private fun onDegradation(degraded: DegradationState) {
        degradation = degraded
        val s = session ?: return
        refreshVideo()
        s.applyAudio(OpusProfiles.forProfile(profile, degraded = degraded.protectAudio), profile)
        _state.update {
            it.copy(networkPill = if (it.videoCall) degraded.pill else null, videoPausedByNetwork = it.videoCall && !degraded.videoAllowed)
        }
    }

    private fun onMetrics(sample: CallStatsSample, metrics: LinkMetrics) {
        session?.updateUplink(metrics.effectiveUplinkBps, metrics.audioSendBps)
        val telemetry = SignalQuality.telemetry(sample, metrics)
        qualityAccumulator.add(sample, metrics)
        _state.update { it.copy(telemetry = telemetry) }
    }

    private fun onAudioRoutes(routes: com.aether.core.webrtc.audio.AudioRouteState) {
        val before = state.value
        _state.update {
            it.copy(audioRoute = routes.selected, availableAudioRoutes = routes.available, audioRouteName = routes.selectedName)
        }
        if (before.availableAudioRoutes.isEmpty() && routes.available.isNotEmpty()) {
            deps.audioRouting.preferredRoute(before.videoCall, routes.available)?.let(deps.audioRouting::select)
        }
    }

    private suspend fun enableCamera(s: PeerSession, enabled: Boolean): Boolean {
        val ok = s.setCameraEnabled(enabled && profile.allowsVideo)
        val on = enabled && profile.allowsVideo && ok
        _state.update { it.copy(localVideoEnabled = on, cameraFacing = s.cameraFacing) }
        refreshVideo()
        s.sendData(CallControlMessage.CameraOn(on).encode())
        return on
    }

    private suspend fun restartIce() {
        val s = session ?: return
        if (state.value.phase == CallPhase.ENDED || makingOffer || profile == CallNetworkProfile.OFFLINE) return
        makingOffer = true
        val sdp = try {
            s.createOffer(withVideo = sendingVisuals, iceRestart = true)
        } finally {
            makingOffer = false
        }
        send { setIceRestart(CallSignal.IceRestartOffer.newBuilder().setSdp(sdp)) }
    }

    private suspend fun distributeKey() {
        val key = keyRing.current(localParticipantId) ?: keyRing.rotateLocal()
        try {
            val recipients = listOf(participantId(peer.userId, remoteDevice))
            deps.keyDistributor.send(callId, recipients, CallKeyEnvelope(callId, key.keyIndex, key.material))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            SafeLogger.e(TAG, e) { "call key distribution failed" }
        }
    }

    // ---------------------------------------------------------------------------------------------- plumbing

    private suspend fun sendCandidates(batch: List<IceCandidateSpec>) {
        val ice = CallSignal.IceCandidates.newBuilder()
        batch.forEach {
            ice.addCandidates(
                CallSignal.IceCandidate.newBuilder()
                    .setCandidate(it.candidate)
                    .setSdpMid(it.sdpMid.orEmpty())
                    .setSdpMlineIndex(it.sdpMLineIndex),
            )
        }
        send { setIce(ice) }
    }

    private suspend fun sendHangup(reason: CallSignal.HangupDetail.Reason) {
        send { setHangup(CallSignal.HangupDetail.newBuilder().setReason(reason)) }
    }

    private suspend fun send(payload: CallSignal.Builder.() -> Unit) {
        val signal = CallSignal.newBuilder()
            .setCallId(ByteString.copyFrom(callId))
            .setFromUser(ByteString.copyFrom(deps.identity.userId))
            .setFromDevice(deps.identity.deviceId)
            .setToUser(ByteString.copyFrom(peer.userId))
            .setToDevice(remoteDevice)
            .apply(payload)
            .build()
        try {
            deps.transport.send(signal)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            SafeLogger.w(TAG, e) { "signal ${signal.payloadCase} not sent" }
        }
    }

    private fun end(reason: CallEndReason) {
        if (state.value.phase == CallPhase.ENDED) return
        timeoutJob?.cancel()
        reconnectJob?.cancel()
        iceRestart?.cancel()
        monitor?.stop()
        session?.close()
        session = null
        keyRing.clear()
        deps.audioRouting.stop()
        _videoTracks.value = CallVideoTracks()
        _state.update { it.copy(phase = CallPhase.ENDED, endReason = reason, incomingVideoRequest = null) }
        SafeLogger.i(TAG) { "call ended: $reason" }
        scope.cancel()
    }

    private fun launch(block: suspend CoroutineScope.() -> Unit): Job = scope.launch(block = block)

    companion object {
        private val OFFER_RETRY_DELAYS = longArrayOf(4_000, 8_000, 12_000)
        private const val CAMERA_SWITCH_TIMEOUT = 8_000L
        private const val SLIDES = "a=content:slides"
        private const val TAG = "CallSession"

        internal fun String.withSlidesContent(): String {
            if (lineSequence().any { it == SLIDES }) return this
            val lines = lines().toMutableList()
            val video = lines.indexOfFirst { it.startsWith("m=video ") }
            if (video < 0) return this
            val next = (video + 1 until lines.size).firstOrNull { lines[it].startsWith("m=") || lines[it].isEmpty() }
            lines.add(next ?: lines.size, SLIDES)
            return lines.joinToString("\r\n")
        }
        private const val APP_DATA_BUFFER = 32

        fun participantId(userId: ByteArray, deviceId: Int): String = "${userId.toHex()}:$deviceId"
    }
}
