package com.aether.core.media.video

import android.graphics.Bitmap
import java.io.ByteArrayOutputStream
import java.io.OutputStream

/**
 * Minimal looping GIF89a encoder: a fixed 6×7×6 colour cube (252 colours + 4 greys) shared by all frames, 4×4
 * ordered (Bayer) dithering, LZW with 8-bit root size, and the NETSCAPE2.0 infinite-loop extension.
 */
class GifEncoder(private val width: Int, private val height: Int, private val out: OutputStream) {
    private var started = false
    private var finished = false
    private val indices = ByteArray(width * height)
    private val pixels = IntArray(width * height)

    init {
        require(width in 1..MAX_DIMENSION && height in 1..MAX_DIMENSION) { "bad canvas" }
    }

    fun addFrame(bitmap: Bitmap, delayMs: Int) {
        check(!finished) { "finished" }
        require(bitmap.width == width && bitmap.height == height) { "frame size mismatch" }
        if (!started) writeHeader()
        bitmap.getPixels(pixels, 0, width, 0, 0, width, height)
        for (y in 0 until height) {
            for (x in 0 until width) {
                indices[y * width + x] = quantize(pixels[y * width + x], x, y).toByte()
            }
        }
        // Graphic control extension: delay in 1/100 s, dispose = none.
        out.write(byteArrayOf(0x21, 0xF9.toByte(), 4, 0))
        writeShort((delayMs / MS_PER_CS).coerceIn(MIN_DELAY_CS, MAX_SHORT))
        out.write(byteArrayOf(0, 0))
        // Image descriptor (full canvas, global palette).
        out.write(0x2C)
        writeShort(0)
        writeShort(0)
        writeShort(width)
        writeShort(height)
        out.write(0)
        out.write(LZW_MIN_CODE)
        writeSubBlocks(lzw(indices))
    }

    fun finish() {
        if (finished) return
        if (!started) writeHeader()
        out.write(TRAILER)
        finished = true
    }

    private fun writeHeader() {
        started = true
        out.write("GIF89a".toByteArray(Charsets.US_ASCII))
        writeShort(width)
        writeShort(height)
        out.write(GLOBAL_TABLE_FLAGS)
        out.write(0)
        out.write(0)
        out.write(PALETTE)
        // NETSCAPE2.0 application extension: loop forever.
        out.write(byteArrayOf(0x21, 0xFF.toByte(), APP_BLOCK_SIZE))
        out.write("NETSCAPE2.0".toByteArray(Charsets.US_ASCII))
        out.write(byteArrayOf(3, 1, 0, 0, 0))
    }

    private fun writeShort(v: Int) {
        out.write(v and BYTE)
        out.write(v shr BITS_8 and BYTE)
    }

    private fun writeSubBlocks(data: ByteArray) {
        var pos = 0
        while (pos < data.size) {
            val n = minOf(SUB_BLOCK, data.size - pos)
            out.write(n)
            out.write(data, pos, n)
            pos += n
        }
        out.write(0)
    }

    internal companion object {
        private const val MAX_DIMENSION = 0xFFFF
        private const val MS_PER_CS = 10
        private const val MIN_DELAY_CS = 2
        private const val MAX_SHORT = 0xFFFF
        private const val LZW_MIN_CODE = 8
        private const val GLOBAL_TABLE_FLAGS = 0xF7
        private const val TRAILER = 0x3B
        private const val APP_BLOCK_SIZE: Byte = 11
        private const val SUB_BLOCK = 255
        private const val BYTE = 0xFF
        private const val BITS_8 = 8
        private const val BITS_16 = 16
        private const val R_LEVELS = 6
        private const val G_LEVELS = 7
        private const val B_LEVELS = 6
        private const val CUBE = R_LEVELS * G_LEVELS * B_LEVELS
        private const val MAX_CODE_BITS = 12
        private const val MAX_CODES = 1 shl MAX_CODE_BITS
        private val BAYER = intArrayOf(0, 8, 2, 10, 12, 4, 14, 6, 3, 11, 1, 9, 15, 7, 13, 5)
        private const val BAYER_LEVELS = 16

        /** 256 RGB triples: the colour cube followed by four greys. */
        val PALETTE: ByteArray = ByteArray(256 * 3).also { p ->
            var i = 0
            for (r in 0 until R_LEVELS) {
                for (g in 0 until G_LEVELS) {
                    for (b in 0 until B_LEVELS) {
                        p[i++] = (r * BYTE / (R_LEVELS - 1)).toByte()
                        p[i++] = (g * BYTE / (G_LEVELS - 1)).toByte()
                        p[i++] = (b * BYTE / (B_LEVELS - 1)).toByte()
                    }
                }
            }
            for (k in 1..(256 - CUBE)) {
                val v = (k * BYTE / (256 - CUBE + 1)).toByte()
                p[i++] = v
                p[i++] = v
                p[i++] = v
            }
        }

        /** Palette index for an ARGB pixel with ordered dithering at (x, y). */
        fun quantize(argb: Int, x: Int, y: Int): Int {
            val t = (BAYER[(y and 3) * 4 + (x and 3)] + 0.5f) / BAYER_LEVELS - 0.5f
            fun level(c: Int, levels: Int): Int =
                ((c / BYTE.toFloat()) * (levels - 1) + t).let { kotlin.math.round(it).toInt() }.coerceIn(0, levels - 1)
            val r = level(argb shr BITS_16 and BYTE, R_LEVELS)
            val g = level(argb shr BITS_8 and BYTE, G_LEVELS)
            val b = level(argb and BYTE, B_LEVELS)
            return (r * G_LEVELS + g) * B_LEVELS + b
        }

        /** Variable-width LZW as specified by GIF89a (clear code 256, EOI 257, codes up to 12 bits). */
        fun lzw(data: ByteArray): ByteArray {
            val clear = 1 shl LZW_MIN_CODE
            val eoi = clear + 1
            val out = BitWriter()
            val table = HashMap<Int, Int>(MAX_CODES)
            var next = eoi + 1
            var width = LZW_MIN_CODE + 1
            out.write(clear, width)
            if (data.isEmpty()) {
                out.write(eoi, width)
                return out.toByteArray()
            }
            var prefix = data[0].toInt() and BYTE
            for (i in 1 until data.size) {
                val k = data[i].toInt() and BYTE
                val key = (prefix shl BITS_8) or k
                val existing = table[key]
                if (existing != null) {
                    prefix = existing
                    continue
                }
                out.write(prefix, width)
                if (next < MAX_CODES) {
                    table[key] = next++
                    if (next > (1 shl width) && width < MAX_CODE_BITS) width++
                } else {
                    out.write(clear, width)
                    table.clear()
                    next = eoi + 1
                    width = LZW_MIN_CODE + 1
                }
                prefix = k
            }
            out.write(prefix, width)
            out.write(eoi, width)
            return out.toByteArray()
        }
    }

    private class BitWriter {
        private val bytes = ByteArrayOutputStream()
        private var acc = 0
        private var bits = 0

        fun write(code: Int, width: Int) {
            acc = acc or (code shl bits)
            bits += width
            while (bits >= BITS_8) {
                bytes.write(acc and BYTE)
                acc = acc ushr BITS_8
                bits -= BITS_8
            }
        }

        fun toByteArray(): ByteArray {
            if (bits > 0) bytes.write(acc and BYTE)
            acc = 0
            bits = 0
            return bytes.toByteArray()
        }
    }
}
