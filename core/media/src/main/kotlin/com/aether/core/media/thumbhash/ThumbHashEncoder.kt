package com.aether.core.media.thumbhash

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.max

/**
 * Pure-Kotlin ThumbHash encoder — a faithful port of `rgbaToThumbHash` from the reference implementation by
 * Evan Wallace (https://github.com/evanw/thumbhash, MIT License; license text ships in `:core:designsystem`
 * `assets/licenses/ThumbHash-MIT.txt`). The decoder lives in `com.aether.core.designsystem.placeholder.ThumbHash`.
 *
 * Output is byte-identical to the reference. The only differences are performance-only: the DCT basis is evaluated
 * from precomputed cosine tables and shared by all channels, which keeps a
 * 100×100 encode around a millisecond on a mid-range phone.
 */
object ThumbHashEncoder {
    /** The reference refuses larger inputs: bigger images add cost but no information at this resolution. */
    const val MAX_DIMENSION = 100

    /**
     * Encodes non-premultiplied RGBA bytes (row-major, 4 bytes per pixel).
     * @return a 5..25 byte ThumbHash (typically ~25 bytes).
     */
    fun encode(width: Int, height: Int, rgba: ByteArray): ByteArray {
        require(width in 1..MAX_DIMENSION && height in 1..MAX_DIMENSION) { "${width}x$height doesn't fit in 100x100" }
        require(rgba.size >= width * height * 4) { "rgba buffer too small" }
        val n = width * height
        var avgR = 0.0
        var avgG = 0.0
        var avgB = 0.0
        var avgA = 0.0
        var j = 0
        for (i in 0 until n) {
            val alpha = rgba.u(j + 3) / 255.0
            avgR += alpha / 255.0 * rgba.u(j)
            avgG += alpha / 255.0 * rgba.u(j + 1)
            avgB += alpha / 255.0 * rgba.u(j + 2)
            avgA += alpha
            j += 4
        }
        if (avgA > 0) {
            avgR /= avgA
            avgG /= avgA
            avgB /= avgA
        }

        val hasAlpha = avgA < n
        val lLimit = if (hasAlpha) 5 else 7
        val maxWh = max(width, height)
        val lx = max(1, jsRound(lLimit.toDouble() * width / maxWh))
        val ly = max(1, jsRound(lLimit.toDouble() * height / maxWh))
        val l = DoubleArray(n)
        val p = DoubleArray(n)
        val q = DoubleArray(n)
        val a = DoubleArray(n)

        j = 0
        for (i in 0 until n) {
            val alpha = rgba.u(j + 3) / 255.0
            val r = avgR * (1 - alpha) + alpha / 255.0 * rgba.u(j)
            val g = avgG * (1 - alpha) + alpha / 255.0 * rgba.u(j + 1)
            val b = avgB * (1 - alpha) + alpha / 255.0 * rgba.u(j + 2)
            l[i] = (r + g + b) / 3
            p[i] = (r + g) / 2 - b
            q[i] = r - g
            a[i] = alpha
            j += 4
        }

        val basis = Basis(width, height, max(max(3, lx), if (hasAlpha) 5 else 3), max(max(3, ly), if (hasAlpha) 5 else 3))
        val lCh = basis.encodeChannel(l, max(3, lx), max(3, ly))
        val pCh = basis.encodeChannel(p, 3, 3)
        val qCh = basis.encodeChannel(q, 3, 3)
        val aCh = if (hasAlpha) basis.encodeChannel(a, 5, 5) else null

        val isLandscape = width > height
        val header24 = jsRound(63 * lCh.dc) or
            (jsRound(31.5 + 31.5 * pCh.dc) shl 6) or
            (jsRound(31.5 + 31.5 * qCh.dc) shl 12) or
            (jsRound(31 * lCh.scale) shl 18) or
            ((if (hasAlpha) 1 else 0) shl 23)
        val header16 = (if (isLandscape) ly else lx) or
            (jsRound(63 * pCh.scale) shl 3) or
            (jsRound(63 * qCh.scale) shl 9) or
            ((if (isLandscape) 1 else 0) shl 15)
        val acStart = if (hasAlpha) 6 else 5
        val channels = listOfNotNull(lCh, pCh, qCh, aCh)
        val acCount = channels.sumOf { it.ac.size }
        val hash = ByteArray(acStart + (acCount + 1) / 2)
        hash[0] = (header24 and 255).toByte()
        hash[1] = ((header24 shr 8) and 255).toByte()
        hash[2] = (header24 shr 16).toByte()
        hash[3] = (header16 and 255).toByte()
        hash[4] = (header16 shr 8).toByte()
        if (aCh != null) hash[5] = (jsRound(15 * aCh.dc) or (jsRound(15 * aCh.scale) shl 4)).toByte()

        var acIndex = 0
        for (channel in channels) {
            for (f in channel.ac) {
                val at = acStart + (acIndex shr 1)
                hash[at] = (hash[at].toInt() or (jsRound(15 * f) shl ((acIndex and 1) shl 2))).toByte()
                acIndex++
            }
        }
        return hash
    }

    private class Channel(val dc: Double, val ac: DoubleArray, val scale: Double)

    /** Cosine tables shared by every channel of one encode. */
    private class Basis(private val w: Int, private val h: Int, maxNx: Int, maxNy: Int) {
        private val cosX = Array(maxNx) { cx -> DoubleArray(w) { x -> StrictMath.cos(PI / w * cx * (x + 0.5)) } }
        private val cosY = Array(maxNy) { cy -> DoubleArray(h) { y -> StrictMath.cos(PI / h * cy * (y + 0.5)) } }

        fun encodeChannel(channel: DoubleArray, nx: Int, ny: Int): Channel {
            var dc = 0.0
            val ac = ArrayList<Double>(nx * ny)
            var scale = 0.0
            val norm = (w * h).toDouble()
            // Coefficients are enumerated in the reference's order (cy outer, cx inner, triangular) and each sum is
            // accumulated in the reference's exact floating-point order: theoretically-zero AC terms of symmetric
            // images land on the 7.5 rounding tie, so any reassociation would flip nibbles.
            // Cosines use StrictMath (fdlibm), the same algorithm as V8's Math.cos, for bit-identical bases.
            for (cy in 0 until ny) {
                val fyRow = cosY[cy]
                var cx = 0
                while (cx * ny < nx * (ny - cy)) {
                    val fx = cosX[cx]
                    var f = 0.0
                    var base = 0
                    for (y in 0 until h) {
                        val fy = fyRow[y]
                        for (x in 0 until w) f += channel[base + x] * fx[x] * fy
                        base += w
                    }
                    f /= norm
                    if (cx > 0 || cy > 0) {
                        ac += f
                        scale = max(scale, abs(f))
                    } else {
                        dc = f
                    }
                    cx++
                }
            }
            val acArray = ac.toDoubleArray()
            if (scale > 0) {
                for (i in acArray.indices) acArray[i] = 0.5 + 0.5 / scale * acArray[i]
            }
            return Channel(dc, acArray, scale)
        }
    }

    /** JavaScript `Math.round`: halves round toward +∞. */
    private fun jsRound(v: Double): Int = floor(v + 0.5).toInt()

    private fun ByteArray.u(index: Int): Int = this[index].toInt() and 0xFF
}
