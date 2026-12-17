package com.aether.core.media.image

import android.graphics.Bitmap
import android.media.Image

/** ARGB → YUV 4:2:0 (BT.601 limited range) conversion into a codec input [Image], honoring plane strides. */
object YuvConverter {
    fun writeBitmap(bitmap: Bitmap, w: Int, h: Int, image: Image) {
        val argb = IntArray(w * h)
        bitmap.getPixels(argb, 0, w, 0, 0, w, h)
        val planes = image.planes
        val y = planes[0]
        val u = planes[1]
        val v = planes[2]
        val yBuf = y.buffer
        for (row in 0 until h) {
            for (col in 0 until w) {
                val c = argb[row * w + col]
                yBuf.put(row * y.rowStride + col * y.pixelStride, luma(c).toByte())
            }
        }
        val uBuf = u.buffer
        val vBuf = v.buffer
        for (row in 0 until h / 2) {
            for (col in 0 until w / 2) {
                // Average the 2×2 block for chroma.
                var r = 0
                var g = 0
                var b = 0
                for (dy in 0..1) {
                    for (dx in 0..1) {
                        val c = argb[(row * 2 + dy) * w + col * 2 + dx]
                        r += (c shr 16) and 0xFF
                        g += (c shr 8) and 0xFF
                        b += c and 0xFF
                    }
                }
                r /= 4
                g /= 4
                b /= 4
                uBuf.put(row * u.rowStride + col * u.pixelStride, cb(r, g, b).toByte())
                vBuf.put(row * v.rowStride + col * v.pixelStride, cr(r, g, b).toByte())
            }
        }
    }

    fun luma(argb: Int): Int {
        val r = (argb shr 16) and 0xFF
        val g = (argb shr 8) and 0xFF
        val b = argb and 0xFF
        return clamp(((66 * r + 129 * g + 25 * b + 128) shr 8) + 16)
    }

    fun cb(r: Int, g: Int, b: Int): Int = clamp(((-38 * r - 74 * g + 112 * b + 128) shr 8) + 128)

    fun cr(r: Int, g: Int, b: Int): Int = clamp(((112 * r - 94 * g - 18 * b + 128) shr 8) + 128)

    private fun clamp(v: Int): Int = v.coerceIn(0, 255)
}
