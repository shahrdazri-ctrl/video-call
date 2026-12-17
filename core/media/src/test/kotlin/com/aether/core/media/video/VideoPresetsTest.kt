package com.aether.core.media.video

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class VideoPresetsTest {
    @Test
    fun `presets match the spec bitrates`() {
        assertEquals(480 to 500_000, VideoPreset.DATA_SAVER.shortEdge to VideoPreset.DATA_SAVER.videoBitrate)
        assertEquals(720 to 1_500_000, VideoPreset.STANDARD.shortEdge to VideoPreset.STANDARD.videoBitrate)
        assertEquals(1080 to 4_000_000, VideoPreset.HD.shortEdge to VideoPreset.HD.videoBitrate)
    }

    @Test
    fun `target size scales the short edge and keeps even dimensions`() {
        assertEquals(1280 to 720, VideoGeometry.targetSize(1920, 1080, 720))
        assertEquals(480 to 854, VideoGeometry.targetSize(1080, 1920, 480))
        assertEquals(640 to 360, VideoGeometry.targetSize(640, 360, 720))
        val (w, h) = VideoGeometry.targetSize(1001, 777, 480)
        assertTrue(w % 2 == 0 && h % 2 == 0)
    }

    @Test
    fun `codec selection prefers allowed hardware codecs in order`() {
        val hw = setOf("video/avc", "video/hevc")
        assertEquals(VideoCodec.HEVC, VideoCodecSelector.select(listOf(VideoCodec.AV1, VideoCodec.HEVC, VideoCodec.H264), hw))
        assertEquals(VideoCodec.H264, VideoCodecSelector.select(listOf(VideoCodec.AV1), hw))
        assertTrue(VideoCodec.HEVC.scaleBitrate(1_500_000) < 1_500_000)
    }

    @Test
    fun `estimates a one minute data saver clip`() {
        val bytes = VideoPreset.DATA_SAVER.estimatedBytes(60_000)
        assertTrue(bytes in 4_000_000..4_300_000, "$bytes")
    }
}
