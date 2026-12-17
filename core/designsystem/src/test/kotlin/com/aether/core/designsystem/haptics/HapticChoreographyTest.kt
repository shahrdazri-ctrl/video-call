package com.aether.core.designsystem.haptics

import android.view.HapticFeedbackConstants
import kotlinx.collections.immutable.persistentSetOf
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.EnumSource

class HapticChoreographyTest {

    private val allPrimitives = persistentSetOf(1, 2, 3, 4, 5, 6, 7, 8)
    private val flagship = HapticCapabilities(34, hasVibrator = true, hasAmplitudeControl = true, supportedPrimitives = allPrimitives)
    private val api29 = HapticCapabilities(29, hasVibrator = true, hasAmplitudeControl = true)
    private val api26NoAmplitude = HapticCapabilities(26, hasVibrator = true, hasAmplitudeControl = false)
    private val noVibrator = HapticCapabilities(34, hasVibrator = false, hasAmplitudeControl = false)

    @ParameterizedTest
    @EnumSource(HapticEvent::class, names = ["CallIncoming"], mode = EnumSource.Mode.EXCLUDE)
    fun `flagship devices get compositions`(event: HapticEvent) {
        assertTrue(HapticChoreography.plan(event, flagship) is HapticPattern.Composition)
    }

    @Test
    fun `voice lock is a crisp double click`() {
        val pattern = HapticChoreography.plan(HapticEvent.VoiceLock, flagship) as HapticPattern.Composition
        assertEquals(listOf(1, 1), pattern.primitives.map { it.id })
        assertTrue(pattern.primitives[1].delayMillis > 0)
    }

    @Test
    fun `message sent falls back to low tick when thud unsupported`() {
        val caps = flagship.copy(supportedPrimitives = persistentSetOf(1, 4, 5, 6, 7, 8))
        val pattern = HapticChoreography.plan(HapticEvent.MessageSent, caps) as HapticPattern.Composition
        assertEquals(8, pattern.primitives.single().id)
    }

    @Test
    fun `unsupported primitives fall back to predefined effects`() {
        val caps = flagship.copy(supportedPrimitives = persistentSetOf())
        val pattern = HapticChoreography.plan(HapticEvent.SwipeReplyThreshold, caps)
        assertEquals(HapticPattern.Predefined(2), pattern)
        assertEquals(HapticPattern.Predefined(1), HapticChoreography.plan(HapticEvent.VoiceLock, api29))
    }

    @ParameterizedTest
    @EnumSource(HapticEvent::class)
    fun `API 26 without amplitude control uses timing-only waveforms`(event: HapticEvent) {
        val pattern = HapticChoreography.plan(event, api26NoAmplitude) as HapticPattern.Waveform
        assertNull(pattern.amplitudes)
        assertTrue(pattern.timings.isNotEmpty())
    }

    @Test
    fun `call heartbeat loops with lub-dub amplitudes on every API level`() {
        listOf(flagship, api29).forEach { caps ->
            val pattern = HapticChoreography.plan(HapticEvent.CallIncoming, caps) as HapticPattern.Waveform
            assertEquals(0, pattern.repeatIndex)
            val amplitudes = requireNotNull(pattern.amplitudes)
            assertEquals(pattern.timings.size, amplitudes.size)
            assertTrue(amplitudes[1] > amplitudes[3], "first beat is stronger than the echo")
        }
    }

    @Test
    fun `devices without a vibrator use view feedback constants`() {
        assertEquals(
            HapticPattern.ViewConstant(HapticFeedbackConstants.REJECT),
            HapticChoreography.plan(HapticEvent.ErrorShake, noVibrator),
        )
        assertEquals(
            HapticPattern.ViewConstant(HapticFeedbackConstants.LONG_PRESS),
            HapticChoreography.plan(HapticEvent.ErrorShake, noVibrator.copy(sdkInt = 28)),
        )
    }
}
