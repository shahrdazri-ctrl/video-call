package com.aether.core.sync.share

import com.aether.core.sync.chat.VCard
import java.time.Instant
import java.time.ZoneId
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class IcsTest {
    private val stamp = Instant.parse("2026-12-17T09:00:00Z")

    @Test
    fun `timed events round-trip with escaping and folding`() {
        val event = CalendarEvent(
            uid = "e1@aether",
            title = "Fado night; doors, drinks & a very long title that certainly needs folding at seventy-five octets",
            start = Instant.parse("2026-12-19T21:00:00Z"),
            end = Instant.parse("2026-12-19T23:30:00Z"),
            location = "Tasca do Chico, Lisboa",
            description = "Line one\nLine two",
        )
        val ics = Ics.build(event, stamp)
        assertTrue(ics.lines().all { it.trimEnd('\r').toByteArray().size <= 75 })
        assertEquals(event, Ics.parse(ics))
    }

    @Test
    fun `all-day, TZID and floating times from other calendar apps`() {
        val allDay = Ics.parse(
            "BEGIN:VCALENDAR\r\nBEGIN:VEVENT\r\nUID:a\r\nSUMMARY:Holiday\r\nDTSTART;VALUE=DATE:20261225\r\nEND:VEVENT\r\nEND:VCALENDAR\r\n",
            ZoneId.of("Europe/Lisbon"),
        )!!
        assertTrue(allDay.allDay)
        assertEquals(Instant.parse("2026-12-25T00:00:00Z"), allDay.start)
        assertEquals(Instant.parse("2026-12-26T00:00:00Z"), allDay.end)
        val zoned = Ics.parse(
            "BEGIN:VEVENT\nUID:b\nSUMMARY:Call\nDTSTART;TZID=America/New_York:20260701T090000\n" +
                "DTEND;TZID=America/New_York:20260701T093000\nEND:VEVENT",
        )!!
        assertEquals(Instant.parse("2026-07-01T13:00:00Z"), zoned.start)
        assertEquals(ZoneId.of("America/New_York"), zoned.zone)
        assertFalse(zoned.allDay)
    }

    @Test
    fun `invites without uid, summary or start are rejected`() {
        assertNull(Ics.parse("BEGIN:VEVENT\nSUMMARY:x\nDTSTART:20260101T000000Z\nEND:VEVENT"))
        assertNull(Ics.parse("BEGIN:VEVENT\nUID:x\nDTSTART:20260101T000000Z\nEND:VEVENT"))
        assertNull(Ics.parse("BEGIN:VEVENT\nUID:x\nSUMMARY:x\nDTSTART:garbage\nEND:VEVENT"))
        assertNull(Ics.parse("not a calendar"))
    }

    @Test
    fun `vCards keep organization, read 4_0 tel URIs and unfold lines`() {
        val built = VCard.build("Ana Silva", listOf("+351 912 345 678"), listOf("ana@example.org"), "Aether, Lda")
        assertEquals("Aether, Lda", VCard.organization(built))
        assertTrue(VCard.isWellFormed(built))
        val v4 = "BEGIN:VCARD\r\nVERSION:4.0\r\nFN:Rui\r\n  Costa\r\nTEL;VALUE=uri;TYPE=cell:tel:+351-21-000-0000\r\nEND:VCARD\r\n"
        assertEquals("Rui Costa", VCard.displayName(v4))
        assertEquals(listOf("+351-21-000-0000"), VCard.phoneNumbers(v4))
        assertFalse(VCard.isWellFormed("BEGIN:VCARD\r\nEND:VCARD"))
    }
}
