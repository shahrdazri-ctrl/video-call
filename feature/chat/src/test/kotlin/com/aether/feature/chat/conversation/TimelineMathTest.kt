package com.aether.feature.chat.conversation

import com.aether.core.designsystem.bubble.ClusterPosition
import com.aether.feature.chat.model.MessageKind
import com.aether.feature.chat.model.TimelineItem
import com.aether.feature.chat.testing.BASE_MILLIS
import com.aether.feature.chat.testing.item
import com.aether.feature.chat.testing.message
import java.time.LocalDate
import java.time.ZoneOffset
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class TimelineMathTest {
    @Test
    fun `messages from one sender within 90 seconds cluster into top middle bottom`() {
        val older = message(1, atMillis = BASE_MILLIS)
        val current = message(2, atMillis = BASE_MILLIS + 30_000)
        val newer = message(3, atMillis = BASE_MILLIS + 60_000)
        // Reverse layout: "older" neighbour is visually above.
        assertEquals(ClusterPosition.Middle, TimelineMath.clusterPosition(item(newer), current, item(older)))
        assertEquals(ClusterPosition.Top, TimelineMath.clusterPosition(item(current), older, null))
        assertEquals(ClusterPosition.Bottom, TimelineMath.clusterPosition(null, newer, item(current)))
    }

    @Test
    fun `gap over 90 seconds, sender change, or divider breaks the cluster`() {
        val a = message(1, atMillis = BASE_MILLIS)
        val late = message(2, atMillis = BASE_MILLIS + 91_000)
        val other = message(3, atMillis = BASE_MILLIS + 1_000, sender = "bob")
        val mine = message(4, atMillis = BASE_MILLIS + 1_000, outgoing = true)
        assertEquals(ClusterPosition.Single, TimelineMath.clusterPosition(null, late, item(a)))
        assertEquals(ClusterPosition.Single, TimelineMath.clusterPosition(null, other, item(a)))
        assertEquals(ClusterPosition.Single, TimelineMath.clusterPosition(null, mine, item(a)))
        assertEquals(ClusterPosition.Single, TimelineMath.clusterPosition(null, a, TimelineItem.DayDivider(1)))
    }

    @Test
    fun `system rows never cluster`() {
        val system = message(2, kind = MessageKind.SYSTEM)
        assertEquals(ClusterPosition.Single, TimelineMath.clusterPosition(null, system, item(message(1))))
    }

    @Test
    fun `group chats name the sender on the first incoming bubble only`() {
        val m = message(1)
        assertTrue(TimelineMath.showsSender(isGroup = true, m, ClusterPosition.Top))
        assertTrue(TimelineMath.showsSender(isGroup = true, m, ClusterPosition.Single))
        assertFalse(TimelineMath.showsSender(isGroup = true, m, ClusterPosition.Middle))
        assertFalse(TimelineMath.showsSender(isGroup = false, m, ClusterPosition.Top))
        assertFalse(TimelineMath.showsSender(isGroup = true, message(2, outgoing = true), ClusterPosition.Top))
    }

    @Test
    fun `index lookups find messages and the unread divider`() {
        val items = listOf(item(message(3)), TimelineItem.UnreadDivider(2), item(message(2)), null, TimelineItem.DayDivider(5))
        assertEquals(2, TimelineMath.indexOfMessage(items, message(2).id))
        assertEquals(-1, TimelineMath.indexOfMessage(items, message(9).id))
        assertEquals(1, TimelineMath.indexOfUnreadDivider(items))
    }

    @Test
    fun `date pill shows the day of the top visible row`() {
        val day = LocalDate.of(2026, 3, 4)
        val millis = day.atTime(10, 0).toInstant(ZoneOffset.UTC).toEpochMilli()
        val items = listOf(
            item(message(2, atMillis = millis)),
            TimelineItem.DayDivider(day.toEpochDay() - 1),
            item(message(1, atMillis = millis - 86_400_000)),
        )
        assertEquals(day.toEpochDay(), TimelineMath.pillDay(items, 0, ZoneOffset.UTC))
        assertEquals(day.toEpochDay() - 1, TimelineMath.pillDay(items, 1, ZoneOffset.UTC))
        assertNull(TimelineMath.pillDay(items, 7, ZoneOffset.UTC))
    }

    @Test
    fun `jump fab appears once scrolled past the live edge`() {
        assertFalse(TimelineMath.showJumpFab(0))
        assertFalse(TimelineMath.showJumpFab(TimelineMath.LIVE_EDGE_ROWS))
        assertTrue(TimelineMath.showJumpFab(TimelineMath.LIVE_EDGE_ROWS + 1))
    }

    @Test
    fun `read candidates are the newest message and visible incoming ones`() {
        val items = listOf(item(message(3, outgoing = true)), item(message(2)), TimelineItem.DayDivider(1), item(message(1)))
        val (newest, incoming) = TimelineMath.readCandidates(items, 0..1)
        assertEquals(message(3, outgoing = true).id, newest?.id)
        assertEquals(listOf(message(2).id), incoming.map { it.id })
    }

    @Test
    fun `voice run collects consecutive newer voice notes`() {
        val a = message(1, kind = MessageKind.VOICE_NOTE)
        val b = message(2, kind = MessageKind.VOICE_NOTE)
        val text = message(3)
        val c = message(4, kind = MessageKind.VOICE_NOTE)
        val snapshot = listOf(item(c), item(text), item(b), item(a))
        assertEquals(listOf(a.id, b.id), voiceRun(a, snapshot).map { it.id })
        assertEquals(listOf(c.id), voiceRun(c, snapshot).map { it.id })
    }
}
