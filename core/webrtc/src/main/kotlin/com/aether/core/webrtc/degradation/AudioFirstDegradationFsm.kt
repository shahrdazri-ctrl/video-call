package com.aether.core.webrtc.degradation

import com.aether.core.webrtc.net.CallNetworkProfile
import com.aether.core.webrtc.stats.LinkMetrics

/** Why video is currently paused. */
enum class AudioOnlyReason {
    /** Measured uplink stayed below the low watermark (Phase 144). */
    WEAK_SIGNAL,

    /** The network profile forbids video (2G / offline, §4). */
    NETWORK_PROFILE,

    /** The user tapped "Audio-Only Saver". */
    USER_SAVER,
}

enum class DegradationPhase {
    /** Video may flow. */
    VIDEO,

    /** Link is below the low watermark; still sending video until the hold time elapses. */
    DEGRADING,

    /** Video paused, 6 kbps Opus protected. */
    AUDIO_FIRST,

    /** Link is above the high watermark; still audio-only until the hold time elapses. */
    RECOVERING,
}

/**
 * Output of the FSM, observed by the call session controller and the UI pill.
 *
 * @property videoAllowed whether local video may be sent (UI shows the camera as paused otherwise).
 * @property protectAudio whether Opus must be pinned to the 6 kbps survival floor.
 * @property pill calm status text for the UI ("اینترنت ضعیف · اولویت با صداست"), `null` when nothing to show.
 */
data class DegradationState(
    val phase: DegradationPhase,
    val reason: AudioOnlyReason?,
    val effectiveUplinkBps: Long?,
    val sinceMs: Long,
) {
    val videoAllowed: Boolean get() = phase == DegradationPhase.VIDEO || phase == DegradationPhase.DEGRADING
    val protectAudio: Boolean get() = !videoAllowed && reason != AudioOnlyReason.USER_SAVER
    val pill: String?
        get() = when {
            videoAllowed -> null
            reason == AudioOnlyReason.WEAK_SIGNAL -> PILL_WEAK_SIGNAL
            reason == AudioOnlyReason.NETWORK_PROFILE -> PILL_NETWORK
            else -> PILL_SAVER
        }

    companion object {
        const val PILL_WEAK_SIGNAL = "اینترنت ضعیف · اولویت با صداست"
        const val PILL_NETWORK = "شبکهٔ نسل دوم · فقط صدا"
        const val PILL_SAVER = "فقط صدا برای کاهش مصرف"
    }
}

data class DegradationThresholds(
    val lowWatermarkBps: Long = 80_000,
    val lowHoldMs: Long = 3_000,
    val highWatermarkBps: Long = 150_000,
    val highHoldMs: Long = 5_000,
) {
    init {
        require(highWatermarkBps > lowWatermarkBps) { "hysteresis requires high > low watermark" }
    }
}

/**
 * Deterministic Audio-First Graceful Degradation state machine (Phase 144). Fed one [LinkMetrics] per stats poll
 * (every 1 000 ms); time comes exclusively from the metrics' timestamps, so traces replay identically in tests.
 *
 * - VIDEO → DEGRADING when the effective uplink (bandwidth estimate × (1 − loss)) drops below 80 kbps;
 * - DEGRADING → AUDIO_FIRST once it stayed below for 3 s (any good sample returns to VIDEO);
 * - AUDIO_FIRST → RECOVERING when it rises above 150 kbps; RECOVERING → VIDEO after 5 s above (any dip resets);
 * - profile 2G/offline and the user's saver force AUDIO_FIRST immediately and take precedence over measurements.
 */
class AudioFirstDegradationFsm(
    private val thresholds: DegradationThresholds = DegradationThresholds(),
    startMs: Long = 0,
) {
    var state: DegradationState = DegradationState(DegradationPhase.VIDEO, null, null, startMs)
        private set

    private var profile: CallNetworkProfile = CallNetworkProfile.STANDARD_4G
    private var userSaver: Boolean = false

    /** Weak-signal tracking runs underneath forced modes so lifting them lands in the right phase. */
    private var weakPhase: DegradationPhase = DegradationPhase.VIDEO
    private var weakSince: Long = startMs
    private var lastBps: Long? = null

    fun onProfile(profile: CallNetworkProfile, nowMs: Long): DegradationState {
        this.profile = profile
        return publish(nowMs)
    }

    fun onUserSaver(enabled: Boolean, nowMs: Long): DegradationState {
        userSaver = enabled
        return publish(nowMs)
    }

    fun onMetrics(metrics: LinkMetrics): DegradationState {
        val now = metrics.timestampMs
        val bps = metrics.effectiveUplinkBps
        lastBps = bps
        if (bps != null) step(bps, now)
        return publish(now)
    }

    private fun step(bps: Long, now: Long) {
        val low = bps < thresholds.lowWatermarkBps
        val high = bps > thresholds.highWatermarkBps
        when (weakPhase) {
            DegradationPhase.VIDEO -> if (low) move(DegradationPhase.DEGRADING, now)
            DegradationPhase.DEGRADING -> when {
                !low -> move(DegradationPhase.VIDEO, now)
                now - weakSince >= thresholds.lowHoldMs -> move(DegradationPhase.AUDIO_FIRST, now)
            }
            DegradationPhase.AUDIO_FIRST -> if (high) move(DegradationPhase.RECOVERING, now)
            DegradationPhase.RECOVERING -> when {
                !high -> move(DegradationPhase.AUDIO_FIRST, now)
                now - weakSince >= thresholds.highHoldMs -> move(DegradationPhase.VIDEO, now)
            }
        }
    }

    private fun move(phase: DegradationPhase, now: Long) {
        weakPhase = phase
        weakSince = now
    }

    private fun publish(now: Long): DegradationState {
        val (phase, reason) = when {
            !profile.allowsVideo -> DegradationPhase.AUDIO_FIRST to AudioOnlyReason.NETWORK_PROFILE
            userSaver -> DegradationPhase.AUDIO_FIRST to AudioOnlyReason.USER_SAVER
            weakPhase == DegradationPhase.AUDIO_FIRST || weakPhase == DegradationPhase.RECOVERING ->
                weakPhase to AudioOnlyReason.WEAK_SIGNAL
            else -> weakPhase to null
        }
        val since = if (phase == state.phase && reason == state.reason) state.sinceMs else now
        state = DegradationState(phase, reason, lastBps, since)
        return state
    }
}
