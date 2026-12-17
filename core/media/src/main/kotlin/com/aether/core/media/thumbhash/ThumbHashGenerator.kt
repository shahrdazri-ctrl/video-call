package com.aether.core.media.thumbhash

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import androidx.core.graphics.createBitmap
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Bridges Android bitmaps (photos, video frames, camera captures) to [ThumbHashEncoder]: downsamples to at most
 * 100×100 with bilinear filtering, unpacks non-premultiplied ARGB to RGBA bytes, then encodes.
 *
 * All work is CPU-bound and allocation-light; call it from a background dispatcher.
 */
object ThumbHashGenerator {
    /** Size the encoder input so its longest edge is [ThumbHashEncoder.MAX_DIMENSION] (or smaller for tiny images). */
    fun targetSize(width: Int, height: Int): Pair<Int, Int> {
        require(width > 0 && height > 0) { "empty image" }
        val longest = max(width, height)
        if (longest <= ThumbHashEncoder.MAX_DIMENSION) return width to height
        val scale = ThumbHashEncoder.MAX_DIMENSION.toDouble() / longest
        return max(1, (width * scale).roundToInt()) to max(1, (height * scale).roundToInt())
    }

    fun fromBitmap(bitmap: Bitmap): ByteArray {
        val (w, h) = targetSize(bitmap.width, bitmap.height)
        val small = if (w == bitmap.width && h == bitmap.height && bitmap.config == Bitmap.Config.ARGB_8888) {
            bitmap
        } else {
            scale(bitmap, w, h)
        }
        try {
            return ThumbHashEncoder.encode(w, h, argbToRgba(small))
        } finally {
            if (small !== bitmap) small.recycle()
        }
    }

    /** Unpacks a bitmap's (non-premultiplied) ARGB pixels into RGBA bytes. */
    fun argbToRgba(bitmap: Bitmap): ByteArray {
        val w = bitmap.width
        val h = bitmap.height
        val pixels = IntArray(w * h)
        bitmap.getPixels(pixels, 0, w, 0, 0, w, h)
        return argbToRgba(pixels)
    }

    fun argbToRgba(pixels: IntArray): ByteArray {
        val out = ByteArray(pixels.size * 4)
        var o = 0
        for (c in pixels) {
            out[o] = (c shr 16).toByte()
            out[o + 1] = (c shr 8).toByte()
            out[o + 2] = c.toByte()
            out[o + 3] = (c ushr 24).toByte()
            o += 4
        }
        return out
    }

    private fun scale(source: Bitmap, w: Int, h: Int): Bitmap {
        val out = createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val paint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.DITHER_FLAG)
        Canvas(out).drawBitmap(source, Rect(0, 0, source.width, source.height), Rect(0, 0, w, h), paint)
        return out
    }
}
