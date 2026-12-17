package com.aether.core.media.pipeline

import android.content.Context
import android.net.Uri
import com.aether.core.common.dispatchers.AetherDispatchers
import com.aether.core.common.log.SafeLogger
import com.aether.core.media.image.BitmapLoader
import com.aether.core.media.thumbhash.ThumbHashGenerator
import com.aether.core.media.video.VideoProbe
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.IOException
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.withContext

/** Instant placeholder facts for an outgoing item: ThumbHash plus display geometry. */
class MediaPlaceholder(val thumbHash: ByteArray, val width: Int, val height: Int, val durationMs: Long)

/**
 * Phase 121 — every outgoing visual attachment gets a ~25-byte ThumbHash before upload, so recipients on 2G render
 * a color-accurate placeholder with zero extra requests (it rides inside the E2EE `MediaAttachment`).
 *
 * The pipeline decodes a ≤ 100 px rendition directly (sampled decode for images, scaled frame for videos), so the
 * ThumbHash costs a few milliseconds regardless of the original resolution. All work runs on the default dispatcher.
 */
@Singleton
class OutgoingMediaPipeline @Inject constructor(
    @ApplicationContext private val context: Context,
    private val dispatchers: AetherDispatchers,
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
