package com.aether.core.webrtc.stats

import livekit.org.webrtc.RTCStatsReport

/** Native-free view of one `RTCStats` object (type + members) so parsing is unit-testable on the JVM. */
data class StatsEntry(val id: String, val type: String, val members: Map<String, Any?>) {
    fun string(key: String): String? = members[key]?.toString()
    fun long(key: String): Long? = (members[key] as? Number)?.toLong() ?: members[key]?.toString()?.toLongOrNull()
    fun double(key: String): Double? = (members[key] as? Number)?.toDouble() ?: members[key]?.toString()?.toDoubleOrNull()
    fun bool(key: String): Boolean? = members[key] as? Boolean ?: members[key]?.toString()?.toBooleanStrictOrNull()
}

fun RTCStatsReport.toEntries(): List<StatsEntry> = statsMap.values.map { StatsEntry(it.id, it.type, it.members) }

/** Reduces W3C `RTCStatsReport` entries to a [CallStatsSample]. */
object RtcStatsParser {
    private const val MS = 1_000.0

    fun parse(timestampMs: Long, entries: Collection<StatsEntry>): CallStatsSample {
        val byId = entries.associateBy { it.id }
        val pair = selectedPair(entries)
        val codecs = entries.filter { it.type == "codec" }.associateBy { it.id }
        val outbound = entries.filter { it.type == "outbound-rtp" }
        val inbound = entries.filter { it.type == "inbound-rtp" }
        val remoteInbound = entries.filter { it.type == "remote-inbound-rtp" }
        val audioOut = outbound.filter { it.kind() == "audio" }
        val videoOut = outbound.filter { it.kind() == "video" }
        val audioIn = inbound.firstOrNull { it.kind() == "audio" }
        val localCandidate = pair?.string("localCandidateId")?.let(byId::get)
        val rttSeconds = pair?.double("currentRoundTripTime") ?: remoteInbound.firstNotNullOfOrNull { it.double("roundTripTime") }
        return CallStatsSample(
            timestampMs = timestampMs,
            availableOutgoingBitrateBps = pair?.double("availableOutgoingBitrate")?.toLong(),
            roundTripTimeMs = rttSeconds?.let { it * MS },
            jitterMs = audioIn?.double("jitter")?.let { it * MS },
            remotePacketsLost = remoteInbound.sumOf { it.long("packetsLost")?.coerceAtLeast(0) ?: 0 },
            packetsSent = outbound.sumOf { it.long("packetsSent") ?: 0 },
            inboundPacketsLost = inbound.sumOf { it.long("packetsLost")?.coerceAtLeast(0) ?: 0 },
            packetsReceived = inbound.sumOf { it.long("packetsReceived") ?: 0 },
            audioBytesSent = audioOut.sumOf { it.long("bytesSent") ?: 0 },
            videoBytesSent = videoOut.sumOf { it.long("bytesSent") ?: 0 },
            bytesReceived = inbound.sumOf { it.long("bytesReceived") ?: 0 },
            audioCodec = audioOut.firstNotNullOfOrNull { codecName(it, codecs) } ?: audioIn?.let { codecName(it, codecs) },
            videoCodec = videoOut.firstNotNullOfOrNull { codecName(it, codecs) },
            sentFrameHeight = videoOut.mapNotNull { it.long("frameHeight")?.toInt() }.maxOrNull(),
            sentFramesPerSecond = videoOut.mapNotNull { it.double("framesPerSecond") }.maxOrNull(),
            relayed = localCandidate?.string("candidateType") == "relay",
        )
    }

    private fun selectedPair(entries: Collection<StatsEntry>): StatsEntry? {
        val selectedId = entries.firstOrNull { it.type == "transport" }?.string("selectedCandidatePairId")
        return entries.firstOrNull { it.type == "candidate-pair" && it.id == selectedId }
            ?: entries.firstOrNull { it.type == "candidate-pair" && it.bool("nominated") == true && it.string("state") == "succeeded" }
    }

    private fun StatsEntry.kind(): String? = string("kind") ?: string("mediaType")

    private fun codecName(entry: StatsEntry, codecs: Map<String, StatsEntry>): String? =
        entry.string("codecId")?.let(codecs::get)?.string("mimeType")?.substringAfter('/')
}
