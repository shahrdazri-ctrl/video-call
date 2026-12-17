package com.aether.core.media.trim

import android.content.Context
import android.graphics.Bitmap
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.net.Uri
import com.aether.core.common.dispatchers.AetherDispatchers
import com.aether.core.common.log.SafeLogger
import com.aether.core.media.pipeline.OutgoingMediaPipeline
import com.aether.core.media.pipeline.PreparedVideo
import com.aether.core.media.storage.MediaWorkspace
import com.aether.core.media.video.AnimatedWebpWriter
import com.aether.core.media.video.GifEncoder
import com.aether.core.media.video.VideoInfo
import com.aether.core.media.video.VideoPreset
import com.aether.core.media.video.VideoProbe
import com.aether.core.media.video.VideoTranscodeRequest
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import java.io.IOException
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.coroutines.coroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

/** Result of a trim: a transcoded clip, or an animated image file. */
sealed interface TrimResult {
    class Video(val prepared: PreparedVideo) : TrimResult

    class Animation(val file: File, val mimeType: String, val width: Int, val height: Int, val frameCount: Int) : TrimResult
}

/**
 * Phase 133 — trimming backend: video facts + frame rate, filmstrip thumbnails, frame-accurate clip export through
 * Media3 Transformer (re-encode, so cuts land on the exact frame rather than the previous key frame), optional mute,
 * and conversion of the selected range into a looping GIF or animated WebP.
 */
@Singleton
class VideoTrimmer @Inject constructor(
    @ApplicationContext private val context: Context,
    private val pipeline: OutgoingMediaPipeline,
    private val workspace: MediaWorkspace,
    private val dispatchers: AetherDispatchers,
) {
    private val probe = VideoProbe(context)

    suspend fun info(uri: Uri): VideoInfo = withContext(dispatchers.io) { probe.probe(uri) }

    /** Frame rate from the video track (30 if the container does not say). */
    suspend fun frameRate(uri: Uri): Float = withContext(dispatchers.io) {
        val extractor = MediaExtractor()
        try {
            extractor.setDataSource(context, uri, null)
            val format = (0 until extractor.trackCount).map(extractor::getTrackFormat)
                .firstOrNull { it.getString(MediaFormat.KEY_MIME)?.startsWith("video/") == true }
            format?.takeIf { it.containsKey(MediaFormat.KEY_FRAME_RATE) }?.let(::readFrameRate)?.takeIf { it > 0 } ?: DEFAULT_FPS
        } catch (e: IOException) {
            SafeLogger.w(TAG, e) { "frame rate unavailable" }
            DEFAULT_FPS
        } finally {
            extractor.release()
        }
    }

    /** KEY_FRAME_RATE is an Integer in most containers but a Float in some (e.g. variable-rate MP4s). */
    private fun readFrameRate(format: MediaFormat): Float = try {
        format.getInteger(MediaFormat.KEY_FRAME_RATE).toFloat()
    } catch (e: ClassCastException) {
        SafeLogger.d(TAG) { "float frame rate (${e.javaClass.simpleName})" }
        format.getFloat(MediaFormat.KEY_FRAME_RATE)
    }

    suspend fun filmstrip(uri: Uri, count: Int, maxEdge: Int = FILMSTRIP_EDGE): List<Bitmap?> =
        withContext(dispatchers.io) { probe.frames(uri, count, maxEdge) }

    suspend fun export(uri: Uri, range: TrimRange, output: TrimOutput, mute: Boolean, preset: VideoPreset): TrimResult =
        when (output) {
            TrimOutput.VIDEO -> TrimResult.Video(
                pipeline.prepareVideo(
                    VideoTranscodeRequest(
                        source = uri,
                        preset = preset,
                        clipStartMs = range.startMs,
                        clipEndMs = range.endMs,
                        mute = mute,
                    ),
                ),
            )
            TrimOutput.GIF, TrimOutput.WEBP -> animate(uri, range, output)
        }

    private suspend fun animate(uri: Uri, range: TrimRange, output: TrimOutput): TrimResult.Animation =
        withContext(dispatchers.default) {
            val info = probe.probe(uri)
            val edge = if (output == TrimOutput.GIF) TrimEstimator.GIF_EDGE else TrimEstimator.WEBP_EDGE
            val (w, h) = TrimEstimator.animatedSize(info.displayWidth, info.displayHeight, edge)
            val count = TrimEstimator.frameCount(range)
            val delayMs = (range.lengthMs / count).toInt()
            val ext = if (output == TrimOutput.GIF) "gif" else "webp"
            val file = workspace.newOutgoingFile(ext)
            try {
                file.outputStream().buffered().use { out ->
                    val gif = if (output == TrimOutput.GIF) GifEncoder(w, h, out) else null
                    val webp = if (output == TrimOutput.WEBP) AnimatedWebpWriter(w, h) else null
                    forEachFrame(uri, range, count, w, h) { frame ->
                        gif?.addFrame(frame, delayMs)
                        webp?.addFrame(frame, delayMs)
                    }
                    gif?.finish()
                    webp?.writeTo(out)
                }
            } catch (e: IOException) {
                file.delete()
                throw e
            }
            TrimResult.Animation(file, if (output == TrimOutput.GIF) "image/gif" else "image/webp", w, h, count)
        }

    private suspend fun forEachFrame(uri: Uri, range: TrimRange, count: Int, w: Int, h: Int, onFrame: (Bitmap) -> Unit) {
        val r = MediaMetadataRetriever()
        try {
            r.setDataSource(context, uri)
            for (i in 0 until count) {
                coroutineContext.ensureActive()
                val tUs = (range.startMs + range.lengthMs * i / count) * US_PER_MS
                val raw = r.getFrameAtTime(tUs, MediaMetadataRetriever.OPTION_CLOSEST) ?: continue
                val scaled = Bitmap.createScaledBitmap(raw, w, h, true)
                if (scaled !== raw) raw.recycle()
                onFrame(scaled)
                scaled.recycle()
            }
        } catch (e: RuntimeException) {
            throw IOException("frame extraction failed", e)
        } finally {
            r.release()
        }
    }

    private companion object {
        const val TAG = "VideoTrimmer"
        const val DEFAULT_FPS = 30f
        const val FILMSTRIP_EDGE = 160
        const val US_PER_MS = 1000L
    }
}
