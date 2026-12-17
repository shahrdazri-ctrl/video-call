package com.aether.core.designsystem.placeholder

import java.util.Base64
import kotlin.math.abs
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows

/** Cross-checks the Kotlin port against outputs of the reference JS implementation (see resources). */
class ThumbHashTest {

    private data class Vector(
        val name: String,
        val hash: ByteArray,
        val width: Int,
        val height: Int,
        val rgba: ByteArray,
        val average: List<Float>,
        val ratio: Float,
    )

    private val vectors: List<Vector> by lazy {
        val text = requireNotNull(javaClass.getResource("/thumbhash/reference_vectors.txt")).readText()
        text.lines().filter { it.isNotBlank() && !it.startsWith("#") }.map { line ->
            val f = line.split('|')
            Vector(
                name = f[0],
                hash = Base64.getDecoder().decode(f[1]),
                width = f[2].toInt(),
                height = f[3].toInt(),
                rgba = Base64.getDecoder().decode(f[4]),
                average = f[5].split(',').map { it.toFloat() },
                ratio = f[6].toFloat(),
            )
        }
    }

    @Test
    fun `reference vectors are present`() {
        assertEquals(setOf("landscapeSunset", "portraitAlpha", "squareRings"), vectors.map { it.name }.toSet())
    }

    @Test
    fun `decoded pixels match the reference implementation`() {
        vectors.forEach { v ->
            val image = ThumbHash.decode(v.hash)
            assertEquals(v.width, image.width, v.name)
            assertEquals(v.height, image.height, v.name)
            assertEquals(v.rgba.size, image.rgba.size, v.name)
            val maxDiff = image.rgba.indices.maxOf { abs((image.rgba[it].toInt() and 0xFF) - (v.rgba[it].toInt() and 0xFF)) }
            assertTrue(maxDiff <= 1, "${v.name}: max channel deviation $maxDiff")
        }
    }

    @Test
    fun `average color and aspect ratio match the reference`() {
        vectors.forEach { v ->
            val avg = ThumbHash.averageColor(v.hash)
            assertEquals(v.average[0], avg.r, 1e-5f, v.name)
            assertEquals(v.average[1], avg.g, 1e-5f, v.name)
            assertEquals(v.average[2], avg.b, 1e-5f, v.name)
            assertEquals(v.average[3], avg.a, 1e-5f, v.name)
            assertEquals(v.ratio, ThumbHash.approximateAspectRatio(v.hash), 1e-6f, v.name)
        }
    }

    @Test
    fun `alpha hashes carry translucency into pixels`() {
        val v = vectors.first { it.name == "portraitAlpha" }
        val image = ThumbHash.decode(v.hash)
        val alphas = (3 until image.rgba.size step 4).map { image.rgba[it].toInt() and 0xFF }
        assertTrue(alphas.min() < 64 && alphas.max() > 192)
    }

    @Test
    fun `argb packing is non premultiplied`() {
        val image = ThumbHash.Image(1, 1, byteArrayOf(0x10, 0x20, 0x30, 0x40))
        assertEquals(0x40102030, image.toArgb().single())
    }

    @Test
    fun `malformed hashes are rejected`() {
        assertThrows<IllegalArgumentException> { ThumbHash.decode(byteArrayOf(1, 2, 3)) }
        val truncated = vectors.first().hash.copyOf(7)
        assertThrows<IllegalArgumentException> { ThumbHash.decode(truncated) }
    }

    @Test
    fun `thumbhash bytes compare by content`() {
        val a = ThumbHashBytes(byteArrayOf(1, 2, 3))
        assertEquals(a, ThumbHashBytes(byteArrayOf(1, 2, 3)))
        assertEquals(a.hashCode(), ThumbHashBytes(byteArrayOf(1, 2, 3)).hashCode())
    }

    @Test
    fun `decode is fast`() {
        val hash = vectors.first().hash
        repeat(200) { ThumbHash.decode(hash) }
        val start = System.nanoTime()
        val runs = 500
        repeat(runs) { ThumbHash.decode(hash) }
        val perDecodeMs = (System.nanoTime() - start) / 1e6 / runs
        assertTrue(perDecodeMs < 2.0, "decode took $perDecodeMs ms")
    }
}
