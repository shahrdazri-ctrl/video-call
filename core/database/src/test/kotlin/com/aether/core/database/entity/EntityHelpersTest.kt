package com.aether.core.database.entity

import com.aether.core.common.id.Ulid
import com.aether.core.database.model.CallDirection
import com.aether.core.database.model.CallOutcome
import com.aether.core.database.model.CallType
import com.aether.core.database.model.toImmutableBytes
import java.time.Instant
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class EntityHelpersTest {
    @Test
    fun `call duration counts only connected time`() {
        val log = CallLogEntity(
            id = Ulid.parse("01J00000000000000000000001"),
            callId = "c1",
            direction = CallDirection.OUTGOING,
            type = CallType.VOICE,
            outcome = CallOutcome.ANSWERED,
            startedAt = Instant.ofEpochSecond(100),
            connectedAt = Instant.ofEpochSecond(110),
            endedAt = Instant.ofEpochSecond(175),
        )
        assertEquals(65, log.durationSeconds)
        assertEquals(0, log.copy(connectedAt = null).durationSeconds)
    }

    @Test
    fun `group permission flags`() {
        val mask = GroupPermissions.DEFAULT
        assertTrue(GroupPermissions.has(mask, GroupPermissions.SEND_MESSAGES))
        assertFalse(GroupPermissions.has(mask, GroupPermissions.EDIT_GROUP_INFO))
        assertFalse(GroupPermissions.has(mask, GroupPermissions.SEND_MESSAGES or GroupPermissions.ADD_MEMBERS))
    }

    @Test
    fun `immutable bytes compare by content and never print it`() {
        val source = byteArrayOf(1, 2, 3)
        val a = source.toImmutableBytes()
        source[0] = 9
        assertEquals(byteArrayOf(1, 2, 3).toImmutableBytes(), a)
        assertEquals(byteArrayOf(1, 2, 3).toImmutableBytes().hashCode(), a.hashCode())
        assertNotEquals(byteArrayOf(1, 2).toImmutableBytes(), a)
        assertEquals("ImmutableBytes(size=3)", a.toString())
        a.toByteArray().fill(0)
        assertEquals(1.toByte(), a.toByteArray()[0])
    }
}
