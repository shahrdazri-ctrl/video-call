package com.aether.core.network.codec

import com.aether.core.network.transport.RelayFrameCodec
import com.aether.core.network.transport.TransportException
import com.aether.core.proto.wire.ClientFrame
import com.aether.core.proto.wire.ServerFrame
import com.google.protobuf.InvalidProtocolBufferException
import com.google.protobuf.MessageLite
import java.nio.ByteBuffer

/** Byte accounting of one encoded/decoded frame (raw protobuf vs on-the-wire codec frame), for Phase 075. */
fun interface WireStatsListener {
    fun onFrame(outbound: Boolean, rawBytes: Int, wireBytes: Int)
}

/**
 * Phase 064 — the Protobuf + Zstd dictionary wire codec.
 *
 * Codec frame (bit-for-bit the Go relay's `backend/internal/codec`):
 * ```
 * [1 byte: codec << 4 | dictionary version][body: protobuf, or magicless zstd frame with chat_v1.zdict]
 * ```
 * Payloads larger than 48 bytes are compressed whenever that makes them smaller.
 *
 * Length-prefixed byte streams the client owns end-to-end (Nearby mesh, the chaos socket harness) use the spec's
 * fixed 4-byte big-endian length prefix ([encodeLengthPrefixed] / [LengthPrefixedReader]). The relay transports
 * keep the gateway's own outer framing: one WebSocket message per codec frame, or a uvarint prefix on the HTTP/3
 * stream (see `UvarintFraming`).
 */
class WireFrameCodec(
    private val compressor: ZstdDictionaryCompressor,
    private val stats: WireStatsListener? = null,
) : RelayFrameCodec {
    /** Serializes [message] into one codec frame. */
    fun encode(message: MessageLite): ByteArray {
        val raw = message.toByteArray()
        val frame = compressor.encode(raw)
        stats?.onFrame(outbound = true, rawBytes = raw.size, wireBytes = frame.size)
        return frame
    }

    /** Decodes a codec frame into its protobuf payload bytes. */
    fun decodePayload(frame: ByteArray): ByteArray {
        val raw = try {
            compressor.decode(frame)
        } catch (e: FrameCodecException) {
            throw TransportException("undecodable frame", e)
        }
        stats?.onFrame(outbound = false, rawBytes = raw.size, wireBytes = frame.size)
        return raw
    }

    override fun encodeClient(frame: ClientFrame): ByteArray = encode(frame)

    override fun decodeServer(frame: ByteArray): ServerFrame = parse(frame, ServerFrame::parseFrom)

    /** Server-side decoding of client frames (in-process gateways, tests, local mesh peers). */
    fun decodeClient(frame: ByteArray): ClientFrame = parse(frame, ClientFrame::parseFrom)

    private inline fun <T> parse(frame: ByteArray, parser: (ByteArray) -> T): T = try {
        parser(decodePayload(frame))
    } catch (e: InvalidProtocolBufferException) {
        throw TransportException("malformed protobuf frame", e)
    }

    /** `[4-byte big-endian length][codec frame]`. */
    fun encodeLengthPrefixed(message: MessageLite): ByteArray = lengthPrefix(encode(message))

    companion object {
        const val LENGTH_PREFIX_BYTES = 4

        fun lengthPrefix(frame: ByteArray): ByteArray =
            ByteBuffer.allocate(LENGTH_PREFIX_BYTES + frame.size).putInt(frame.size).put(frame).array()
    }
}

/** Incremental reader of `[4-byte big-endian length][codec frame]` streams; tolerates arbitrary chunking. */
class LengthPrefixedReader(private val maxFrame: Int = DEFAULT_MAX_FRAME) {
    private val header = ByteArray(WireFrameCodec.LENGTH_PREFIX_BYTES)
    private var headerFilled = 0
    private var frame: ByteArray? = null
    private var filled = 0

    fun feed(bytes: ByteArray, offset: Int = 0, count: Int = bytes.size): List<ByteArray> {
        val out = mutableListOf<ByteArray>()
        var i = offset
        val end = offset + count
        while (i < end) {
            val current = frame
            if (current == null) {
                header[headerFilled++] = bytes[i++]
                if (headerFilled == header.size) {
                    val length = ByteBuffer.wrap(header).int
                    if (length <= 0 || length > maxFrame) throw TransportException("frame length $length out of range")
                    frame = ByteArray(length)
                    filled = 0
                    headerFilled = 0
                }
            } else {
                val n = minOf(end - i, current.size - filled)
                System.arraycopy(bytes, i, current, filled, n)
                filled += n
                i += n
                if (filled == current.size) {
                    out += current
                    frame = null
                }
            }
        }
        return out
    }

    companion object {
        const val DEFAULT_MAX_FRAME = 256 shl 10
    }
}
