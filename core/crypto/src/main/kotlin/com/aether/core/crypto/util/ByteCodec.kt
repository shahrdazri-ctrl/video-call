package com.aether.core.crypto.util

import com.aether.core.crypto.MalformedDataException
import java.io.ByteArrayOutputStream

/**
 * Minimal big-endian binary writer used for every serialized crypto structure (ratchet state, wire
 * messages, certificates). Variable-length fields are always length-prefixed so parsing is unambiguous
 * and signatures over encodings are canonical.
 */
class ByteWriter(initialCapacity: Int = 256) {
    private val out = ByteArrayOutputStream(initialCapacity)

    fun byte(value: Int): ByteWriter = apply { out.write(value and 0xFF) }

    fun bool(value: Boolean): ByteWriter = byte(if (value) 1 else 0)

    fun int(value: Int): ByteWriter = apply {
        out.write(value ushr 24 and 0xFF)
        out.write(value ushr 16 and 0xFF)
        out.write(value ushr 8 and 0xFF)
        out.write(value and 0xFF)
    }

    fun long(value: Long): ByteWriter = apply {
        for (shift in 56 downTo 0 step 8) out.write((value ushr shift).toInt() and 0xFF)
    }

    /** Raw bytes with no length prefix (fixed-size fields). */
    fun raw(bytes: ByteArray): ByteWriter = apply { out.write(bytes) }

    /** Length-prefixed (u32) byte string. */
    fun bytes(bytes: ByteArray): ByteWriter = int(bytes.size).raw(bytes)

    fun nullableBytes(bytes: ByteArray?): ByteWriter = if (bytes == null) bool(false) else bool(true).bytes(bytes)

    fun string(value: String): ByteWriter = bytes(value.toByteArray(Charsets.UTF_8))

    fun toByteArray(): ByteArray = out.toByteArray()
}

/** Bounds-checked reader mirroring [ByteWriter]; every malformed input raises [MalformedDataException]. */
class ByteReader(private val data: ByteArray, private var pos: Int = 0, private val limit: Int = data.size) {
    val remaining: Int get() = limit - pos

    private fun need(n: Int) {
        if (n < 0 || n > remaining) throw MalformedDataException("truncated input")
    }

    fun byte(): Int {
        need(1)
        return data[pos++].toInt() and 0xFF
    }

    fun bool(): Boolean = when (byte()) {
        0 -> false
        1 -> true
        else -> throw MalformedDataException("invalid boolean")
    }

    fun int(): Int {
        need(4)
        var v = 0
        repeat(4) { v = (v shl 8) or (data[pos++].toInt() and 0xFF) }
        return v
    }

    fun long(): Long {
        need(8)
        var v = 0L
        repeat(8) { v = (v shl 8) or (data[pos++].toLong() and 0xFF) }
        return v
    }

    fun raw(n: Int): ByteArray {
        need(n)
        return data.copyOfRange(pos, pos + n).also { pos += n }
    }

    fun bytes(maxLength: Int = MAX_FIELD): ByteArray {
        val n = int()
        if (n < 0 || n > maxLength) throw MalformedDataException("field too large")
        return raw(n)
    }

    fun nullableBytes(maxLength: Int = MAX_FIELD): ByteArray? = if (bool()) bytes(maxLength) else null

    fun string(maxLength: Int = MAX_STRING): String = String(bytes(maxLength), Charsets.UTF_8)

    /** Remaining bytes, consuming them. */
    fun rest(): ByteArray = raw(remaining)

    fun expectEnd() {
        if (remaining != 0) throw MalformedDataException("trailing bytes")
    }

    companion object {
        const val MAX_FIELD = 64 * 1024 * 1024
        const val MAX_STRING = 64 * 1024
    }
}
