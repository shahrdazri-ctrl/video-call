package com.aether.core.network.codec

import com.aether.core.network.transport.TransportException
import com.aether.core.proto.wire.ClientFrame
import com.aether.core.proto.wire.clientFrame
import com.aether.core.proto.wire.encryptedMessage
import com.google.protobuf.ByteString
import java.io.File
import kotlin.random.Random
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows

class WireFrameCodecTest {
    private val dictionary = File("src/main/assets/zdict/chat_v1.zdict").readBytes()
    private val compressor = ZstdDictionaryCompressor({ v -> dictionary.takeIf { v == FrameHeader.DICT_CHAT_V1 } })
    private val counted = mutableListOf<Triple<Boolean, Int, Int>>()
    private val codec = WireFrameCodec(compressor) { out, raw, wire -> counted += Triple(out, raw, wire) }

    @AfterEach
    fun tearDown() = compressor.close()

    private fun uvarintPairs(raw: ByteArray): List<ByteArray> {
        val out = mutableListOf<ByteArray>()
        var pos = 0
        while (pos < raw.size) {
            var len = 0
            var shift = 0
            while (true) {
                val b = raw[pos++].toInt() and 0xFF
                len = len or ((b and 0x7F) shl shift)
                shift += 7
                if (b < 0x80) break
            }
            out += raw.copyOfRange(pos, pos + len)
            pos += len
        }
        return out
    }

    @Test
    fun `decodes golden frames produced by the Go relay codec`() {
        val raw = checkNotNull(javaClass.getResourceAsStream("/zdict/go_frames_v1.bin")).use { it.readBytes() }
        val items = uvarintPairs(raw).chunked(2)
        assertEquals(11, items.size)
        items.forEach { (payload, frame) ->
            assertArrayEquals(payload, codec.decodePayload(frame))
            val compressed = FrameHeader.codec(frame[0]) == FrameHeader.CODEC_ZSTD_DICT
            assertEquals(payload.size > FrameHeader.MIN_COMPRESS_SIZE, compressed)
            // Kotlin's own frames for the same payloads decode identically (libzstd vs klauspost encoders differ in bytes).
            assertArrayEquals(payload, codec.decodePayload(compressor.encode(payload)))
        }
    }

    @Test
    fun `client frames round-trip and stats count raw versus wire bytes`() {
        val frame = clientFrame {
            seq = 7
            send = encryptedMessage {
                id = ByteString.copyFrom(ByteArray(16) { it.toByte() })
                recipient = ByteString.copyFrom(ByteArray(16) { 1 })
                ciphertext = ByteString.copyFromUtf8("see you at the station at seven, bring the tickets please ".repeat(3))
            }
        }
        val wire = codec.encode(frame)
        assertEquals(frame, codec.decodeClient(wire))
        val (outbound, raw, wireBytes) = counted.first()
        assertTrue(outbound)
        assertEquals(frame.serializedSize, raw)
        assertEquals(wire.size, wireBytes)
        assertTrue(wireBytes < raw)
        assertTrue(!counted[1].first)
    }

    @Test
    fun `length prefixed streams use a 4 byte big endian prefix and survive arbitrary chunking`() {
        val frames = List(30) { i ->
            clientFrame {
                seq = i
                send = encryptedMessage { ciphertext = ByteString.copyFrom(ByteArray(i * 13) { 3 }) }
            }
        }
        val stream = frames.fold(ByteArray(0)) { acc, f -> acc + codec.encodeLengthPrefixed(f) }
        val first = codec.encodeLengthPrefixed(frames[0])
        assertEquals(first.size - 4, (first[0].toInt() shl 24) or (first[1].toInt() shl 16) or (first[2].toInt() shl 8) or first[3].toInt())
        val reader = LengthPrefixedReader()
        val random = Random(1)
        val decoded = mutableListOf<ClientFrame>()
        var pos = 0
        while (pos < stream.size) {
            val n = minOf(random.nextInt(1, 40), stream.size - pos)
            reader.feed(stream, pos, n).forEach { decoded += codec.decodeClient(it) }
            pos += n
        }
        assertEquals(frames, decoded)
        assertThrows<TransportException> { LengthPrefixedReader(maxFrame = 8).feed(byteArrayOf(0, 0, 0, 9)) }
    }

    @Test
    fun `relay stream framing matches the gateway's relay_AppendFrame bytes`() {
        // Golden from backend/internal/relay TestStreamFramingIsFourByteBigEndian: a 300-byte frame.
        val framed = WireFrameCodec.lengthPrefix(ByteArray(300) { 0xAB.toByte() })
        assertEquals(listOf(0x00, 0x00, 0x01, 0x2C), framed.take(4).map { it.toInt() and 0xFF })
        assertEquals(304, framed.size)
        assertEquals(300, LengthPrefixedReader().feed(framed).single().size)
        assertThrows<TransportException> { LengthPrefixedReader().feed(byteArrayOf(0, 0, 0, 0)) }
    }

    @Test
    fun `corrupt frames surface as transport exceptions`() {
        assertThrows<TransportException> { codec.decodeClient(byteArrayOf(0x1F, 1, 2)) }
        assertThrows<TransportException> { codec.decodeClient(byteArrayOf(0x00, 0x0A, 0x7F)) }
    }
}
