package com.aether.core.media.qr

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class QrCodesTest {
    /** Renders [matrix] as an 8-bit luminance frame with a quiet zone, [scale] pixels per module, optionally padded rows. */
    private fun frame(matrix: QrMatrix, scale: Int = 6, stridePad: Int = 0, inverted: Boolean = false): Triple<ByteArray, Int, Int> {
        val quiet = 4
        val side = (matrix.size + 2 * quiet) * scale
        val stride = side + stridePad
        val dark = if (inverted) 255.toByte() else 0
        val light = if (inverted) 0 else 255.toByte()
        val pixels = ByteArray(stride * side) { light }
        for (y in 0 until side) {
            for (x in 0 until side) {
                val mx = x / scale - quiet
                val my = y / scale - quiet
                if (mx in 0 until matrix.size && my in 0 until matrix.size && matrix[mx, my]) pixels[y * stride + x] = dark
            }
        }
        return Triple(pixels, side, stride)
    }

    @Test
    fun `codes round-trip through a camera-like frame`() {
        val text = "aether://contact?u=01HZY3J5X0T3V9G6M2Q8R4C7KD&n=ada_l"
        val matrix = QrCodes.encode(text)
        assertTrue(matrix.size >= 21)
        val (pixels, side, _) = frame(matrix)
        assertEquals(text, QrCodes.decode(pixels, side, side))
    }

    @Test
    fun `row padding and inverted codes are handled`() {
        val text = "aether://link?c=example"
        val (padded, side, stride) = frame(QrCodes.encode(text), stridePad = 64)
        assertEquals(text, QrCodes.decode(padded, side, side, rowStride = stride))
        val (inverted, iSide, _) = frame(QrCodes.encode(text), inverted = true)
        assertEquals(text, QrCodes.decode(inverted, iSide, iSide))
    }

    @Test
    fun `frames without a code decode to null`() {
        assertNull(QrCodes.decode(ByteArray(200 * 200) { 128.toByte() }, 200, 200))
    }
}
