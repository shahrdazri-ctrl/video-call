package com.aether.core.media.video

import android.graphics.Bitmap
import android.os.Build
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.OutputStream

/**
 * Animated WebP muxer: each frame is encoded with the platform's still-WebP encoder, its `VP8 `/`VP8L`/`ALPH` chunks
 * are lifted out of the single-image RIFF and re-wrapped as `ANMF` frames under `VP8X` + `ANIM` (infinite loop).
 */
class AnimatedWebpWriter(private val width: Int, private val height: Int, private val quality: Int = DEFAULT_QUALITY) {
    private val frames = ByteArrayOutputStream()
    private var hasAlpha = false
    var frameCount: Int = 0
        private set

    init {
        require(width in 1..MAX_DIMENSION && height in 1..MAX_DIMENSION) { "bad canvas" }
    }

    /** Appends [bitmap] (must match the canvas size) shown for [durationMs]. */
    fun addFrame(bitmap: Bitmap, durationMs: Int) {
        require(bitmap.width == width && bitmap.height == height) { "frame size mismatch" }
        val still = ByteArrayOutputStream()
        @Suppress("DEPRECATION")
        val format = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) Bitmap.CompressFormat.WEBP_LOSSY else Bitmap.CompressFormat.WEBP
        if (!bitmap.compress(format, quality, still)) throw IOException("webp encode failed")
        val payload = frameChunks(still.toByteArray())
        val body = ByteArrayOutputStream()
        body.writeU24(0)
        body.writeU24(0)
        body.writeU24(width - 1)
        body.writeU24(height - 1)
        body.writeU24(durationMs.coerceIn(1, MAX_DURATION))
        body.write(NO_BLEND)
        body.write(payload)
        frames.writeChunk("ANMF", body.toByteArray())
        frameCount++
    }

    fun writeTo(out: OutputStream) {
        check(frameCount > 0) { "no frames" }
        val vp8x = ByteArrayOutputStream().apply {
            write(FLAG_ANIMATION or if (hasAlpha) FLAG_ALPHA else 0)
            write(byteArrayOf(0, 0, 0))
            writeU24(width - 1)
            writeU24(height - 1)
        }.toByteArray()
        val anim = ByteArrayOutputStream().apply {
            write(byteArrayOf(0, 0, 0, 0))
            write(0)
            write(0)
        }.toByteArray()
        val body = ByteArrayOutputStream()
        body.write("WEBP".toByteArray(Charsets.US_ASCII))
        body.writeChunk("VP8X", vp8x)
        body.writeChunk("ANIM", anim)
        frames.writeTo(body)
        out.write("RIFF".toByteArray(Charsets.US_ASCII))
        out.writeU32(body.size())
        body.writeTo(out)
    }

    /** Extracts the image chunks of a simple or extended still WebP. */
    private fun frameChunks(webp: ByteArray): ByteArray {
        if (webp.size < HEADER || String(webp, 0, 4, Charsets.US_ASCII) != "RIFF" || String(webp, 8, 4, Charsets.US_ASCII) != "WEBP") {
            throw IOException("not a webp")
        }
        val out = ByteArrayOutputStream()
        var pos = HEADER
        while (pos + CHUNK_HEADER <= webp.size) {
            val fourcc = String(webp, pos, 4, Charsets.US_ASCII)
            val size = u32(webp, pos + 4)
            val total = CHUNK_HEADER + size + (size and 1)
            if (pos + CHUNK_HEADER + size > webp.size) throw IOException("truncated webp")
            when (fourcc) {
                "ALPH", "VP8 ", "VP8L" -> {
                    if (fourcc != "VP8 ") hasAlpha = true
                    out.write(webp, pos, minOf(total, webp.size - pos))
                    if (total > webp.size - pos) out.write(0)
                }
            }
            pos += total
        }
        return out.toByteArray()
    }

    internal companion object {
        const val DEFAULT_QUALITY = 70
        private const val MAX_DIMENSION = 1 shl 14
        private const val MAX_DURATION = (1 shl 24) - 1
        private const val FLAG_ANIMATION = 0x02
        private const val FLAG_ALPHA = 0x10
        private const val NO_BLEND = 0x02
        private const val HEADER = 12
        private const val CHUNK_HEADER = 8
        private const val BYTE = 0xFF
        private const val B1 = 8
        private const val B2 = 16
        private const val B3 = 24

        fun u32(b: ByteArray, at: Int): Int =
            (b[at].toInt() and BYTE) or (b[at + 1].toInt() and BYTE shl B1) or (b[at + 2].toInt() and BYTE shl B2) or
                (b[at + 3].toInt() and BYTE shl B3)

        private fun OutputStream.writeU24(v: Int) {
            write(v and BYTE)
            write(v shr B1 and BYTE)
            write(v shr B2 and BYTE)
        }

        private fun OutputStream.writeU32(v: Int) {
            writeU24(v)
            write(v shr B3 and BYTE)
        }

        private fun OutputStream.writeChunk(fourcc: String, data: ByteArray) {
            write(fourcc.toByteArray(Charsets.US_ASCII))
            writeU32(data.size)
            write(data)
            if (data.size and 1 == 1) write(0)
        }
    }
}
