package com.aether.core.designsystem.haptics

import android.os.Build
import android.view.HapticFeedbackConstants
import androidx.compose.runtime.Immutable
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.ImmutableSet
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.persistentSetOf

/** Semantic interaction moments that carry a haptic signature (master prompt §3 "Haptic Choreography"). */
enum class HapticEvent {
    /** Soft tick when a swipe-to-reply drag crosses its commit threshold. */
    SwipeReplyThreshold,

    /** Crisp double-click when a voice note recording locks hands-free. */
    VoiceLock,

    /** Subtle thud when a message leaves the composer. */
    MessageSent,

    /** Gentle pulse when a reaction lands. */
    ReactionPop,

    /** Rhythmic, looping heartbeat while a call rings. */
    CallIncoming,

    /** Short rejecting rattle for validation errors. */
    ErrorShake,
}

/** What the device's vibrator can do. */
@Immutable
data class HapticCapabilities(
    val sdkInt: Int,
    val hasVibrator: Boolean,
    val hasAmplitudeControl: Boolean,
    val supportedPrimitives: ImmutableSet<Int> = persistentSetOf(),
)

/** A concrete vibration plan, from richest (composition) to the universal view-constant fallback. */
@Immutable
sealed interface HapticPattern {
    /** `VibrationEffect.Composition` primitives (API 30+). */
    data class Composition(val primitives: ImmutableList<Primitive>) : HapticPattern

    /** `VibrationEffect.createPredefined` (API 29+). */
    data class Predefined(val effectId: Int) : HapticPattern

    /**
     * `VibrationEffect.createWaveform` (API 26+). [amplitudes] is `null` when the motor lacks amplitude control.
     * [repeatIndex] = -1 plays once; 0 loops until cancelled.
     */
    data class Waveform(val timings: ImmutableList<Long>, val amplitudes: ImmutableList<Int>?, val repeatIndex: Int = -1) : HapticPattern

    /** `View.performHapticFeedback` constant when no vibrator service is usable. */
    data class ViewConstant(val constant: Int) : HapticPattern

    /** Nothing to play (no vibrator, no view feedback available). */
    data object None : HapticPattern
}

@Immutable
data class Primitive(val id: Int, val scale: Float, val delayMillis: Int = 0)

/**
 * Pure mapping from [HapticEvent] to the richest [HapticPattern] the device supports. Kept free of system services
 * so every API-level fallback path is unit-testable.
 */
object HapticChoreography {
    private const val PRIMITIVE_CLICK = 1
    private const val PRIMITIVE_THUD = 2
    private const val PRIMITIVE_QUICK_RISE = 4
    private const val PRIMITIVE_SLOW_RISE = 5
    private const val PRIMITIVE_QUICK_FALL = 6
    private const val PRIMITIVE_TICK = 7
    private const val PRIMITIVE_LOW_TICK = 8

    private const val EFFECT_CLICK = 0
    private const val EFFECT_DOUBLE_CLICK = 1
    private const val EFFECT_TICK = 2
    private const val EFFECT_HEAVY_CLICK = 5

    private const val API_COMPOSITION = Build.VERSION_CODES.R
    private const val API_PREDEFINED = Build.VERSION_CODES.Q
    private const val API_REJECT_CONSTANT = Build.VERSION_CODES.R

    fun plan(event: HapticEvent, caps: HapticCapabilities): HapticPattern {
        if (!caps.hasVibrator) return viewFallback(event, caps.sdkInt)
        if (event == HapticEvent.CallIncoming) return heartbeat(caps)
        composition(event, caps)?.let { return it }
        predefined(event, caps.sdkInt)?.let { return it }
        return waveform(event, caps)
    }

    private fun composition(event: HapticEvent, caps: HapticCapabilities): HapticPattern? {
        if (caps.sdkInt < API_COMPOSITION) return null
        val primitives = when (event) {
            HapticEvent.SwipeReplyThreshold -> persistentListOf(Primitive(PRIMITIVE_TICK, 0.55f))
            HapticEvent.VoiceLock -> persistentListOf(Primitive(PRIMITIVE_CLICK, 0.9f), Primitive(PRIMITIVE_CLICK, 0.9f, 70))
            HapticEvent.MessageSent -> if (PRIMITIVE_THUD in caps.supportedPrimitives) {
                persistentListOf(Primitive(PRIMITIVE_THUD, 0.45f))
            } else {
                persistentListOf(Primitive(PRIMITIVE_LOW_TICK, 0.8f))
            }
            HapticEvent.ReactionPop -> persistentListOf(Primitive(PRIMITIVE_SLOW_RISE, 0.35f), Primitive(PRIMITIVE_QUICK_FALL, 0.3f))
            HapticEvent.ErrorShake -> persistentListOf(
                Primitive(PRIMITIVE_QUICK_RISE, 0.7f),
                Primitive(PRIMITIVE_CLICK, 0.8f, 40),
                Primitive(PRIMITIVE_CLICK, 0.6f, 40),
                Primitive(PRIMITIVE_CLICK, 0.8f, 40),
            )
            HapticEvent.CallIncoming -> return null
        }
        return if (primitives.all { it.id in caps.supportedPrimitives }) HapticPattern.Composition(primitives) else null
    }

    private fun predefined(event: HapticEvent, sdkInt: Int): HapticPattern? {
        if (sdkInt < API_PREDEFINED) return null
        val effect = when (event) {
            HapticEvent.SwipeReplyThreshold -> EFFECT_TICK
            HapticEvent.VoiceLock -> EFFECT_DOUBLE_CLICK
            HapticEvent.MessageSent -> EFFECT_CLICK
            HapticEvent.ReactionPop -> EFFECT_TICK
            HapticEvent.ErrorShake -> EFFECT_HEAVY_CLICK
            HapticEvent.CallIncoming -> return null
        }
        return HapticPattern.Predefined(effect)
    }

    private fun waveform(event: HapticEvent, caps: HapticCapabilities): HapticPattern {
        val (timings, amplitudes) = when (event) {
            HapticEvent.SwipeReplyThreshold -> listOf(0L, 12L) to listOf(0, 70)
            HapticEvent.VoiceLock -> listOf(0L, 16L, 60L, 16L) to listOf(0, 200, 0, 200)
            HapticEvent.MessageSent -> listOf(0L, 22L) to listOf(0, 110)
            HapticEvent.ReactionPop -> listOf(0L, 24L, 24L) to listOf(0, 50, 90)
            HapticEvent.ErrorShake -> listOf(0L, 30L, 40L, 30L, 40L, 30L) to listOf(0, 180, 0, 140, 0, 180)
            HapticEvent.CallIncoming -> return heartbeat(caps)
        }
        return HapticPattern.Waveform(
            timings = timings.toImmutable(),
            amplitudes = if (caps.hasAmplitudeControl) amplitudes.toImmutable() else null,
        )
    }

    /** Lub-dub heartbeat: strong beat, softer echo, rest; loops from index 0 until cancelled. */
    private fun heartbeat(caps: HapticCapabilities): HapticPattern = HapticPattern.Waveform(
        timings = persistentListOf(0L, 70L, 110L, 60L, 760L),
        amplitudes = if (caps.hasAmplitudeControl) persistentListOf(0, 255, 0, 150, 0) else null,
        repeatIndex = 0,
    )

    private fun viewFallback(event: HapticEvent, sdkInt: Int): HapticPattern = HapticPattern.ViewConstant(
        when (event) {
            HapticEvent.SwipeReplyThreshold -> HapticFeedbackConstants.CLOCK_TICK
            HapticEvent.VoiceLock -> HapticFeedbackConstants.LONG_PRESS
            HapticEvent.MessageSent -> HapticFeedbackConstants.KEYBOARD_TAP
            HapticEvent.ReactionPop -> HapticFeedbackConstants.CLOCK_TICK
            HapticEvent.CallIncoming -> HapticFeedbackConstants.LONG_PRESS
            HapticEvent.ErrorShake ->
                if (sdkInt >= API_REJECT_CONSTANT) HapticFeedbackConstants.REJECT else HapticFeedbackConstants.LONG_PRESS
        },
    )

    /** Every primitive id the choreography may request; used to probe device support once. */
    val requestedPrimitives: IntArray = intArrayOf(
        PRIMITIVE_CLICK,
        PRIMITIVE_THUD,
        PRIMITIVE_QUICK_RISE,
        PRIMITIVE_SLOW_RISE,
        PRIMITIVE_QUICK_FALL,
        PRIMITIVE_TICK,
        PRIMITIVE_LOW_TICK,
    )

    private fun <T> List<T>.toImmutable(): ImmutableList<T> = persistentListOf<T>().addAll(this)
}
