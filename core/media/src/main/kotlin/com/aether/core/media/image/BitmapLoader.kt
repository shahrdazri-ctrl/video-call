package com.aether.core.media.image

import android.content.ContentResolver
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.net.Uri
import androidx.exifinterface.media.ExifInterface
import java.io.IOException
import java.io.InputStream
import kotlin.math.max
import kotlin.math.roundToInt

/** Pixel dimensions after EXIF orientation is applied. */
data class ImageBounds(val width: Int, val height: Int, val mimeType: String?, val rotationDegrees: Int, val flipHorizontal: Boolean) {
    val orientedWidth: Int get() = if (rotationDegrees % 180 == 0) width else height
    val orientedHeight: Int get() = if (rotationDegrees % 180 == 0) height else width
}

/**
 * Memory-safe image decoding for the outgoing pipeline: reads bounds first, decodes with the largest power-of-two
 * `inSampleSize` that still covers the target, then applies the exact scale and the EXIF orientation in one matrix
 * pass. Works identically on API 26–35 (and on the JVM under Robolectric).
 */
class BitmapLoader(private val open: (Uri) -> InputStream) {
    constructor(resolver: ContentResolver) : this({ uri ->
        resolver.openInputStream(uri) ?: throw IOException("cannot open $uri")
    })

    fun bounds(uri: Uri): ImageBounds {
        val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        open(uri).use { BitmapFactory.decodeStream(it, null, opts) }
        if (opts.outWidth <= 0 || opts.outHeight <= 0) throw IOException("not a decodable image")
        val exif = runCatching { open(uri).use { ExifInterface(it) } }.getOrNull()
        return ImageBounds(
            width = opts.outWidth,
            height = opts.outHeight,
            mimeType = opts.outMimeType,
            rotationDegrees = exif?.rotationDegrees ?: 0,
            flipHorizontal = exif?.isFlipped ?: false,
        )
    }

    /** Decodes [uri] so its oriented longest edge is at most [maxEdge] pixels (never upscales). */
    fun decode(uri: Uri, maxEdge: Int): Bitmap {
        val bounds = bounds(uri)
        val sample = sampleSize(max(bounds.width, bounds.height), maxEdge)
        val opts = BitmapFactory.Options().apply {
            inSampleSize = sample
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        val decoded = open(uri).use { BitmapFactory.decodeStream(it, null, opts) } ?: throw IOException("decode failed")
        return orientAndScale(decoded, bounds, maxEdge)
    }

    companion object {
        /** Largest power of two such that the sampled longest edge still covers [maxEdge]. */
        fun sampleSize(longestEdge: Int, maxEdge: Int): Int {
            var sample = 1
            while (longestEdge / (sample * 2) >= maxEdge) sample *= 2
            return sample
        }

        fun orientAndScale(source: Bitmap, bounds: ImageBounds, maxEdge: Int): Bitmap {
            val longest = max(source.width, source.height)
            val scale = if (longest > maxEdge) maxEdge.toFloat() / longest else 1f
            if (scale == 1f && bounds.rotationDegrees == 0 && !bounds.flipHorizontal) return source
            val matrix = Matrix().apply {
                if (scale != 1f) postScale(scale, scale)
                if (bounds.flipHorizontal) postScale(-1f, 1f)
                if (bounds.rotationDegrees != 0) postRotate(bounds.rotationDegrees.toFloat())
            }
            val out = Bitmap.createBitmap(source, 0, 0, source.width, source.height, matrix, true)
            if (out !== source) source.recycle()
            return out
        }

        fun scaledSize(width: Int, height: Int, maxEdge: Int): Pair<Int, Int> {
            val longest = max(width, height)
            if (longest <= maxEdge) return width to height
            val s = maxEdge.toDouble() / longest
            return max(1, (width * s).roundToInt()) to max(1, (height * s).roundToInt())
        }
    }
}
