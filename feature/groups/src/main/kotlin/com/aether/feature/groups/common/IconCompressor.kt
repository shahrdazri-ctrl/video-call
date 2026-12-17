package com.aether.feature.groups.common

import android.content.ContentResolver
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.net.Uri
import androidx.exifinterface.media.ExifInterface
import com.aether.core.sync.groups.GroupLimits
import java.io.ByteArrayOutputStream
import java.io.IOException
import kotlin.math.max
import kotlin.math.min

/**
 * Turns a picked photo into a group icon: EXIF-rotated, center-cropped square, [SIZE] px, JPEG re-encoded with
 * decreasing quality until it fits [GroupLimits.MAX_AVATAR_BYTES] (the icon travels inline inside E2EE group events).
 * Blocking: call from an I/O dispatcher.
 */
object IconCompressor {
    const val SIZE = 256
    private const val START_QUALITY = 88
    private const val MIN_QUALITY = 40
    private const val QUALITY_STEP = 8

    fun compress(resolver: ContentResolver, uri: Uri): ByteArray {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) } ?: throw IOException("cannot open image")
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) throw IOException("not an image")
        val options = BitmapFactory.Options().apply { inSampleSize = sampleSize(bounds.outWidth, bounds.outHeight, SIZE) }
        val decoded = resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, options) }
            ?: throw IOException("decode failed")
        val rotation = resolver.openInputStream(uri)?.use { ExifInterface(it).rotationDegrees } ?: 0
        val square = squareCrop(decoded, rotation, SIZE)
        if (square !== decoded) decoded.recycle()
        try {
            return encode(square)
        } finally {
            square.recycle()
        }
    }

    /** Largest power-of-two subsampling that keeps the short edge ≥ [target]. */
    fun sampleSize(width: Int, height: Int, target: Int): Int {
        var sample = 1
        while (min(width, height) / (sample * 2) >= target) sample *= 2
        return sample
    }

    /** Center square crop rectangle (x, y, side) for a [width]×[height] image. */
    fun cropRect(width: Int, height: Int): Triple<Int, Int, Int> {
        val side = min(width, height)
        return Triple((width - side) / 2, (height - side) / 2, side)
    }

    private fun squareCrop(source: Bitmap, rotation: Int, size: Int): Bitmap {
        val (x, y, side) = cropRect(source.width, source.height)
        val scale = size.toFloat() / max(side, 1)
        val matrix = Matrix().apply {
            postScale(scale, scale)
            if (rotation != 0) postRotate(rotation.toFloat())
        }
        return Bitmap.createBitmap(source, x, y, side, side, matrix, true)
    }

    private fun encode(bitmap: Bitmap): ByteArray {
        var quality = START_QUALITY
        while (true) {
            val out = ByteArrayOutputStream()
            bitmap.compress(Bitmap.CompressFormat.JPEG, quality, out)
            val bytes = out.toByteArray()
            if (bytes.size <= GroupLimits.MAX_AVATAR_BYTES || quality <= MIN_QUALITY) {
                if (bytes.size > GroupLimits.MAX_AVATAR_BYTES) throw IOException("icon too large")
                return bytes
            }
            quality -= QUALITY_STEP
        }
    }
}
