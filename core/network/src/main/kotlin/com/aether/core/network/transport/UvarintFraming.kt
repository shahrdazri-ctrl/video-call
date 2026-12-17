package com.aether.core.network.transport

import java.io.ByteArrayOutputStream

/**
 * The HTTP/3 / HTTP/2 relay stream framing: each codec frame is preceded by its length as a protobuf-style
 * unsigned varint (Go `binary.AppendUvarint`). Frames are 1..[RelayProtocol.MAX_FRAME_SIZE] bytes.
 */
object UvarintFraming {
    fun encode(frame: ByteArray): ByteArray {
        require(frame.isNotEmpty() && frame.size <= RelayProtocol.MAX_FRAME_SIZE) { "frame size ${frame.size} out of range" }
        val out = ByteArrayOutputStream(frame.size + MAX_VARINT_BYTES)
        var n = frame.size
        while (n >= CONTINUATION) {
            out.write((n and PAYLOAD_BITS) or CONTINUATION)
            n = n ushr SHIFT
        }
        out.write(n)
        out.write(frame)
        return out.toByteArray()
    }

    /** Incremental decoder fed with arbitrary byte chunks (network reads split frames anywhere). */
    class Decoder(private val maxFrame: Int = RelayProtocol.MAX_FRAME_SIZE) {
        private var length = 0
        private var shift = 0
        private var frame: ByteArray? = null
        private var filled = 0

        /** Consumes [bytes] and returns every frame completed by them. Throws [TransportException] on corrupt framing. */
        fun feed(bytes: ByteArray, offset: Int = 0, count: Int = bytes.size): List<ByteArray> {
            val frames = mutableListOf<ByteArray>()
            var i = offset
            val end = offset + count
            while (i < end) {
                val current = frame
                if (current == null) {
                    val b = bytes[i++].toInt() and BYTE_MASK
                    if (shift > MAX_SHIFT) throw TransportException("length prefix overflow")
                    length = length or ((b and PAYLOAD_BITS) shl shift)
                    shift += SHIFT
                    if (b and CONTINUATION == 0) {
                        if (length <= 0 || length > maxFrame) throw TransportException("frame length $length out of range")
                        frame = ByteArray(length)
                        filled = 0
                    }
                } else {
                    val n = minOf(end - i, current.size - filled)
                    System.arraycopy(bytes, i, current, filled, n)
                    filled += n
                    i += n
                    if (filled == current.size) {
                        frames += current
                        frame = null
                        length = 0
                        shift = 0
                    }
                }
            }
            return frames
        }
    }

    private const val CONTINUATION = 0x80
    private const val PAYLOAD_BITS = 0x7F
    private const val BYTE_MASK = 0xFF
    private const val SHIFT = 7
    private const val MAX_SHIFT = 28
    private const val MAX_VARINT_BYTES = 5
}
