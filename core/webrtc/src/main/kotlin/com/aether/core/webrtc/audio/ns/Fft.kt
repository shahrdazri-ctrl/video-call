package com.aether.core.webrtc.audio.ns

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/** In-place iterative radix-2 complex FFT of a fixed power-of-two [size] (twiddles precomputed, allocation-free). */
internal class Fft(val size: Int) {
    private val cosTable: FloatArray
    private val sinTable: FloatArray
    private val bitReverse: IntArray

    init {
        require(size >= 2 && size and (size - 1) == 0) { "FFT size must be a power of two" }
        val half = size / 2
        cosTable = FloatArray(half) { cos(2.0 * PI * it / size).toFloat() }
        sinTable = FloatArray(half) { sin(2.0 * PI * it / size).toFloat() }
        val bits = Integer.numberOfTrailingZeros(size)
        bitReverse = IntArray(size) { Integer.reverse(it) ushr (Int.SIZE_BITS - bits) }
    }

    /** Forward transform when [inverse] is false; the inverse is scaled by 1/size. */
    fun transform(re: FloatArray, im: FloatArray, inverse: Boolean) {
        for (i in 0 until size) {
            val j = bitReverse[i]
            if (j > i) {
                re[i] = re[j].also { re[j] = re[i] }
                im[i] = im[j].also { im[j] = im[i] }
            }
        }
        val sign = if (inverse) 1f else -1f
        var len = 2
        while (len <= size) {
            val halfLen = len / 2
            val step = size / len
            var start = 0
            while (start < size) {
                for (k in 0 until halfLen) {
                    val wr = cosTable[k * step]
                    val wi = sign * sinTable[k * step]
                    val a = start + k
                    val b = a + halfLen
                    val tr = re[b] * wr - im[b] * wi
                    val ti = re[b] * wi + im[b] * wr
                    re[b] = re[a] - tr
                    im[b] = im[a] - ti
                    re[a] += tr
                    im[a] += ti
                }
                start += len
            }
            len = len shl 1
        }
        if (inverse) {
            val scale = 1f / size
            for (i in 0 until size) {
                re[i] *= scale
                im[i] *= scale
            }
        }
    }
}
