package com.aether.core.webrtc.audio.spatial

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.sin

/**
 * Lightweight ITD + ILD spatializer for one mono source (Phase 156). For azimuth θ (−90° left … +90° right):
 * - ITD (Woodworth): `Δt = r/c · (|θ| + sin|θ|)`, up to ≈0.66 ms, applied to the far ear with a fractional delay;
 * - ILD (head shadow): the far ear is attenuated by up to [MAX_ILD_DB] and low-passed (cut-off falling from 20 kHz to
 *   ≈1.5 kHz at 90°), the near ear slightly boosted.
 * Output is *added* into an interleaved stereo buffer so several sources mix in place.
 */
class BinauralPanner(private val sampleRate: Int, azimuthDegrees: Float = 0f) {
    private val history = FloatArray(HISTORY)
    private var writePos = 0
    private var lpState = 0f

    var azimuthDegrees: Float = azimuthDegrees
        set(value) {
            field = value.coerceIn(-MAX_AZIMUTH, MAX_AZIMUTH)
            recompute()
        }

    var delaySamples = 0f
        private set
    var nearGain = 1f
        private set
    var farGain = 1f
        private set
    private var lpAlpha = 1f

    init {
        recompute()
    }

    private fun recompute() {
        val theta = abs(azimuthDegrees) * PI / 180.0
        delaySamples = ((HEAD_RADIUS_M / SPEED_OF_SOUND) * (theta + sin(theta)) * sampleRate).toFloat()
        val shadow = sin(theta).toFloat()
        farGain = dbToGain(-MAX_ILD_DB * shadow)
        nearGain = dbToGain(NEAR_BOOST_DB * shadow)
        val cutoff = MAX_CUTOFF_HZ - (MAX_CUTOFF_HZ - MIN_CUTOFF_HZ) * shadow
        lpAlpha = (1 - exp(-2 * PI * cutoff / sampleRate)).toFloat()
    }

    /** Adds [frames] mono samples from [input] (offset [inOffset]) into interleaved stereo [out], scaled by [gain]. */
    fun process(input: FloatArray, inOffset: Int, frames: Int, out: FloatArray, gain: Float = 1f) {
        val rightIsNear = azimuthDegrees >= 0f
        val whole = delaySamples.toInt()
        val frac = delaySamples - whole
        for (i in 0 until frames) {
            val x = input[inOffset + i]
            history[writePos] = x
            val a = history[(writePos - whole + HISTORY) % HISTORY]
            val b = history[(writePos - whole - 1 + HISTORY) % HISTORY]
            writePos = (writePos + 1) % HISTORY
            val delayed = a + (b - a) * frac
            lpState += lpAlpha * (delayed - lpState)
            val near = x * nearGain * gain
            val far = lpState * farGain * gain
            val l = if (rightIsNear) far else near
            val r = if (rightIsNear) near else far
            out[2 * i] += l
            out[2 * i + 1] += r
        }
    }

    companion object {
        const val MAX_AZIMUTH = 90f
        const val HEAD_RADIUS_M = 0.0875
        const val SPEED_OF_SOUND = 343.0
        const val MAX_ILD_DB = 9f
        const val NEAR_BOOST_DB = 1.5f
        const val MAX_CUTOFF_HZ = 20_000.0
        const val MIN_CUTOFF_HZ = 1_500.0
        private const val HISTORY = 128

        fun dbToGain(db: Float): Float = Math.pow(10.0, db / 20.0).toFloat()
    }
}

/** Places speakers on a subtle frontal semicircle, ±[spreadDegrees], in stable (join) order. */
object SemicirclePlacement {
    const val DEFAULT_SPREAD = 70f

    fun azimuths(count: Int, spreadDegrees: Float = DEFAULT_SPREAD): List<Float> = when {
        count <= 0 -> emptyList()
        count == 1 -> listOf(0f)
        else -> List(count) { i -> -spreadDegrees + 2 * spreadDegrees * i / (count - 1) }
    }
}
