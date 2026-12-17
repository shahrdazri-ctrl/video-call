package com.aether.core.webrtc.stats

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class RtcStatsParserTest {
    private val report = listOf(
        StatsEntry("T01", "transport", mapOf("selectedCandidatePairId" to "CP1")),
        StatsEntry(
            "CP1",
            "candidate-pair",
            mapOf("availableOutgoingBitrate" to 312_500.0, "currentRoundTripTime" to 0.084, "localCandidateId" to "L1"),
        ),
        StatsEntry("CP2", "candidate-pair", mapOf("availableOutgoingBitrate" to 1.0, "nominated" to true, "state" to "succeeded")),
        StatsEntry("L1", "local-candidate", mapOf("candidateType" to "relay")),
        StatsEntry("C1", "codec", mapOf("mimeType" to "audio/opus")),
        StatsEntry("C2", "codec", mapOf("mimeType" to "video/VP9")),
        StatsEntry("OA", "outbound-rtp", mapOf("kind" to "audio", "bytesSent" to 1000L, "packetsSent" to 50L, "codecId" to "C1")),
        StatsEntry(
            "OV",
            "outbound-rtp",
            mapOf(
                "kind" to "video",
                "bytesSent" to 9000L,
                "packetsSent" to 30L,
                "codecId" to "C2",
                "frameHeight" to 360L,
                "framesPerSecond" to 24.0,
            ),
        ),
        StatsEntry("RA", "remote-inbound-rtp", mapOf("kind" to "audio", "packetsLost" to 3, "roundTripTime" to 0.2)),
        StatsEntry("RV", "remote-inbound-rtp", mapOf("kind" to "video", "packetsLost" to -1)),
        StatsEntry(
            "IA",
            "inbound-rtp",
            mapOf("kind" to "audio", "packetsReceived" to 48L, "packetsLost" to 2L, "bytesReceived" to 960L, "jitter" to 0.012),
        ),
    )

    @Test
    fun `parses the selected pair, codecs, loss and relay`() {
        val sample = RtcStatsParser.parse(42, report)
        assertEquals(42, sample.timestampMs)
        assertEquals(312_500L, sample.availableOutgoingBitrateBps)
        assertEquals(84.0, sample.roundTripTimeMs!!, 1e-9)
        assertEquals(12.0, sample.jitterMs!!, 1e-9)
        assertEquals(3, sample.remotePacketsLost, "negative (duplicate) loss counters clamp to 0")
        assertEquals(80, sample.packetsSent)
        assertEquals(2, sample.inboundPacketsLost)
        assertEquals(48, sample.packetsReceived)
        assertEquals(1000, sample.audioBytesSent)
        assertEquals(9000, sample.videoBytesSent)
        assertEquals("opus", sample.audioCodec)
        assertEquals("VP9", sample.videoCodec)
        assertEquals(360, sample.sentFrameHeight)
        assertTrue(sample.relayed)
    }

    @Test
    fun `falls back to nominated pair and remote rtt`() {
        val noTransport = report.filterNot { it.type == "transport" || it.id == "CP1" }
        val sample = RtcStatsParser.parse(0, noTransport)
        assertEquals(1L, sample.availableOutgoingBitrateBps)
        assertEquals(200.0, sample.roundTripTimeMs!!, 1e-9)
        assertFalse(sample.relayed)
    }

    @Test
    fun `empty report yields an empty sample`() {
        val sample = RtcStatsParser.parse(0, emptyList())
        assertNull(sample.availableOutgoingBitrateBps)
        assertNull(sample.audioCodec)
        assertEquals(0, sample.packetsSent)
    }

    @Test
    fun `tracker derives rates and loss and ignores counter resets`() {
        val tracker = LinkMetricsTracker()
        val first = tracker.update(
            CallStatsSample(timestampMs = 0, packetsSent = 100, audioBytesSent = 1_000, availableOutgoingBitrateBps = 100_000),
        )
        assertEquals(0, first.sendBps)
        val second = tracker.update(
            CallStatsSample(
                timestampMs = 1_000,
                packetsSent = 200,
                remotePacketsLost = 10,
                audioBytesSent = 3_000,
                packetsReceived = 90,
                inboundPacketsLost = 10,
                bytesReceived = 500,
                availableOutgoingBitrateBps = 100_000,
            ),
        )
        assertEquals(16_000, second.sendBps)
        assertEquals(16_000, second.audioSendBps)
        assertEquals(4_000, second.receiveBps)
        assertEquals(0.1, second.uplinkLossFraction, 1e-9)
        assertEquals(0.1, second.downlinkLossFraction, 1e-9)
        assertEquals(90_000L, second.effectiveUplinkBps)
        val reset = tracker.update(CallStatsSample(timestampMs = 2_000, packetsSent = 5))
        assertEquals(0, reset.sendBps)
        assertEquals(0.0, reset.uplinkLossFraction)
    }
}
