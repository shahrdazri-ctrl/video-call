package com.aether.core.media.suite

import com.aether.core.designsystem.placeholder.ThumbHash
import com.aether.core.media.network.MediaNetworkProfile
import com.aether.core.media.thumbhash.ThumbHashEncoder
import com.aether.core.media.transfer.MediaChunking
import com.aether.core.media.voice.VoiceBitratePolicy
import com.aether.core.media.voice.VoiceCodec
import java.util.Random
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** Phase 139 — numeric invariants of the media pipeline: Opus bitrate bounds, chunk geometry, ThumbHash speed. */
class MediaPipelineBoundsTest {
    @Test
    fun opusAndAacBitratesStayWithinBoundsOnEveryLinkAndPlatform() {
        for (profile in MediaNetworkProfile.entries) {
            for (sdk in listOf(26, 28, 29, 33, 35)) {
                val config = VoiceBitratePolicy.config(profile, sdk)
                when (config.codec) {
                    VoiceCodec.OPUS_OGG -> {
                        assertTrue(sdk >= 29, "Opus/OGG muxing needs API 29")
                        assertTrue(config.bitrate in VoiceBitratePolicy.OPUS_MIN_BPS..VoiceBitratePolicy.OPUS_MAX_BPS, "$profile $sdk")
                    }
                    VoiceCodec.HE_AAC_MP4 ->
                        assertTrue(config.bitrate in VoiceBitratePolicy.AAC_MIN_BPS..VoiceBitratePolicy.AAC_MAX_BPS, "$profile $sdk")
                }
            }
        }
        // Monotonic: better links never get a lower Opus bitrate.
        val rates = listOf(
            MediaNetworkProfile.SURVIVAL_2G,
            MediaNetworkProfile.CONSTRAINED_3G,
            MediaNetworkProfile.STANDARD_4G,
            MediaNetworkProfile.UNLIMITED_WIFI,
        ).map(VoiceBitratePolicy::opusBitrate)
        assertEquals(rates.sorted(), rates)
        // 60 s on 2G stays under ~60 KB.
        assertTrue(VoiceBitratePolicy.opusBitrate(MediaNetworkProfile.SURVIVAL_2G) * 60 / 8 <= 60_000)
    }

    @Test
    fun chunkGeometryMapsEveryPlaintextSizeToWholeWireChunks() {
        assertEquals(MediaChunking.WIRE_CHUNK, MediaChunking.PLAINTEXT_CHUNK + MediaChunking.GCM_TAG)
        val sizes = listOf(0L, 1L, 65_519L, 65_520L, 65_521L, 10L * 65_520, 10L * 65_520 + 7, MediaChunking.MAX_PLAINTEXT_BYTES)
        for (n in sizes) {
            val chunks = MediaChunking.chunkCount(n)
            val wire = MediaChunking.ciphertextLength(n)
            assertEquals(n + chunks.toLong() * MediaChunking.GCM_TAG, wire, "size $n")
            assertTrue(wire <= chunks.toLong() * MediaChunking.WIRE_CHUNK)
            assertTrue(wire > (chunks - 1).toLong() * MediaChunking.WIRE_CHUNK || n == 0L)
        }
        assertTrue(MediaChunking.ciphertextLength(MediaChunking.MAX_PLAINTEXT_BYTES) <= MediaChunking.MAX_CIPHERTEXT_BYTES)
    }

    @Test
    fun thumbHashEncodeAndDecodeAreFastEnoughForScrolling() {
        val random = Random(1)
        val rgba = ByteArray(100 * 75 * 4).also(random::nextBytes)
        repeat(WARMUP) { ThumbHash.decode(ThumbHashEncoder.encode(100, 75, rgba)) }
        val hashes = ArrayList<ByteArray>(RUNS)
        val encodeStart = System.nanoTime()
        repeat(RUNS) { hashes += ThumbHashEncoder.encode(100, 75, rgba) }
        val encodeMs = (System.nanoTime() - encodeStart) / 1e6 / RUNS
        val decodeStart = System.nanoTime()
        hashes.forEach { ThumbHash.decode(it) }
        val decodeMs = (System.nanoTime() - decodeStart) / 1e6 / RUNS
        assertTrue(encodeMs < 5.0, "encode ${"%.3f".format(encodeMs)} ms")
        assertTrue(decodeMs < 2.0, "decode ${"%.3f".format(decodeMs)} ms")
    }

    private companion object {
        const val WARMUP = 50
        const val RUNS = 200
    }
}
