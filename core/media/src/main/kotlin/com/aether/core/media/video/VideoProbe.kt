package com.aether.core.media.video

import android.content.Context
import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import com.aether.core.media.image.BitmapLoader
import java.io.IOException

/** Container-level facts about a video, with display (rotated) dimensions. */
data class VideoInfo(
    val width: Int,
    val height: Int,
    val rotationDegrees: Int,
    val durationMs: Long,
    val bitrate: Int,
    val hasAudio: Boolean,
    val mimeType: String?,
) {
    val displayWidth: Int get() = if (rotationDegrees % 180 == 0) width else height
    val displayHeight: Int get() = if (rotationDegrees % 180 == 0) height else width
}

/** Thin, leak-safe wrapper over [MediaMetadataRetriever] (always released, even on failure). */
class VideoProbe(private val context: Context) {
    fun probe(uri: Uri): VideoInfo = withRetriever(uri) { r ->
        val width = r.int(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)
        val height = r.int(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)
        if (width <= 0 || height <= 0) throw IOException("no video track")
        VideoInfo(
            width = width,
            height = height,
            rotationDegrees = r.int(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION),
            durationMs = r.long(MediaMetadataRetriever.METADATA_KEY_DURATION),
            bitrate = r.int(MediaMetadataRetriever.METADATA_KEY_BITRATE),
            hasAudio = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_HAS_AUDIO) == "yes",
            mimeType = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_MIMETYPE),
        )
    }

    /** A frame near [timeUs] whose longest edge is at most [maxEdge] (null if the decoder yields nothing). */
    fun frame(uri: Uri, timeUs: Long, maxEdge: Int): Bitmap? = withRetriever(uri) { r -> r.frameAt(timeUs, maxEdge) }

    /** [count] evenly spaced frames across the video (filmstrips); one retriever session for all frames. */
    fun frames(uri: Uri, count: Int, maxEdge: Int): List<Bitmap?> = withRetriever(uri) { r ->
        val durationUs = r.long(MediaMetadataRetriever.METADATA_KEY_DURATION) * 1000
        List(count) { i ->
            val t = if (count <= 1) 0L else durationUs * i / (count - 1).coerceAtLeast(1)
            r.frameAt(t.coerceAtMost((durationUs - 1).coerceAtLeast(0)), maxEdge)
        }
    }

    private fun MediaMetadataRetriever.frameAt(timeUs: Long, maxEdge: Int): Bitmap? {
        val w = int(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)
        val h = int(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)
        val option = MediaMetadataRetriever.OPTION_CLOSEST_SYNC
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1 && w > 0 && h > 0) {
            val rotation = int(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)
            val (dw, dh) = if (rotation % 180 == 0) w to h else h to w
            val (tw, th) = BitmapLoader.scaledSize(dw, dh, maxEdge)
            getScaledFrameAtTime(timeUs, option, tw, th)
        } else {
            getFrameAtTime(timeUs, option)?.let { full ->
                val (tw, th) = BitmapLoader.scaledSize(full.width, full.height, maxEdge)
                if (tw == full.width) full else Bitmap.createScaledBitmap(full, tw, th, true).also { full.recycle() }
            }
        }
    }

    private inline fun <T> withRetriever(uri: Uri, block: (MediaMetadataRetriever) -> T): T {
        val r = MediaMetadataRetriever()
        try {
            r.setDataSource(context, uri)
            return block(r)
        } catch (e: RuntimeException) {
            throw IOException("unreadable video", e)
        } finally {
            r.release()
        }
    }

    private fun MediaMetadataRetriever.int(key: Int): Int = extractMetadata(key)?.toIntOrNull() ?: 0

    private fun MediaMetadataRetriever.long(key: Int): Long = extractMetadata(key)?.toLongOrNull() ?: 0L
}
