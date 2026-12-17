package com.aether.core.webrtc.sdp

import com.aether.core.webrtc.net.CallNetworkProfile
import livekit.org.webrtc.Priority
import livekit.org.webrtc.RtpSender

/**
 * `RtpParameters` for the Opus sender. Applied together with the SDP munging: the fmtp line tells the *remote*
 * encoder what we want to receive, the sender encoding caps what *we* send.
 */
data class AudioEncodingPlan(
    val maxBitrateBps: Int,
    val networkPriority: Int,
    val bitratePriority: Double,
    val adaptivePtime: Boolean,
) {
    companion object {
        /** RED doubles each payload in the worst case; budget for one redundant frame on top of Opus. */
        fun of(opus: OpusParameters, profile: CallNetworkProfile, redEnabled: Boolean): AudioEncodingPlan = AudioEncodingPlan(
            maxBitrateBps = if (redEnabled) opus.maxAverageBitrate * 2 else opus.maxAverageBitrate,
            networkPriority = Priority.HIGH,
            // Audio wins bandwidth contention against video (audio-first policy).
            bitratePriority = AUDIO_BITRATE_PRIORITY,
            adaptivePtime = profile == CallNetworkProfile.SURVIVAL_2G || profile == CallNetworkProfile.CONSTRAINED_3G,
        )

        private const val AUDIO_BITRATE_PRIORITY = 4.0
    }
}

/** Writes an [AudioEncodingPlan] into the sender's current parameters. Returns whether libwebrtc accepted them. */
fun RtpSender.applyAudioPlan(plan: AudioEncodingPlan): Boolean {
    val parameters = parameters
    parameters.encodings.forEach { encoding ->
        encoding.maxBitrateBps = plan.maxBitrateBps
        encoding.networkPriority = plan.networkPriority
        encoding.bitratePriority = plan.bitratePriority
        encoding.adaptiveAudioPacketTime = plan.adaptivePtime
        encoding.active = true
    }
    return setParameters(parameters)
}
