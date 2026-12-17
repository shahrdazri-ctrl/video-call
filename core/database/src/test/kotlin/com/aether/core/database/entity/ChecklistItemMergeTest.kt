package com.aether.core.database.entity

import com.aether.core.common.id.Ulid
import java.time.Instant
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows

class ChecklistItemMergeTest {
    private val base = ChecklistItemEntity(
        id = Ulid.parse("01J00000000000000000000001"),
        messageId = Ulid.parse("01J00000000000000000000002"),
        text = "Passport",
        textHlc = 10,
        position = "a0",
        createdBy = "alice",
        createdAt = Instant.EPOCH,
    )

    @Test
    fun `concurrent edits of different fields both survive`() {
        val aliceChecks = base.copy(isChecked = true, checkedBy = "alice", checkedHlc = 20)
        val bobRenames = base.copy(text = "Passport + visa", textHlc = 21)

        val merged = aliceChecks.merge(bobRenames)

        assertEquals("Passport + visa", merged.text)
        assertTrue(merged.isChecked)
        assertEquals("alice", merged.checkedBy)
    }

    @Test
    fun `merge is commutative and idempotent`() {
        val a = base.copy(isChecked = true, checkedHlc = 30, position = "a5", positionHlc = 12)
        val b = base.copy(isChecked = false, checkedHlc = 31, text = "Tickets", textHlc = 11)

        assertEquals(a.merge(b), b.merge(a))
        assertEquals(a.merge(b), a.merge(b).merge(b))
        assertEquals(a, a.merge(a))
    }

    @Test
    fun `tombstones are sticky against later edits`() {
        val deleted = base.copy(isDeleted = true, deletedHlc = 15)
        val lateEdit = base.copy(text = "Revived?", textHlc = 99)

        assertTrue(deleted.merge(lateEdit).isDeleted)
        assertTrue(lateEdit.merge(deleted).isDeleted)
    }

    @Test
    fun `merging different items is rejected`() {
        assertThrows<IllegalArgumentException> { base.merge(base.copy(id = Ulid.parse("01J00000000000000000000003"))) }
    }
}
