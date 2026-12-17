package com.aether.core.media.video

import android.content.Context
import android.media.MediaCodecInfo
import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.UnstableApi
import androidx.media3.effect.Presentation
import androidx.media3.transformer.AudioEncoderSettings
import androidx.media3.transformer.Composition
import androidx.media3.transformer.DefaultEncoderFactory
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.Effects
import androidx.media3.transformer.EncoderSelector
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ExportResult
import androidx.media3.transformer.InAppMp4Muxer
import androidx.media3.transformer.ProgressHolder
import androidx.media3.transformer.Transformer
import androidx.media3.transformer.VideoEncoderSettings
import com.aether.core.common.dispatchers.AetherDispatchers
import com.aether.core.common.log.SafeLogger
import com.aether.core.media.container.IsoBmff
import com.aether.core.media.container.Mp4FastStart
import com.aether.core.media.storage.MediaWorkspace
import com.google.common.collect.ImmutableList
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import java.io.IOException
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext

/**
 * What to produce. [clipStartMs]/[clipEndMs] trim (Phase 133); [mute] drops the audio track. [squareEdge] center-crops
 * to an N×N square (video circles, Phase 130); [videoBitrate]/[audioBitrate] override the preset's targets.
 */
data class VideoTranscodeRequest(
    val source: Uri,
    val preset: VideoPreset = VideoPreset.STANDARD,
    val allowedCodecs: List<VideoCodec> = listOf(VideoCodec.H264),
    val clipStartMs: Long = 0,
    val clipEndMs: Long = C_TIME_END,
    val mute: Boolean = false,
    val squareEdge: Int? = null,
    val videoBitrate: Int? = null,
    val audioBitrate: Int? = null,
) {
    companion object {
        const val C_TIME_END = Long.MIN_VALUE
    }
}

class TranscodedVideo(
    val file: File,
    val mimeType: String,
    val codec: VideoCodec,
    val width: Int,
    val height: Int,
    val durationMs: Long,
    val videoBitrate: Int,
    /** Verified by box parsing: `moov` precedes `mdat`, so receivers can stream before the download finishes. */
    val fastStart: Boolean,
) {
    val sizeBytes: Long get() = file.length()
}

/**
 * Phase 123 — hardware video transcoding on Media3 Transformer (MediaCodec underneath): H.264 by default, HEVC/AV1
 * when the caller allows them and a hardware encoder exists, with preset bitrates (Data Saver 480p ~500 kbps,
 * Standard 720p ~1.5 Mbps, HD 1080p ~4 Mbps).
 *
 * Fast start: output goes through `InAppMp4Muxer` (Media3's Mp4Muxer reserves room for `moov` at the head of the
 * file), and every result is checked with [IsoBmff.isFastStart]; a trailing `moov` is relocated by [Mp4FastStart].
 * Transformer must be driven from a Looper thread, so it is built and started on `dispatchers.main`; decoding,
 * encoding and muxing run on Transformer's own internal threads.
 */
@OptIn(UnstableApi::class)
@Singleton
class VideoTranscoder @Inject constructor(
    @ApplicationContext private val context: Context,
    private val workspace: MediaWorkspace,
    private val dispatchers: AetherDispatchers,
) {
    private val probe = VideoProbe(context)
    private val _progress = MutableStateFlow(0f)

    /** Progress of the running transcode in [0, 1]. */
    val progress: StateFlow<Float> = _progress.asStateFlow()

    /**
     * The output size [transcode] will produce for [request] on this device: the preset target made legal for the
     * encoder that will run (Gate 140, gap G10). Callers and device tests can assert against it.
     */
    suspend fun plannedSize(request: VideoTranscodeRequest): EncoderSizePlan = setup(request).plan

    suspend fun transcode(request: VideoTranscodeRequest): TranscodedVideo {
        val (info, codec, encoder, plan) = setup(request)
        if (plan.reducedByEncoder) SafeLogger.i(TAG) { "encoder limits: ${plan.width}x${plan.height} instead of the preset size" }
        val (w, h) = plan.width to plan.height
        val bitrate = codec.scaleBitrate(request.videoBitrate ?: request.preset.videoBitrate)
        val output = workspace.newOutgoingFile("mp4")
        val result = coroutineScope {
            val poller = launch(dispatchers.main) { pollProgress() }
            try {
                withContext(dispatchers.main) { export(request, codec, encoder, w, h, bitrate, info, output) }
            } finally {
                poller.cancel()
            }
        }
        val fastStart = withContext(dispatchers.io) { ensureFastStart(output) }
        _progress.value = 1f
        return TranscodedVideo(
            file = output,
            mimeType = MimeTypes.VIDEO_MP4,
            codec = codec,
            width = if (result.width > 0) result.width else w,
            height = if (result.height > 0) result.height else h,
            durationMs = result.durationMs,
            videoBitrate = result.averageVideoBitrate,
            fastStart = fastStart,
        )
    }

    private var active: Transformer? = null

    private suspend fun pollProgress() {
        val holder = ProgressHolder()
        while (true) {
            val t = active
            if (t != null && t.getProgress(holder) == Transformer.PROGRESS_STATE_AVAILABLE) _progress.value = holder.progress / 100f
            delay(PROGRESS_POLL_MS)
        }
    }

    private data class Setup(val info: VideoInfo, val codec: VideoCodec, val encoder: MediaCodecInfo?, val plan: EncoderSizePlan)

    private suspend fun setup(request: VideoTranscodeRequest): Setup {
        val info = withContext(dispatchers.io) { probe.probe(request.source) }
        return withContext(dispatchers.default) {
            val codec = VideoCodecSelector.select(request.allowedCodecs, VideoCodecSelector.hardwareEncoders())
            val encoder = VideoEncoderCatalog.preferred(codec.mimeType)
            val plan = EncoderSizePolicy.plan(
                sourceWidth = info.displayWidth,
                sourceHeight = info.displayHeight,
                shortEdge = request.squareEdge ?: request.preset.shortEdge,
                square = request.squareEdge != null,
                caps = encoder?.let { VideoEncoderCatalog.capabilities(it, codec.mimeType) },
            )
            Setup(info, codec, encoder, plan)
        }
    }

    @Suppress("LongParameterList")
    private suspend fun export(
        request: VideoTranscodeRequest,
        codec: VideoCodec,
        encoder: MediaCodecInfo?,
        width: Int,
        height: Int,
        bitrate: Int,
        info: VideoInfo,
        output: File,
    ): ExportResult = suspendCancellableCoroutine { cont ->
        val encoderFactory = DefaultEncoderFactory.Builder(context)
            .setRequestedVideoEncoderSettings(VideoEncoderSettings.Builder().setBitrate(bitrate).build())
            .setRequestedAudioEncoderSettings(
                AudioEncoderSettings.Builder().setBitrate(request.audioBitrate ?: request.preset.audioBitrate).build(),
            )
            .setEnableFallback(true)
        // Pin the encoder the size was planned for, so the planned size is the encoded size.
        if (encoder != null) {
            encoderFactory.setVideoEncoderSelector { mime ->
                if (mime == codec.mimeType) ImmutableList.of(encoder) else EncoderSelector.DEFAULT.selectEncoderInfos(mime)
            }
        }
        val transformer = Transformer.Builder(context)
            .setVideoMimeType(codec.mimeType)
            .setAudioMimeType(MimeTypes.AUDIO_AAC)
            .setEncoderFactory(encoderFactory.build())
            .setMuxerFactory(InAppMp4Muxer.Factory())
            .addListener(object : Transformer.Listener {
                override fun onCompleted(composition: Composition, exportResult: ExportResult) {
                    active = null
                    if (cont.isActive) cont.resume(exportResult)
                }

                override fun onError(composition: Composition, exportResult: ExportResult, exportException: ExportException) {
                    active = null
                    output.delete()
                    if (cont.isActive) cont.resumeWithException(IOException("video export failed", exportException))
                }
            })
            .build()
        val itemBuilder = MediaItem.Builder().setUri(request.source)
        if (request.clipStartMs > 0 || request.clipEndMs != VideoTranscodeRequest.C_TIME_END) {
            itemBuilder.setClippingConfiguration(clipping(request))
        }
        val needsScale = width != info.displayWidth || height != info.displayHeight
        val layout = if (request.squareEdge != null) Presentation.LAYOUT_SCALE_TO_FIT_WITH_CROP else Presentation.LAYOUT_SCALE_TO_FIT
        val effects = if (needsScale) {
            Effects(emptyList(), listOf(Presentation.createForWidthAndHeight(width, height, layout)))
        } else {
            Effects.EMPTY
        }
        val edited = EditedMediaItem.Builder(itemBuilder.build()).setRemoveAudio(request.mute).setEffects(effects).build()
        active = transformer
        transformer.start(edited, output.absolutePath)
        cont.invokeOnCancellation {
            // Transformer is Looper-bound: cancel on its application thread.
            android.os.Handler(android.os.Looper.getMainLooper()).post {
                transformer.cancel()
                output.delete()
            }
        }
    }

    private fun clipping(request: VideoTranscodeRequest): MediaItem.ClippingConfiguration {
        val b = MediaItem.ClippingConfiguration.Builder().setStartPositionMs(request.clipStartMs)
        if (request.clipEndMs != VideoTranscodeRequest.C_TIME_END) b.setEndPositionMs(request.clipEndMs)
        return b.build()
    }

    private fun ensureFastStart(file: File): Boolean {
        if (IsoBmff.isFastStart(file)) return true
        val tmp = File(file.parentFile, file.name + ".faststart")
        return try {
            Mp4FastStart.rewrite(file, tmp)
            if (!tmp.renameTo(file)) throw IOException("rename failed")
            IsoBmff.isFastStart(file)
        } catch (e: IOException) {
            SafeLogger.w(TAG, e) { "fast-start relocation failed" }
            tmp.delete()
            false
        }
    }

    private companion object {
        const val TAG = "VideoTranscoder"
        const val PROGRESS_POLL_MS = 200L
    }
}
