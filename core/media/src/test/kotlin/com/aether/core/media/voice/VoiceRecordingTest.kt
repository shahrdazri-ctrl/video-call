package com.aether.core.media.voice

import android.media.MediaRecorder
import com.aether.core.media.network.MediaNetworkProfile
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class VoiceRecordingTest {
    @Test
    fun `opus bitrate is 8 kbps on 2G and 24 kbps on Wi-Fi within bounds`() {
        assertEquals(8_000, VoiceBitratePolicy.opusBitrate(MediaNetworkProfile.SURVIVAL_2G))
        assertEquals(24_000, VoiceBitratePolicy.opusBitrate(MediaNetworkProfile.UNLIMITED_WIFI))
        MediaNetworkProfile.entries.forEach {
            assertTrue(VoiceBitratePolicy.opusBitrate(it) in VoiceBitratePolicy.OPUS_MIN_BPS..VoiceBitratePolicy.OPUS_MAX_BPS)
        }
        val twoG = VoiceBitratePolicy.config(MediaNetworkProfile.SURVIVAL_2G, sdkInt = 29)
        assertEquals(VoiceCodec.OPUS_OGG, twoG.codec)
        assertEquals(16_000, twoG.sampleRate)
        assertEquals(1_000, twoG.bytesPerSecond) // ≈ 60 KB per minute
        assertEquals(11, twoG.outputFormat)
        assertEquals(7, twoG.audioEncoder)
    }

    @Test
    fun `pre-Q devices fall back to HE-AAC with a sane floor`() {
        val cfg = VoiceBitratePolicy.config(MediaNetworkProfile.SURVIVAL_2G, sdkInt = 28)
        assertEquals(VoiceCodec.HE_AAC_MP4, cfg.codec)
        assertEquals(MediaRecorder.AudioEncoder.HE_AAC, cfg.audioEncoder)
        assertEquals(16_000, cfg.bitrate)
        assertEquals(32_000, VoiceBitratePolicy.config(MediaNetworkProfile.UNLIMITED_WIFI, sdkInt = 26).bitrate)
    }

    @Test
    fun `hold, slide up locks, pause resume, stop into review then send`() {
        val m = VoiceRecordingStateMachine(lockDistancePx = 100f, cancelDistancePx = 150f)
        assertEquals(VoiceRecordingEffect.START, m.on(VoiceRecordingEvent.Press))
        assertNull(m.on(VoiceRecordingEvent.Drag(0f, -50f)))
        assertEquals(0.5f, (m.phase as VoiceRecordingPhase.Holding).lockProgress)
        assertEquals(VoiceRecordingEffect.LOCKED, m.on(VoiceRecordingEvent.Drag(0f, -120f)))
        assertNull(m.on(VoiceRecordingEvent.Release), "releasing after lock keeps recording")
        assertEquals(VoiceRecordingEffect.PAUSE, m.on(VoiceRecordingEvent.Pause))
        assertEquals(VoiceRecordingEffect.RESUME, m.on(VoiceRecordingEvent.Resume))
        assertEquals(VoiceRecordingEffect.STOP_FOR_REVIEW, m.on(VoiceRecordingEvent.Stop))
        assertEquals(VoiceRecordingPhase.Review, m.phase)
        assertEquals(VoiceRecordingEffect.SEND, m.on(VoiceRecordingEvent.Send))
        assertEquals(VoiceRecordingPhase.Idle, m.phase)
    }

    @Test
    fun `release sends unless too short, slide to cancel discards (RTL aware)`() {
        val m = VoiceRecordingStateMachine(100f, 150f)
        m.on(VoiceRecordingEvent.Press)
        assertEquals(VoiceRecordingEffect.SEND, m.on(VoiceRecordingEvent.Release, elapsedMs = 2_000))
        m.on(VoiceRecordingEvent.Press)
        assertEquals(VoiceRecordingEffect.DISCARD, m.on(VoiceRecordingEvent.Release, elapsedMs = 200))
        m.on(VoiceRecordingEvent.Press)
        assertEquals(VoiceRecordingEffect.DISCARD, m.on(VoiceRecordingEvent.Drag(-160f, 0f)))
        val rtl = VoiceRecordingStateMachine(100f, 150f, rtl = true)
        rtl.on(VoiceRecordingEvent.Press)
        assertNull(rtl.on(VoiceRecordingEvent.Drag(-160f, 0f)))
        assertEquals(VoiceRecordingEffect.DISCARD, rtl.on(VoiceRecordingEvent.Drag(160f, 0f)))
    }

    @Test
    fun `waveform buckets keep peaks and normalize on a dB scale`() {
        assertEquals(0f, WaveformBuilder.normalize(0))
        assertEquals(1f, WaveformBuilder.normalize(32767), 1e-4f)
        assertTrue(WaveformBuilder.normalize(1000) in 0.3f..0.5f)
        val samples = List(640) { if (it == 333) 1f else 0.1f }
        val buckets = WaveformBuilder.buckets(samples)
        assertEquals(64, buckets.size)
        assertEquals(255, buckets[33].toInt() and 0xFF)
        assertEquals(26, buckets[0].toInt() and 0xFF)
        assertEquals(64, WaveformBuilder.buckets(listOf(0.5f, 0.6f)).size)
    }
}
