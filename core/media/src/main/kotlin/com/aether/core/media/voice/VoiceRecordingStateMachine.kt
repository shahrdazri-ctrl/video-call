package com.aether.core.media.voice

import androidx.compose.runtime.Immutable

/** Gesture/lifecycle phases of a voice-note recording. */
@Immutable
sealed interface VoiceRecordingPhase {
    data object Idle : VoiceRecordingPhase

    /** Finger down on the mic; [lockProgress]/[cancelProgress] in [0, 1] drive the slide hints. */
    data class Holding(val lockProgress: Float = 0f, val cancelProgress: Float = 0f) : VoiceRecordingPhase

    /** Slid up past the lock threshold: hands-free recording. */
    data object Locked : VoiceRecordingPhase

    data object Paused : VoiceRecordingPhase

    /** Stopped while locked: the user can play it back, then send or discard. */
    data object Review : VoiceRecordingPhase
}

sealed interface VoiceRecordingEvent {
    data object Press : VoiceRecordingEvent

    /** Pointer drag relative to the press point, in px (up and start are negative). */
    data class Drag(val dx: Float, val dy: Float) : VoiceRecordingEvent

    data object Release : VoiceRecordingEvent

    data object Pause : VoiceRecordingEvent

    data object Resume : VoiceRecordingEvent

    data object Stop : VoiceRecordingEvent

    data object Send : VoiceRecordingEvent

    data object Cancel : VoiceRecordingEvent
}

/** Side effects the controller must perform for a transition. */
enum class VoiceRecordingEffect { START, LOCKED, PAUSE, RESUME, STOP_FOR_REVIEW, SEND, DISCARD }

/**
 * Pure state machine for hold-to-record with slide-up lock and slide-to-cancel (layout-direction aware: the cancel
 * slide goes toward the start edge). Releasing a hold sends (if long enough); locked recordings stop into Review.
 */
class VoiceRecordingStateMachine(
    private val lockDistancePx: Float,
    private val cancelDistancePx: Float,
    private val minDurationMs: Long = MIN_DURATION_MS,
    private val rtl: Boolean = false,
) {
    var phase: VoiceRecordingPhase = VoiceRecordingPhase.Idle
        private set

    /** Applies [event] at elapsed recording time [elapsedMs]; returns the side effect, if any. */
    fun on(event: VoiceRecordingEvent, elapsedMs: Long = 0): VoiceRecordingEffect? {
        val current = phase
        return when (event) {
            VoiceRecordingEvent.Press -> if (current == VoiceRecordingPhase.Idle) {
                phase = VoiceRecordingPhase.Holding()
                VoiceRecordingEffect.START
            } else {
                null
            }
            is VoiceRecordingEvent.Drag -> if (current is VoiceRecordingPhase.Holding) drag(event) else null
            VoiceRecordingEvent.Release -> if (current is VoiceRecordingPhase.Holding) {
                phase = VoiceRecordingPhase.Idle
                if (elapsedMs >= minDurationMs) VoiceRecordingEffect.SEND else VoiceRecordingEffect.DISCARD
            } else {
                null
            }
            VoiceRecordingEvent.Pause ->
                transition(current == VoiceRecordingPhase.Locked, VoiceRecordingPhase.Paused, VoiceRecordingEffect.PAUSE)
            VoiceRecordingEvent.Resume ->
                transition(current == VoiceRecordingPhase.Paused, VoiceRecordingPhase.Locked, VoiceRecordingEffect.RESUME)
            VoiceRecordingEvent.Stop -> transition(
                current.isHandsFree,
                VoiceRecordingPhase.Review,
                VoiceRecordingEffect.STOP_FOR_REVIEW,
            )
            VoiceRecordingEvent.Send -> transition(
                current.isHandsFree || current == VoiceRecordingPhase.Review,
                VoiceRecordingPhase.Idle,
                VoiceRecordingEffect.SEND,
            )
            VoiceRecordingEvent.Cancel ->
                transition(current != VoiceRecordingPhase.Idle, VoiceRecordingPhase.Idle, VoiceRecordingEffect.DISCARD)
        }
    }

    private fun drag(event: VoiceRecordingEvent.Drag): VoiceRecordingEffect? {
        val up = (-event.dy).coerceAtLeast(0f)
        val towardStart = (if (rtl) event.dx else -event.dx).coerceAtLeast(0f)
        return when {
            up >= lockDistancePx -> {
                phase = VoiceRecordingPhase.Locked
                VoiceRecordingEffect.LOCKED
            }
            towardStart >= cancelDistancePx -> {
                phase = VoiceRecordingPhase.Idle
                VoiceRecordingEffect.DISCARD
            }
            else -> {
                val lock = (up / lockDistancePx).coerceIn(0f, 1f)
                phase = VoiceRecordingPhase.Holding(lock, (towardStart / cancelDistancePx).coerceIn(0f, 1f))
                null
            }
        }
    }

    private val VoiceRecordingPhase.isHandsFree: Boolean
        get() = this == VoiceRecordingPhase.Locked || this == VoiceRecordingPhase.Paused

    private fun transition(allowed: Boolean, to: VoiceRecordingPhase, effect: VoiceRecordingEffect): VoiceRecordingEffect? {
        if (!allowed) return null
        phase = to
        return effect
    }

    companion object {
        const val MIN_DURATION_MS = 500L
    }
}
