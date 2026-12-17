package com.aether.core.media.thumbhash

import com.aether.core.designsystem.placeholder.ThumbHash
import java.util.Base64
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows

class ThumbHashEncoderTest {
    /** Same generators as `:core:designsystem` `generate_reference_vectors.mjs` (Uint8Array stores truncate). */
    private fun img(w: Int, h: Int, f: (Double, Double, Double, Double) -> DoubleArray): ByteArray {
        val a = ByteArray(w * h * 4)
        for (y in 0 until h) {
            for (x in 0 until w) {
                val px = f(x.toDouble(), y.toDouble(), w.toDouble(), h.toDouble())
                val i = (y * w + x) * 4
                for (c in 0 until 4) a[i + c] = px[c].toLong().toInt().toByte()
            }
        }
        return a
    }

    private val landscapeSunset = img(100, 60) { x, y, w, h -> doubleArrayOf(255 * x / w, 80 + 100 * y / h, 255 - 255 * x / w, 255.0) }
    private val portraitAlpha = img(50, 90) { x, y, w, h -> doubleArrayOf(30.0, 200 * y / h, 120.0, (x / w) * 255) }
    private val squareRings = img(64, 64) { x, y, _, _ ->
        val d = hypot(x - 32, y - 32)
        doubleArrayOf(128 + 127 * sin(d / 4), 128 + 127 * cos(d / 6), 90.0, 255.0)
    }

    private fun b64(s: String) = Base64.getDecoder().decode(s)

    @Test
    fun `matches reference JS hashes byte for byte`() {
        assertArrayEquals(b64("4PcFnJqIiIiAiIeHeHeAhweoiA=="), ThumbHashEncoder.encode(100, 60, landscapeSunset))
        assertArrayEquals(b64("VHaFEwo3iLCHd3h3sIf3hICHiIiHeHg="), ThumbHashEncoder.encode(50, 90, portraitAlpha))
        assertArrayEquals(b64("HTkKJwjo6Id4d4d+eoB36AeHiI/3B3cA"), ThumbHashEncoder.encode(64, 64, squareRings))
    }

    @Test
    fun `round trips through the designsystem decoder`() {
        val hash = ThumbHashEncoder.encode(100, 60, landscapeSunset)
        assertTrue(hash.size <= 25)
        val decoded = ThumbHash.decode(hash)
        assertEquals(32, decoded.width)
        assertEquals(18, decoded.height)
        assertEquals(100f / 60f, ThumbHash.approximateAspectRatio(hash), 0.35f)
        // Left edge is red-ish/blue-high in the source: decoded left pixel must have more blue than the right one.
        val left = decoded.rgba[2].toInt() and 0xFF
        val right = decoded.rgba[(decoded.width - 1) * 4 + 2].toInt() and 0xFF
        assertTrue(left > right + 100, "blue gradient preserved: $left vs $right")
        val avg = ThumbHash.averageColor(hash)
        assertEquals(127.5 / 255, avg.r.toDouble(), 0.08)
        assertEquals(1.0, avg.a.toDouble(), 1e-6)
    }

    @Test
    fun `alpha images set the alpha flag`() {
        val hash = ThumbHashEncoder.encode(50, 90, portraitAlpha)
        val avg = ThumbHash.averageColor(hash)
        assertEquals(0.5, avg.a.toDouble(), 0.08)
        val decoded = ThumbHash.decode(hash)
        assertTrue(decoded.height > decoded.width)
    }

    @Test
    fun `solid color encodes to its average`() {
        val rgba = ByteArray(10 * 10 * 4) { i -> if (i % 4 == 3) -1 else if (i % 4 == 0) 200.toByte() else 40 }
        val avg = ThumbHash.averageColor(ThumbHashEncoder.encode(10, 10, rgba))
        assertTrue(abs(avg.r - 200f / 255) < 0.03f && abs(avg.g - 40f / 255) < 0.03f)
    }

    @Test
    fun `rejects oversized input`() {
        assertThrows<IllegalArgumentException> { ThumbHashEncoder.encode(101, 10, ByteArray(101 * 10 * 4)) }
    }

    @Test
    fun `encodes a 100x100 image in under 5ms`() {
        val rgba = img(100, 100) { x, y, _, _ -> doubleArrayOf(x * 2.5, y * 2.5, (x + y) % 255, 255.0) }
        repeat(200) { ThumbHashEncoder.encode(100, 100, rgba) } // JIT warm-up
        val runs = 200
        val start = System.nanoTime()
        repeat(runs) { ThumbHashEncoder.encode(100, 100, rgba) }
        val perEncodeMs = (System.nanoTime() - start) / 1e6 / runs
        assertTrue(perEncodeMs < 5.0, "encode took $perEncodeMs ms")
    }
}
