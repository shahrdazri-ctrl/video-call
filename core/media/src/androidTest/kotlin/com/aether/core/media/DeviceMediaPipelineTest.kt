package com.aether.core.media

import android.Manifest
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.net.Uri
import android.os.Handler
import android.os.Looper
import androidx.media3.common.MediaItem
import androidx.media3.common.util.UnstableApi
import androidx.media3.transformer.Composition
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ExportResult
import androidx.media3.transformer.Transformer
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.rule.GrantPermissionRule
import com.aether.core.common.dispatchers.DefaultAetherDispatchers
import com.aether.core.common.time.SystemClock
import com.aether.core.media.circle.VideoCircleController
import com.aether.core.media.container.IsoBmff
import com.aether.core.media.network.MediaNetworkProfile
import com.aether.core.media.network.MediaNetworkProfileSource
import com.aether.core.media.network.MediaNetworkState
import com.aether.core.media.storage.MediaWorkspace
import com.aether.core.media.transcription.AudioPcmDecoder
import com.aether.core.media.transcription.PcmResampler
import com.aether.core.media.video.VideoPreset
import com.aether.core.media.video.VideoTranscodeRequest
import com.aether.core.media.video.VideoTranscoder
import com.aether.core.media.voice.VoiceBitratePolicy
import com.aether.core.media.voice.VoiceNoteRecorder
import java.io.File
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Phase 139 — device-only half of the media test suite: real MediaCodec/Transformer transcodes (fast-start MP4,
 * 360×360 circles) and a real Opus voice note decoded back through the transcription PCM path.
 */
@UnstableApi
@RunWith(AndroidJUnit4::class)
class DeviceMediaPipelineTest {
    @get:Rule
    val mic: GrantPermissionRule = GrantPermissionRule.grant(Manifest.permission.RECORD_AUDIO)

    private val context: Context = ApplicationProvider.getApplicationContext()
    private val workspace = MediaWorkspace(File(context.filesDir, "media-test"), File(context.cacheDir, "media-test"))
    private val dispatchers = DefaultAetherDispatchers()

    @Test
    fun transcodesToFastStartDataSaverAndCircle() = runBlocking {
        val source = generatedClip()
        val transcoder = VideoTranscoder(context, workspace, dispatchers)
        val saverRequest = VideoTranscodeRequest(Uri.fromFile(source), VideoPreset.DATA_SAVER)
        val planned = transcoder.plannedSize(saverRequest)
        val saver = transcoder.transcode(saverRequest)
        assertTrue("moov before mdat", saver.fastStart && IsoBmff.isFastStart(saver.file))
        // G10: the output is the encoder-legal plan (480p wherever the encoder takes 640x480), never a silent fallback.
        assertEquals(planned.width to planned.height, saver.width to saver.height)
        assertTrue("short edge ${planned.shortEdge}", planned.shortEdge <= VideoPreset.DATA_SAVER.shortEdge)
        val circle = transcoder.transcode(VideoCircleController.request(Uri.fromFile(source)))
        assertEquals(360, circle.width)
        assertEquals(360, circle.height)
        assertTrue(circle.fastStart)
    }

    @Test
    fun recordsOpusWithinBitrateBoundsAndDecodesBack() = runBlocking {
        val network = object : MediaNetworkProfileSource {
            override val state = MutableStateFlow(MediaNetworkState(MediaNetworkProfile.SURVIVAL_2G))
        }
        val recorder = VoiceNoteRecorder(context, workspace, network, SystemClock(), dispatchers)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
        val note = try {
            withContext(Dispatchers.Main) { recorder.start(scope) }
            delay(RECORD_MS)
            withContext(Dispatchers.Main) { checkNotNull(recorder.stop()) }
        } finally {
            scope.cancel()
        }
        assertEquals(VoiceBitratePolicy.opusBitrate(MediaNetworkProfile.SURVIVAL_2G), note.config.bitrate)
        assertTrue(note.config.bitrate in VoiceBitratePolicy.OPUS_MIN_BPS..VoiceBitratePolicy.AAC_MAX_BPS)
        // Container overhead aside, size must track the configured bitrate (±60 %).
        val expectedBytes = note.config.bitrate / 8.0 * note.durationMs / 1000
        assertTrue("size ${note.file.length()} vs ~$expectedBytes", note.file.length() < expectedBytes * 1.6 + OGG_OVERHEAD)
        var samples = 0L
        AudioPcmDecoder().decode(note.file) { samples += it.size }
        val decodedMs = samples * 1000 / PcmResampler.SPEECH_RATE
        assertEquals(note.durationMs.toDouble(), decodedMs.toDouble(), DURATION_TOLERANCE_MS)
    }

    /** A 2 s 640×480 clip encoded from a generated still with Transformer's image input. */
    private suspend fun generatedClip(): File {
        val png = File(context.cacheDir, "frame.png")
        val bitmap = Bitmap.createBitmap(640, 480, Bitmap.Config.ARGB_8888)
        Canvas(bitmap).apply {
            drawColor(Color.rgb(20, 60, 120))
            drawCircle(320f, 240f, 150f, Paint().apply { color = Color.YELLOW })
        }
        png.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        val out = File(context.cacheDir, "clip.mp4").apply { delete() }
        val item = EditedMediaItem.Builder(MediaItem.Builder().setUri(Uri.fromFile(png)).setImageDurationMs(CLIP_MS).build())
            .setFrameRate(FPS)
            .build()
        suspendCancellableCoroutine { cont ->
            Handler(Looper.getMainLooper()).post {
                Transformer.Builder(context)
                    .addListener(object : Transformer.Listener {
                        override fun onCompleted(composition: Composition, exportResult: ExportResult) = cont.resume(Unit)

                        override fun onError(composition: Composition, exportResult: ExportResult, exportException: ExportException) =
                            cont.resumeWithException(exportException)
                    })
                    .build()
                    .start(item, out.absolutePath)
            }
        }
        return out
    }

    private companion object {
        const val CLIP_MS = 2_000L
        const val FPS = 30
        const val RECORD_MS = 2_000L
        const val OGG_OVERHEAD = 4_096
        const val DURATION_TOLERANCE_MS = 250.0
    }
}
