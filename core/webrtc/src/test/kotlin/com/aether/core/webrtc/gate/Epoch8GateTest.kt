package com.aether.core.webrtc.gate

import com.aether.core.webrtc.degradation.AudioFirstDegradationFsm
import com.aether.core.webrtc.degradation.DegradationPhase
import com.aether.core.webrtc.degradation.LinkTrace
import com.aether.core.webrtc.net.CallNetworkProfile
import com.aether.core.webrtc.sdp.OpusProfiles
import com.aether.core.webrtc.sdp.SdpFixtures
import com.aether.core.webrtc.sdp.SdpMunger
import com.aether.core.webrtc.stats.LinkMetricsTracker
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * Phase 160 (Epoch 8 gate): the end-to-end audio path under a simulated 2G link with 25 % loss. Stats samples flow
 * through [LinkMetricsTracker] into the [AudioFirstDegradationFsm]; the resulting state picks the Opus parameters the
 * call session applies ([OpusProfiles.forProfile] with `degraded = protectAudio`), and those are munged into the real
 * libwebrtc offer. The SDP on the wire must then carry Opus at 6 kbps with in-band FEC, DTX, VBR, 60 ms packets and
 * RFC 2198 RED ahead of Opus.
 */
class Epoch8GateTest {
    private val munger = SdpMunger()

    private fun fmtp(sdp: String, pt: Int): Map<String, String> = sdp.split("\r\n").first { it.startsWith("a=fmtp:$pt ") }
        .substringAfter(' ').split(';').associate { it.substringBefore('=') to it.substringAfter('=') }

    private fun audio(sdp: String) = sdp.split("\r\n").dropWhile { !it.startsWith("m=audio") }.takeWhile { !it.startsWith("m=video") }

    private fun offerFor(profile: CallNetworkProfile, protectAudio: Boolean): String =
        munger.munge(SdpFixtures.LIBWEBRTC_OFFER, OpusProfiles.forProfile(profile, degraded = protectAudio), SdpMunger.Role.OFFER)

    @Test
    fun `2G with 25 percent loss ends in audio-first and a 6 kbps FEC RED opus offer`() {
        val trace = LinkTrace(seed = 160)
        val tracker = LinkMetricsTracker()
        val fsm = AudioFirstDegradationFsm()
        // A link the OS still reports as 4G, but which behaves like 2G: 32 kbps, 25 % loss, 800 ms RTT.
        val states = (0 until 10).map { s ->
            fsm.onMetrics(tracker.update(trace.next(s, bandwidthBps = 32_000, lossFraction = 0.25, rttMs = 800.0)))
        }
        val first = states.indexOfFirst { it.phase == DegradationPhase.AUDIO_FIRST }
        assertTrue(first in 0..3, "audio-first after ${first + 1} samples")
        assertTrue(states.drop(first).all { it.phase == DegradationPhase.AUDIO_FIRST }, "no flapping under steady loss")
        val degraded = states.last()
        assertFalse(degraded.videoAllowed)
        assertTrue(degraded.protectAudio)

        val offer = offerFor(CallNetworkProfile.STANDARD_4G, degraded.protectAudio)
        val opus = fmtp(offer, OPUS_PT)
        assertEquals("6000", opus["maxaveragebitrate"])
        assertEquals("1", opus["useinbandfec"])
        assertEquals("1", opus["usedtx"])
        assertEquals("0", opus["cbr"])
        val section = audio(offer)
        assertTrue("a=ptime:60" in section)
        assertEquals(RED_PT, section.first().split(' ')[3].toInt(), "RED is the preferred audio payload")
        assertEquals("$OPUS_PT/$OPUS_PT", fmtp(offer, RED_PT).keys.single())
    }

    @Test
    fun `the 2G profile itself stays within 6 to 8 kbps and recovery restores wideband opus`() {
        val twoG = fmtp(offerFor(CallNetworkProfile.SURVIVAL_2G, protectAudio = false), OPUS_PT).getValue("maxaveragebitrate").toInt()
        assertTrue(twoG in 6_000..8_000)

        val trace = LinkTrace(seed = 161)
        val tracker = LinkMetricsTracker()
        val fsm = AudioFirstDegradationFsm()
        val schedule = List(8) { 32_000L to 0.25 } + List(12) { 3_000_000L to 0.0 }
        val states = schedule.mapIndexed { s, (bw, loss) -> fsm.onMetrics(tracker.update(trace.next(s, bw, loss))) }
        assertEquals(DegradationPhase.AUDIO_FIRST, states[7].phase)
        assertEquals(DegradationPhase.VIDEO, states.last().phase)
        val restored = fmtp(offerFor(CallNetworkProfile.STANDARD_4G, states.last().protectAudio), OPUS_PT)
        assertEquals("32000", restored["maxaveragebitrate"])
    }

    @Test
    fun `munging the degraded offer twice is stable so renegotiation does not drift`() {
        val once = offerFor(CallNetworkProfile.STANDARD_4G, protectAudio = true)
        val twice = munger.munge(once, OpusProfiles.SURVIVAL_FLOOR, SdpMunger.Role.OFFER)
        assertEquals(once, twice)
    }

    private companion object {
        const val OPUS_PT = 111
        const val RED_PT = 63
    }
}
