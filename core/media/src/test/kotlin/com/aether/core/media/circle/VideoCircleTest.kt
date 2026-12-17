package com.aether.core.media.circle

import android.net.Uri
import com.aether.core.media.video.VideoCodec
import com.aether.core.media.video.VideoGeometry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class VideoCircleTest {
    @Test
    fun circleRequestTargetsSpec() {
        val r = VideoCircleController.request(Uri.parse("file:///raw.mp4"))
        assertEquals(360, r.squareEdge)
        assertEquals(350_000, r.videoBitrate)
        assertEquals(16_000, r.audioBitrate)
        assertEquals(listOf(VideoCodec.H264), r.allowedCodecs)
    }

    @Test
    fun squareSizeCropsAndNeverUpscales() {
        assertEquals(360 to 360, VideoGeometry.squareSize(640, 480, 360))
        assertEquals(240 to 240, VideoGeometry.squareSize(320, 241, 360))
    }

    @Test
    fun estimatedBytesForThirtySeconds() {
        // (350k + 16k) bit/s × 30 s / 8 = 1.3725 MB
        assertEquals(1_372_500L, VideoCircleSpec.estimatedBytes(30_000))
    }

    @Test
    fun ringFractionIsClockwiseFromTop() {
        val s = 200f
        assertEquals(0f, CircleRing.fractionAt(100f, 0f, s), 1e-4f)
        assertEquals(0.25f, CircleRing.fractionAt(200f, 100f, s), 1e-4f)
        assertEquals(0.5f, CircleRing.fractionAt(100f, 200f, s), 1e-4f)
        assertEquals(0.75f, CircleRing.fractionAt(0f, 100f, s), 1e-4f)
        assertEquals(0.25f, CircleRing.fractionAt(0f, 100f, s, rtl = true), 1e-4f)
        assertEquals(90f, CircleRing.sweepDegrees(0.25f), 0f)
    }

    @Test
    fun ringBandHitTest() {
        assertTrue(CircleRing.isOnRing(100f, 5f, 200f))
        assertFalse(CircleRing.isOnRing(100f, 100f, 200f))
        assertFalse(CircleRing.isOnRing(0f, 0f, 200f))
    }

    @Test
    fun playbackModeGrammar() {
        val (sound, restart) = CirclePlaybackMode.MUTED_LOOP.onTap()
        assertEquals(CirclePlaybackMode.SOUND, sound)
        assertTrue(restart)
        assertEquals(CirclePlaybackMode.PAUSED to false, sound.onTap())
        assertEquals(CirclePlaybackMode.SOUND to false, CirclePlaybackMode.PAUSED.onTap())
        assertEquals(CirclePlaybackMode.MUTED_LOOP, sound.onEnded())
        assertTrue(CirclePlaybackMode.MUTED_LOOP.muted && CirclePlaybackMode.MUTED_LOOP.looping)
    }
}
