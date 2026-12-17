package com.aether.core.crypto.backup

import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.security.MessageDigest

/**
 * Gear-hash content-defined chunking (FastCDC-style). Boundaries depend on content, so an edit only
 * changes the chunks around it and the rest dedupe against the previous backup (incremental upload).
 */
class ContentDefinedChunker(
    val minSize: Int = 256 * 1024,
    val avgSize: Int = 1024 * 1024,
    val maxSize: Int = 4 * 1024 * 1024,
) {
    private val mask: Long

    init {
        require(minSize in 64..avgSize && avgSize <= maxSize && Integer.bitCount(avgSize) == 1) { "invalid chunk sizes" }
        mask = (avgSize - 1).toLong()
    }

    /** Splits [input] and hands each chunk to [consumer] in order. */
    suspend fun split(input: InputStream, consumer: suspend (ByteArray) -> Unit) {
        val current = ByteArrayOutputStream(avgSize)
        val buffer = ByteArray(READ_BUFFER)
        var hash = 0L
        while (true) {
            val n = input.read(buffer)
            if (n < 0) break
            var start = 0
            for (i in 0 until n) {
                hash = (hash shl 1) + GEAR[buffer[i].toInt() and 0xFF]
                val size = current.size() + (i - start + 1)
                if ((size >= minSize && (hash and mask) == 0L) || size >= maxSize) {
                    current.write(buffer, start, i - start + 1)
                    consumer(current.toByteArray())
                    current.reset()
                    start = i + 1
                    hash = 0
                }
            }
            current.write(buffer, start, n - start)
        }
        if (current.size() > 0) consumer(current.toByteArray())
    }

    private companion object {
        const val READ_BUFFER = 64 * 1024

        /** Deterministic 256-entry gear table (SHA-256 expansion of a fixed label). */
        val GEAR: LongArray = LongArray(256) { i ->
            val d = MessageDigest.getInstance("SHA-256").digest("Aether_CDC_Gear_$i".toByteArray())
            var v = 0L
            for (b in 0 until 8) v = (v shl 8) or (d[b].toLong() and 0xFF)
            v
        }
    }
}
