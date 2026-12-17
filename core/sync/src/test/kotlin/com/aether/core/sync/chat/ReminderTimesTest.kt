package com.aether.core.sync.chat

import java.time.Instant
import java.time.ZoneId
import java.time.ZonedDateTime
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

/** Phase 097 — "Remind me" presets resolve in the user's zone. */
class ReminderTimesTest {
    private val zone = ZoneId.of("Asia/Kolkata")

    private fun at(text: String): Instant = ZonedDateTime.parse(text).toInstant()

    @Test
    fun presetsResolveRelativeToLocalTime() {
        val afternoon = at("2026-03-10T15:30:00+05:30[Asia/Kolkata]")
        assertEquals(afternoon.plusSeconds(3_600), ReminderTimes.resolve(ReminderPreset.IN_ONE_HOUR, afternoon, zone))
        assertEquals(at("2026-03-10T20:00:00+05:30[Asia/Kolkata]"), ReminderTimes.resolve(ReminderPreset.TONIGHT, afternoon, zone))
        assertEquals(at("2026-03-11T09:00:00+05:30[Asia/Kolkata]"), ReminderTimes.resolve(ReminderPreset.TOMORROW_MORNING, afternoon, zone))
    }

    @Test
    fun tonightAfterEightRollsToTheNextEvening() {
        val late = at("2026-03-10T22:15:00+05:30[Asia/Kolkata]")
        assertEquals(at("2026-03-11T20:00:00+05:30[Asia/Kolkata]"), ReminderTimes.resolve(ReminderPreset.TONIGHT, late, zone))
    }
}
