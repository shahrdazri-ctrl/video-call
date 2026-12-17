package com.aether.core.network.transport

import kotlin.random.Random
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows

class UvarintFramingTest {
    @Test
    fun `prefix matches Go binary AppendUvarint`() {
        assertArrayEquals(byteArrayOf(1, 9), UvarintFraming.encode(byteArrayOf(9)))
        val big = UvarintFraming.encode(ByteArray(300))
        assertEquals(0xAC.toByte(), big[0])
        assertEquals(0x02.toByte(), big[1])
        assertEquals(302, big.size)
    }

    @Test
    fun `decoder reassembles frames split at arbitrary boundaries`() {
        val random = Random(42)
        val frames = List(50) { ByteArray(random.nextInt(1, 2_000)) { random.nextInt().toByte() } }
        val stream = frames.fold(ByteArray(0)) { acc, f -> acc + UvarintFraming.encode(f) }
        val decoder = UvarintFraming.Decoder()
        val out = mutableListOf<ByteArray>()
        var pos = 0
        while (pos < stream.size) {
            val n = minOf(random.nextInt(1, 700), stream.size - pos)
            out += decoder.feed(stream, pos, n)
            pos += n
        }
        assertEquals(frames.size, out.size)
        frames.zip(out).forEach { (a, b) -> assertArrayEquals(a, b) }
    }

    @Test
    fun `rejects zero length and oversized frames`() {
        assertThrows<TransportException> { UvarintFraming.Decoder().feed(byteArrayOf(0)) }
        assertThrows<TransportException> { UvarintFraming.Decoder(maxFrame = 10).feed(byteArrayOf(11)) }
        assertThrows<IllegalArgumentException> { UvarintFraming.encode(ByteArray(RelayProtocol.MAX_FRAME_SIZE + 1)) }
    }
}
