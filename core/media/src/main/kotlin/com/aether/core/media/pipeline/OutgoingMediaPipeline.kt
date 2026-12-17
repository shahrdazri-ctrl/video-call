package com.aether.core.media.pipeline

import android.content.Context
import android.net.Uri
import com.aether.core.common.dispatchers.AetherDispatchers
import com.aether.core.common.log.SafeLogger
import com.aether.core.media.image.BitmapLoader
import com.aether.core.media.image.ImageSendQuality
import com.aether.core.media.image.ImageTier
import com.aether.core.media.image.ImageTranscoder
import com.aether.core.media.image.TranscodedImage
import com.aether.core.media.thumbhash.ThumbHashGenerator
import com.aether.core.media.video.TranscodedVideo
import com.aether.core.media.video.VideoProbe
import com.aether.core.media.video.VideoTranscodeRequest
import com.aether.core.media.video.VideoTranscoder
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.IOException
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.withContext

/** An image ready for upload: the main rendition, its 2G micro-preview and the ThumbHash placeholder. */
class PreparedImage(val main: TranscodedImage, val microPreview: TranscodedImage, val placeholder: MediaPlaceholder)

/** A video ready for upload: the fast-start MP4 plus its first-frame ThumbHash. */
class PreparedVideo(val video: TranscodedVideo, val placeholder: MediaPlaceholder)

/** Instant placeholder facts for an outgoing item: ThumbHash plus display geometry. */
class MediaPlaceholder(val thumbHash: ByteArray, val width: Int, val height: Int, val durationMs: Long)

/**
 * Phase 121 — every outgoing visual attachment gets a ~25-byte ThumbHash before upload, so recipients on 2G render
 * a color-accurate placeholder with zero extra requests (it rides inside the E2EE `MediaAttachment`).
 *
 * The pipeline decodes a ≤ 100 px rendition directly (sampled decode for images, scaled frame for videos), so the
 * ThumbHash costs a few milliseconds regardless of the original resolution. All work runs on the default dispatcher.
 * Later stages transcode (Phases 122/123) and hand the result to the resumable uploader (Phase 124).
 */
@Singleton
class OutgoingMediaPipeline @Inject constructor(
    @ApplicationContext private val context: Context,
    private val dispatchers: AetherDispatchers,
    private val images: ImageTranscoder,
    private val videoTranscoder: VideoTranscoder,
) {
    private val bitmaps = BitmapLoader(context.contentResolver)
    private val videos = VideoProbe(context)

    suspend fun placeholder(uri: Uri, kind: MediaKind): MediaPlaceholder? = withContext(dispatchers.default) {
        try {
            when (kind) {
                MediaKind.IMAGE, MediaKind.STICKER, MediaKind.GIF -> imagePlaceholder(uri)
                MediaKind.VIDEO, MediaKind.VIDEO_CIRCLE -> videoPlaceholder(uri)
                MediaKind.VOICE_NOTE, MediaKind.AUDIO, MediaKind.FILE -> null
            }
        } catch (e: IOException) {
            SafeLogger.w(TAG, e) { "placeholder unavailable for $kind" }
            null
        }
    }

    /**
     * Phase 122 — transcodes a gallery image for sending: [ImageSendQuality.STANDARD] → < 120 KB 1600 px,
     * [ImageSendQuality.HD] → ≤ 1.8 MB 2560 px, [ImageSendQuality.ORIGINAL] → untouched bytes. A < 10 KB 320 px
     * micro-preview is always produced for `SURVIVAL_2G` tap-to-peek.
     */
    suspend fun prepareImage(uri: Uri, quality: ImageSendQuality, mimeType: String? = null): PreparedImage {
        val placeholder = withContext(dispatchers.default) { imagePlaceholder(uri) }
        val main = when (quality) {
            ImageSendQuality.STANDARD -> images.transcode(uri, ImageTier.STANDARD)
            ImageSendQuality.HD -> images.transcode(uri, ImageTier.HD)
            ImageSendQuality.ORIGINAL -> images.original(uri, mimeType)
        }
        val micro = images.transcode(uri, ImageTier.MICRO)
        return PreparedImage(main, micro, placeholder)
    }

    /** Phase 123 — transcodes a video with the chosen preset; the ThumbHash comes from the first output frame. */
    suspend fun prepareVideo(request: VideoTranscodeRequest): PreparedVideo {
        val video = videoTranscoder.transcode(request)
        val placeholder = withContext(dispatchers.default) { videoPlaceholder(android.net.Uri.fromFile(video.file)) }
        return PreparedVideo(video, placeholder)
    }

    private fun imagePlaceholder(uri: Uri): MediaPlaceholder {
        val bounds = bitmaps.bounds(uri)
        val small = bitmaps.decode(uri, THUMB_DECODE_EDGE)
        try {
            return MediaPlaceholder(ThumbHashGenerator.fromBitmap(small), bounds.orientedWidth, bounds.orientedHeight, 0)
        } finally {
            small.recycle()
        }
    }

    private fun videoPlaceholder(uri: Uri): MediaPlaceholder {
        val info = videos.probe(uri)
        val frame = videos.frame(uri, 0, THUMB_DECODE_EDGE) ?: throw IOException("no frame")
        try {
            return MediaPlaceholder(ThumbHashGenerator.fromBitmap(frame), info.displayWidth, info.displayHeight, info.durationMs)
        } finally {
            frame.recycle()
        }
    }

    private companion object {
        const val TAG = "OutgoingMedia"

        /** Decode slightly above 100 px so the final bilinear downscale averages neighbouring pixels. */
        const val THUMB_DECODE_EDGE = 200
    }
}
