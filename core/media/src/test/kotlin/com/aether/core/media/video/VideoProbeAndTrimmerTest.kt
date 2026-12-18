package com.aether.core.media.video

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import com.aether.core.media.pipeline.OutgoingMediaPipeline
import com.aether.core.media.pipeline.PreparedVideo
import com.aether.core.media.storage.MediaWorkspace
import com.aether.core.media.testing.TestDispatchers
import com.aether.core.media.thumbnail.ThumbnailLoader
import com.aether.core.media.trim.TrimEstimator
import com.aether.core.media.trim.TrimOutput
import com.aether.core.media.trim.TrimRange
import com.aether.core.media.trim.TrimResult
import com.aether.core.media.trim.VideoTrimmer
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.mockk
import java.io.File
import java.io.IOException
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowMediaExtractor
import org.robolectric.shadows.ShadowMediaMetadataRetriever
import org.robolectric.shadows.util.DataSource

/** Robolectric's retriever/extractor shadows stand in for the platform demuxer with registered metadata and frames. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class VideoProbeAndTrimmerTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private val context: Context = ApplicationProvider.getApplicationContext()
    private val uri = Uri.parse("content://media/video/42")
    private val source get() = DataSource.toDataSource(context, uri)
    private val pipeline = mockk<OutgoingMediaPipeline>()

    private fun frame(color: Int) = Bitmap.createBitmap(64, 36, Bitmap.Config.ARGB_8888).apply { eraseColor(color) }

    private fun registerVideo(rotation: Int = 0) {
        ShadowMediaMetadataRetriever.addMetadata(source, MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH, "1280")
        ShadowMediaMetadataRetriever.addMetadata(source, MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT, "720")
        ShadowMediaMetadataRetriever.addMetadata(source, MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION, rotation.toString())
        ShadowMediaMetadataRetriever.addMetadata(source, MediaMetadataRetriever.METADATA_KEY_DURATION, "2000")
        ShadowMediaMetadataRetriever.addMetadata(source, MediaMetadataRetriever.METADATA_KEY_BITRATE, "3000000")
        ShadowMediaMetadataRetriever.addMetadata(source, MediaMetadataRetriever.METADATA_KEY_HAS_AUDIO, "yes")
        ShadowMediaMetadataRetriever.addMetadata(source, MediaMetadataRetriever.METADATA_KEY_MIMETYPE, "video/mp4")
    }

    private fun trimmer() = VideoTrimmer(context, pipeline, MediaWorkspace(tmp.newFolder(), tmp.newFolder()), TestDispatchers())

    @After
    fun tearDown() {
        ShadowMediaMetadataRetriever.reset()
        ShadowMediaExtractor.reset()
    }

    @Test
    fun probeReadsTrackFactsAndRotation() {
        registerVideo(rotation = 90)
        val info = VideoProbe(context).probe(uri)
        assertEquals(1280, info.width)
        assertEquals(720, info.displayWidth)
        assertEquals(1280, info.displayHeight)
        assertEquals(2_000L, info.durationMs)
        assertTrue(info.hasAudio)
        assertEquals("video/mp4", info.mimeType)
    }

    @Test
    fun probeRejectsFilesWithoutAVideoTrack() {
        ShadowMediaMetadataRetriever.addMetadata(source, MediaMetadataRetriever.METADATA_KEY_DURATION, "2000")
        assertThrows(IOException::class.java) { VideoProbe(context).probe(uri) }
        ShadowMediaMetadataRetriever.addException(
            DataSource.toDataSource(context, Uri.parse("content://bad")),
            IllegalArgumentException("x"),
        )
        assertThrows(IOException::class.java) { VideoProbe(context).probe(Uri.parse("content://bad")) }
    }

    @Test
    fun framesAreScaledToTheRequestedEdge() {
        registerVideo()
        ShadowMediaMetadataRetriever.addScaledFrame(source, 0, 256, 144, frame(Color.RED))
        ShadowMediaMetadataRetriever.addScaledFrame(source, 1_999_999, 256, 144, frame(Color.BLUE))
        val probe = VideoProbe(context)
        assertNotNull(probe.frame(uri, 0, 256))
        val strip = probe.frames(uri, 2, 256)
        assertEquals(2, strip.size)
        assertNotNull(strip[1])
        assertEquals(1, probe.frames(uri, 1, 256).size)
    }

    @Test
    fun trimmerReadsInfoFrameRateAndFilmstrip() = runTest {
        registerVideo()
        val format = MediaFormat.createVideoFormat("video/avc", 1280, 720).apply { setInteger(MediaFormat.KEY_FRAME_RATE, 24) }
        ShadowMediaExtractor.addTrack(source, format, ByteArray(16))
        val trimmer = trimmer()
        assertEquals(1280, trimmer.info(uri).width)
        assertEquals(24f, trimmer.frameRate(uri))
        assertEquals(4, trimmer.filmstrip(uri, 4).size)
    }

    @Test
    fun frameRateFallsBackWhenTheContainerIsSilent() = runTest {
        val format = MediaFormat.createVideoFormat("video/avc", 1280, 720).apply { setFloat(MediaFormat.KEY_FRAME_RATE, 29.97f) }
        ShadowMediaExtractor.addTrack(source, format, ByteArray(16))
        assertEquals(29.97f, trimmer().frameRate(uri), 0.01f)
        val other = Uri.parse("content://media/video/43")
        ShadowMediaExtractor.addTrack(
            DataSource.toDataSource(context, other),
            MediaFormat.createAudioFormat("audio/mp4a-latm", 48_000, 1),
            ByteArray(4),
        )
        assertEquals(30f, trimmer().frameRate(other))
    }

    @Test
    fun exportsGifAndWebpLoopsFromTheSelectedRange() = runTest {
        registerVideo()
        val range = TrimRange(500, 1_500, 2_000)
        val count = TrimEstimator.frameCount(range)
        // The shadow hands out the registered bitmap itself, which the exporter recycles: register fresh frames per export.
        fun registerFrames() {
            for (i in 0 until count) {
                val tUs = (range.startMs + range.lengthMs * i / count) * 1_000
                ShadowMediaMetadataRetriever.addFrame(source, tUs, frame(if (i % 2 == 0) Color.RED else Color.GREEN))
            }
        }
        val trimmer = trimmer()
        registerFrames()
        val gif = trimmer.export(uri, range, TrimOutput.GIF, mute = true, preset = VideoPreset.STANDARD) as TrimResult.Animation
        assertEquals("image/gif", gif.mimeType)
        assertEquals(count, gif.frameCount)
        assertTrue(gif.file.length() > 0)
        registerFrames()
        val webp = trimmer.export(uri, range, TrimOutput.WEBP, mute = true, preset = VideoPreset.STANDARD) as TrimResult.Animation
        assertEquals("image/webp", webp.mimeType)
        assertTrue(webp.file.length() > 0)
    }

    @Test
    fun videoExportGoesThroughTheTranscodingPipeline() = runTest {
        val prepared = mockk<PreparedVideo>()
        coEvery { pipeline.prepareVideo(any()) } returns prepared
        val result = trimmer().export(uri, TrimRange(100, 900, 2_000), TrimOutput.VIDEO, mute = true, preset = VideoPreset.DATA_SAVER)
        assertSame(prepared, (result as TrimResult.Video).prepared)
        coVerify { pipeline.prepareVideo(match { it.clipStartMs == 100L && it.clipEndMs == 900L && it.mute }) }
    }

    @Test
    fun thumbnailLoaderDecodesImagesAndVideoFramesAndCaches() = runTest {
        val image = File(tmp.root, "photo.png")
        image.outputStream().use { frame(Color.MAGENTA).compress(Bitmap.CompressFormat.PNG, 100, it) }
        val loader = ThumbnailLoader(context, TestDispatchers())
        val decoded = loader.load(Uri.fromFile(image), isVideo = false, maxEdge = 32)
        assertNotNull(decoded)
        assertSame(decoded, loader.load(Uri.fromFile(image), isVideo = false, maxEdge = 32))

        registerVideo()
        ShadowMediaMetadataRetriever.addScaledFrame(source, 0, 96, 54, frame(Color.CYAN))
        assertNotNull(loader.load(uri, isVideo = true, maxEdge = 96))
        assertNull(loader.load(Uri.fromFile(File(tmp.root, "missing.png")), isVideo = false, maxEdge = 32))
    }
}
