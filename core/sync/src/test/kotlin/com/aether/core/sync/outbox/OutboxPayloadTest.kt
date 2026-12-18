package com.aether.core.sync.outbox

import com.aether.core.common.id.UlidGenerator
import com.aether.core.common.time.FakeClock
import java.io.IOException
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows

class OutboxPayloadTest {
    private val ulids = UlidGenerator(FakeClock())

    @Test
    fun `envelope round-trips`() {
        val group = ulids.next()
        val original = OutboxPayload.Envelope(ulids.next(), listOf("a", "b"), byteArrayOf(1, 2, 3), group, 4, 99L, selfSync = false)
        val decoded = OutboxPayload.decode(OutboxPayload.encode(original)) as OutboxPayload.Envelope
        assertEquals(original.envelopeId, decoded.envelopeId)
        assertEquals(original.recipients, decoded.recipients)
        assertArrayEquals(original.content, decoded.content)
        assertEquals(group, decoded.groupId)
        assertEquals(4, decoded.flags)
        assertEquals(99L, decoded.deliverAtMillis)
        assertEquals(false, decoded.selfSync)
    }

    @Test
    fun `story envelope keeps its distribution and expiry, and version 2 rows still decode`() {
        val distribution = ulids.next()
        val story = OutboxPayload.Envelope(
            ulids.next(),
            listOf("a"),
            byteArrayOf(7),
            senderKeyDistribution = distribution,
            expiresAtMillis = 86_400_000L,
        )
        val bytes = OutboxPayload.encode(story)
        val decoded = OutboxPayload.decode(bytes) as OutboxPayload.Envelope
        assertEquals(distribution, decoded.senderKeyDistribution)
        assertEquals(86_400_000L, decoded.expiresAtMillis)
        // A row queued by the previous release: version byte 2, no trailing expiry.
        val legacy = bytes.copyOf(bytes.size - Long.SIZE_BYTES).also { it[0] = 2 }
        val old = OutboxPayload.decode(legacy) as OutboxPayload.Envelope
        assertEquals(distribution, old.senderKeyDistribution)
        assertEquals(0L, old.expiresAtMillis)
    }

    @Test
    fun `receipt round-trips and corrupt payloads are rejected`() {
        val ids = List(5) { ulids.next() }
        val receipt = OutboxPayload.Receipt(3, ulids.next(), ulids.next(), ids)
        val bytes = OutboxPayload.encode(receipt)
        assertEquals(ids, (OutboxPayload.decode(bytes) as OutboxPayload.Receipt).messageIds)
        assertThrows<IOException> { OutboxPayload.decode(bytes.copyOf(bytes.size - 3)) }
        assertThrows<IOException> { OutboxPayload.decode(byteArrayOf(9, 1)) }
    }
}
