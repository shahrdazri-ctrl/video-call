package com.aether.core.designsystem.placeholder

import androidx.compose.runtime.Immutable
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min

/**
 * Pure-Kotlin ThumbHash decoder, a faithful port of the reference implementation by Evan Wallace
 * (https://github.com/evanw/thumbhash, MIT License; license text shipped in `assets/licenses/ThumbHash-MIT.txt`).
 *
 * Differences from the reference are performance-only: cosine tables are computed once per row/column instead of
 * once per pixel, which yields bit-identical coefficients and keeps a 32×32 decode well under half a millisecond.
 */
object ThumbHash {
    private const val MAX_SIZE = 32.0
    private const val MIN_HEADER_BYTES = 5

    /** Decoded image: non-premultiplied RGBA bytes, row-major. */
    @Immutable
    class Image(val width: Int, val height: Int, val rgba: ByteArray) {
        /** Pixels as non-premultiplied ARGB ints (the layout `Bitmap.createBitmap(int[], …)` expects). */
        fun toArgb(): IntArray = IntArray(width * height) { i ->
            val o = i * 4
            ((rgba[o + 3].toInt() and 0xFF) shl 24) or
                ((rgba[o].toInt() and 0xFF) shl 16) or
                ((rgba[o + 1].toInt() and 0xFF) shl 8) or
                (rgba[o + 2].toInt() and 0xFF)
        }
    }

    /** Average color, each channel in [0, 1], RGB not premultiplied. */
    @Immutable
    data class Rgba(val r: Float, val g: Float, val b: Float, val a: Float)

    private class Header(hash: ByteArray) {
        val header24 = hash.u(0) or (hash.u(1) shl 8) or (hash.u(2) shl 16)
        val header16 = hash.u(3) or (hash.u(4) shl 8)
        val lDc = (header24 and 63) / 63.0
        val pDc = ((header24 shr 6) and 63) / 31.5 - 1
        val qDc = ((header24 shr 12) and 63) / 31.5 - 1
        val lScale = ((header24 shr 18) and 31) / 31.0
        val hasAlpha = (header24 shr 23) != 0
        val pScale = ((header16 shr 3) and 63) / 63.0
        val qScale = ((header16 shr 9) and 63) / 63.0
        val isLandscape = (header16 shr 15) != 0
        val lx = max(3, if (isLandscape) (if (hasAlpha) 5 else 7) else header16 and 7)
        val ly = max(3, if (isLandscape) header16 and 7 else (if (hasAlpha) 5 else 7))
    }

    fun approximateAspectRatio(hash: ByteArray): Float {
        requireHeader(hash)
        val header = hash.u(3)
        val hasAlpha = hash.u(2) and 0x80 != 0
        val isLandscape = hash.u(4) and 0x80 != 0
        val lx = if (isLandscape) (if (hasAlpha) 5 else 7) else header and 7
        val ly = if (isLandscape) header and 7 else (if (hasAlpha) 5 else 7)
        require(ly != 0) { "Malformed ThumbHash: zero height factor" }
        return lx.toFloat() / ly
    }

    fun averageColor(hash: ByteArray): Rgba {
        requireHeader(hash)
        val h = Header(hash)
        val a = if (h.hasAlpha) {
            require(hash.size > MIN_HEADER_BYTES) { "Malformed ThumbHash: missing alpha header" }
            (hash.u(5) and 15) / 15.0
        } else {
            1.0
        }
        val b = h.lDc - 2.0 / 3.0 * h.pDc
        val r = (3 * h.lDc - b + h.qDc) / 2
        val g = r - h.qDc
        return Rgba(r.clamp01().toFloat(), g.clamp01().toFloat(), b.clamp01().toFloat(), a.toFloat())
    }

    fun decode(hash: ByteArray): Image {
        requireHeader(hash)
        val h = Header(hash)
        if (h.hasAlpha) require(hash.size > MIN_HEADER_BYTES) { "Malformed ThumbHash: missing alpha header" }
        val aDc = if (h.hasAlpha) (hash.u(5) and 15) / 15.0 else 1.0
        val aScale = if (h.hasAlpha) (hash.u(5) shr 4) / 15.0 else 0.0

        val reader = AcReader(hash, if (h.hasAlpha) 6 else 5)
        val lAc = reader.channel(h.lx, h.ly, h.lScale)
        val pAc = reader.channel(3, 3, h.pScale * 1.25)
        val qAc = reader.channel(3, 3, h.qScale * 1.25)
        val aAc = if (h.hasAlpha) reader.channel(5, 5, aScale) else DoubleArray(0)

        val ratio = approximateAspectRatio(hash)
        val w = (if (ratio > 1) MAX_SIZE else MAX_SIZE * ratio).roundHalfUp()
        val ht = (if (ratio > 1) MAX_SIZE / ratio else MAX_SIZE).roundHalfUp()
        val nx = max(h.lx, if (h.hasAlpha) 5 else 3)
        val ny = max(h.ly, if (h.hasAlpha) 5 else 3)
        val fxTable = Array(w) { x -> DoubleArray(nx) { cx -> cos(PI / w * (x + 0.5) * cx) } }
        val fyTable = Array(ht) { y -> DoubleArray(ny) { cy -> cos(PI / ht * (y + 0.5) * cy) } }
        val rgba = ByteArray(w * ht * 4)
        var i = 0
        for (y in 0 until ht) {
            val fy = fyTable[y]
            for (x in 0 until w) {
                val fx = fxTable[x]
                var l = h.lDc
                var p = h.pDc
                var q = h.qDc
                var a = aDc

                var j = 0
                for (cy in 0 until h.ly) {
                    val fy2 = fy[cy] * 2
                    var cx = if (cy > 0) 0 else 1
                    while (cx * h.ly < h.lx * (h.ly - cy)) {
                        l += lAc[j++] * fx[cx] * fy2
                        cx++
                    }
                }
                j = 0
                for (cy in 0 until 3) {
                    val fy2 = fy[cy] * 2
                    var cx = if (cy > 0) 0 else 1
                    while (cx < 3 - cy) {
                        val f = fx[cx] * fy2
                        p += pAc[j] * f
                        q += qAc[j] * f
                        j++
                        cx++
                    }
                }
                if (h.hasAlpha) {
                    j = 0
                    for (cy in 0 until 5) {
                        val fy2 = fy[cy] * 2
                        var cx = if (cy > 0) 0 else 1
                        while (cx < 5 - cy) {
                            a += aAc[j++] * fx[cx] * fy2
                            cx++
                        }
                    }
                }

                val b = l - 2.0 / 3.0 * p
                val r = (3 * l - b + q) / 2
                val g = r - q
                rgba[i] = r.toChannel()
                rgba[i + 1] = g.toChannel()
                rgba[i + 2] = b.toChannel()
                rgba[i + 3] = a.toChannel()
                i += 4
            }
        }
        return Image(w, ht, rgba)
    }

    /** Sequential nibble reader for AC coefficients. */
    private class AcReader(private val hash: ByteArray, private val start: Int) {
        private var index = 0

        fun channel(nx: Int, ny: Int, scale: Double): DoubleArray {
            val out = ArrayList<Double>()
            for (cy in 0 until ny) {
                var cx = if (cy > 0) 0 else 1
                while (cx * ny < nx * (ny - cy)) {
                    val byteIndex = start + (index shr 1)
                    require(byteIndex < hash.size) { "Malformed ThumbHash: truncated AC data" }
                    val nibble = (hash.u(byteIndex) shr ((index and 1) shl 2)) and 15
                    out += (nibble / 7.5 - 1) * scale
                    index++
                    cx++
                }
            }
            return out.toDoubleArray()
        }
    }

    private fun requireHeader(hash: ByteArray) = require(hash.size >= MIN_HEADER_BYTES) { "ThumbHash needs at least 5 bytes" }

    private fun ByteArray.u(index: Int): Int = this[index].toInt() and 0xFF

    private fun Double.clamp01(): Double = max(0.0, min(1.0, this))

    /** Matches a JS `Uint8Array` store: clamp, then truncate toward zero. */
    private fun Double.toChannel(): Byte = max(0.0, 255 * min(1.0, this)).toInt().toByte()

    /** Matches JS `Math.round` for the positive values used here. */
    private fun Double.roundHalfUp(): Int = floor(this + 0.5).toInt()
}
