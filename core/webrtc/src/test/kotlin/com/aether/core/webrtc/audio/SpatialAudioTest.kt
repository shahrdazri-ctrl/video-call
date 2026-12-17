package com.aether.core.webrtc.audio

import com.aether.core.webrtc.audio.spatial.BinauralPanner
import com.aether.core.webrtc.audio.spatial.SemicirclePlacement
import com.aether.core.webrtc.audio.spatial.SpatialAudioOutput
import com.aether.core.webrtc.audio.spatial.SpatialMixer
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class SpatialAudioTest {
    private val rate = 48_000

    private fun energy(stereo: FloatArray, channel: Int): Double =
        (channel until stereo.size step 2).sumOf { stereo[it].toDouble() * stereo[it] }

    private fun firstPeak(stereo: FloatArray, channel: Int): Int =
        (channel until stereo.size step 2).first { abs(stereo[it]) > 0.05f } / 2

    @Test
    fun `source on the right reaches the right ear first and louder`() {
        val panner = BinauralPanner(rate, azimuthDegrees = 90f)
        assertEquals(31.4f, panner.delaySamples, 1f, "Woodworth ITD at 90 degrees is about 0.65 ms")
        val impulse = FloatArray(256).also { it[10] = 1f }
        val out = FloatArray(512)
        panner.process(impulse, 0, impulse.size, out)
        val itd = firstPeak(out, 0) - firstPeak(out, 1)
        assertTrue(itd in 29..34, "left ear lags by $itd samples")

        val tone = FloatArray(rate / 10) { sin(2 * PI * 500 * it / rate).toFloat() }
        val stereo = FloatArray(tone.size * 2)
        BinauralPanner(rate, 60f).process(tone, 0, tone.size, stereo)
        val ildDb = 10 * kotlin.math.log10(energy(stereo, 1) / energy(stereo, 0))
        assertTrue(ildDb in 6.0..12.0, "ILD $ildDb dB")
    }

    @Test
    fun `centre source is identical in both ears`() {
        val panner = BinauralPanner(rate, 0f)
        assertEquals(0f, panner.delaySamples)
        val tone = FloatArray(4800) { sin(2 * PI * 300 * it / rate).toFloat() }
        val stereo = FloatArray(tone.size * 2)
        panner.process(tone, 0, tone.size, stereo)
        assertEquals(energy(stereo, 0), energy(stereo, 1), energy(stereo, 0) * 0.01)
    }

    @Test
    fun `speakers spread evenly on the frontal semicircle`() {
        assertEquals(listOf(0f), SemicirclePlacement.azimuths(1))
        assertEquals(listOf(-70f, 70f), SemicirclePlacement.azimuths(2))
        assertEquals(listOf(-70f, -35f, 0f, 35f, 70f), SemicirclePlacement.azimuths(5))
    }

    @Test
    fun `mixer places sources, resamples and renders stereo`() {
        val mixer = SpatialMixer()
        mixer.setSources(listOf("left", "right"))
        assertEquals(-70f, mixer.azimuthOf("left"))
        val frames = 480
        val pcm = ByteBuffer.allocateDirect(160 * 2).order(ByteOrder.nativeOrder())
        repeat(160) { pcm.putShort((sin(2 * PI * 400 * it / 16_000) * 16_000).toInt().toShort()) }
        pcm.flip()
        mixer.push("right", pcm, 16, 16_000, 1, 160)
        val out = FloatArray(frames * 2)
        assertEquals(1, mixer.render(out, frames), "16 kHz → 48 kHz gives one full 10 ms block")
        assertTrue(energy(out, 1) > energy(out, 0) * 3)
        assertEquals(0, mixer.render(out, frames), "underrun renders silence")
        assertTrue(out.all { it == 0f })
        mixer.setSources(listOf("left"))
        assertEquals(null, mixer.azimuthOf("right"))
        assertEquals(0f, mixer.azimuthOf("left"))
    }

    @Test
    fun `spatial mode needs headphones`() {
        assertTrue(SpatialAudioOutput.availableOn(AudioRoute.BLUETOOTH))
        assertTrue(SpatialAudioOutput.availableOn(AudioRoute.WIRED_HEADSET))
        assertFalse(SpatialAudioOutput.availableOn(AudioRoute.SPEAKER))
        assertFalse(SpatialAudioOutput.availableOn(null))
    }
}
