package com.aether.core.webrtc.group

import android.content.Context
import com.aether.core.common.dispatchers.AetherDispatchers
import com.aether.core.common.log.SafeLogger
import com.aether.core.common.time.Clock
import com.aether.core.common.toHex
import com.aether.core.webrtc.audio.ns.NoiseSuppressionController
import com.aether.core.webrtc.e2ee.CallKeyDistributor
import com.aether.core.webrtc.engine.CallAudioTaps
import com.aether.core.webrtc.ice.CallPrivacyPolicy
import com.aether.core.webrtc.net.CallNetworkSignals
import com.aether.core.webrtc.session.CallSessionController
import com.aether.core.webrtc.session.LocalCallIdentity
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/** Owns the (single) active group call; `:feature:calls` observes [active] and drives the room through it. */
@Singleton
class GroupCallManager @Inject constructor(
    @ApplicationContext private val context: Context,
    private val tokens: GroupCallTokenProvider,
    private val identity: LocalCallIdentity,
    private val keyDistributor: CallKeyDistributor,
    private val network: CallNetworkSignals,
    private val noiseSuppression: NoiseSuppressionController,
    private val privacy: CallPrivacyPolicy,
    private val dispatchers: AetherDispatchers,
    private val clock: Clock,
    private val audioTaps: CallAudioTaps,
) {
    private val scope = CoroutineScope(SupervisorJob() + dispatchers.default)
    private val _active = MutableStateFlow<LiveKitGroupCall?>(null)
    val active: StateFlow<LiveKitGroupCall?> = _active.asStateFlow()

    fun join(groupId: ByteArray, displayName: String, video: Boolean) = scope.launch {
        if (_active.value?.state?.value?.phase.let { it != null && it != GroupCallPhase.ENDED }) return@launch
        val grant = try {
            tokens.grant(groupId, video)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            SafeLogger.e(TAG, e) { "group call admission failed" }
            return@launch
        }
        val call = LiveKitGroupCall(
            context = context,
            groupIdHex = groupId.toHex(),
            grant = grant,
            localParticipantId = CallSessionController.participantId(identity.userId, identity.deviceId),
            localName = displayName,
            keyDistributor = keyDistributor,
            network = network,
            noiseSuppression = noiseSuppression,
            relayOnly = privacy.relayOnly(),
            clock = clock,
            audioTaps = audioTaps,
            dispatcher = dispatchers.default.limitedParallelism(1),
        )
        _active.value = call
        call.connect(video)
    }

    fun leave() {
        _active.value?.leave()
        _active.value = null
    }

    private companion object {
        const val TAG = "GroupCallManager"
    }
}
