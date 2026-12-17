package com.aether.core.database.converter

import com.aether.core.database.model.MessageStatus
import com.aether.core.database.model.MessageType
import com.aether.core.database.model.OutboxPriority
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows

class EnumConvertersTest {
    private enum class Duplicated(override val code: Int) : CodedEnum { A(1), B(1) }

    @Test
    fun `every message type round trips through its stable code`() {
        MessageType.entries.forEach { assertEquals(it, EnumConverters.toMessageType(EnumConverters.fromMessageType(it))) }
        MessageStatus.entries.forEach { assertEquals(it, EnumConverters.toMessageStatus(EnumConverters.fromMessageStatus(it))) }
    }

    @Test
    fun `codes written by a newer app version decode to the fallback`() {
        assertEquals(MessageType.UNKNOWN, EnumConverters.toMessageType(9_999))
        assertEquals(OutboxPriority.P3_MEDIA_AND_BACKUP, EnumConverters.toOutboxPriority(42))
    }

    @Test
    fun `priority code is the lane number so ascending order drains P0 first`() {
        assertEquals(listOf(0, 1, 2, 3), OutboxPriority.entries.map { it.code })
    }

    @Test
    fun `duplicate codes are rejected at construction`() {
        assertThrows<IllegalArgumentException> { EnumCodec(Duplicated.entries, Duplicated.A) }
    }
}
