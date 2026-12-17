package com.aether.feature.settings.notifications

import com.aether.core.database.prefs.ChatNotificationSettings
import com.aether.core.database.prefs.NotificationChannelIds
import com.aether.core.database.prefs.NotificationPreferences
import com.aether.core.database.prefs.VibrationPattern
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class NotificationPlanningTest {
    private val names = ChannelNames(messages = "Messages", groups = "Groups", unnamedChat = "Unnamed")

    @Test
    fun `plan creates versioned global channels and inherits defaults for custom chats`() {
        val prefs = NotificationPreferences(
            messageToneUri = "content://tone/1",
            globalChannelVersion = 3,
            chats = mapOf(
                "chatA" to ChatNotificationSettings(channelVersion = 2, highPriority = false),
                "chatB" to ChatNotificationSettings(toneUri = ChatNotificationSettings.SILENT_TONE, vibration = VibrationPattern.LONG),
            ),
        )
        val plan = ChannelPlanner.plan(prefs, mapOf("chatA" to "Alice"), names)

        assertEquals(listOf("aether.messages.v3", "aether.groups.v3"), plan.take(2).map { it.id })
        val a = plan.single { it.id == NotificationChannelIds.forChat("chatA", 2) }
        assertEquals("Alice", a.name)
        assertFalse(a.highImportance)
        assertEquals("content://tone/1", a.toneUri)
        assertEquals(VibrationPattern.DEFAULT, a.vibration)
        val b = plan.single { it.id == NotificationChannelIds.forChat("chatB", 1) }
        assertEquals("Unnamed", b.name)
        assertEquals(ChatNotificationSettings.SILENT_TONE, b.toneUri)
        assertEquals(VibrationPattern.LONG, b.vibration)
        assertEquals(NotificationChannelIds.GROUP_CUSTOM, b.groupId)
    }

    @Test
    fun `stale removes only managed channels that are no longer wanted`() {
        val wanted = ChannelPlanner.plan(NotificationPreferences(globalChannelVersion = 2), emptyMap(), names)
        val existing = listOf("aether.messages.v1", "aether.messages.v2", "aether.groups.v2", "aether.chat.x.v1", "aether.calls", "other")
        assertEquals(listOf("aether.messages.v1", "aether.chat.x.v1"), ChannelPlanner.stale(existing, wanted))
    }

    @Test
    fun `pulses round trip through the waveform`() {
        val pattern = VibrationPattern(listOf(0L, 100L, 50L, 200L))
        val pulses = PatternMath.pulses(pattern)
        assertEquals(listOf(Pulse(100, 50), Pulse(200, 0)), pulses)
        assertEquals(pattern, PatternMath.fromPulses(pulses))
    }

    @Test
    fun `fromPulses clamps lengths and caps pulse count`() {
        val many = List(10) { Pulse(onMillis = 5_000, gapMillis = 5_000) }
        val pattern = PatternMath.fromPulses(many)
        assertTrue(pattern.totalMillis <= VibrationPattern.MAX_TOTAL_MILLIS)
        assertTrue(pattern.timings.drop(1).all { it <= PatternMath.MAX_PULSE })
        assertEquals(VibrationPattern(emptyList()), PatternMath.fromPulses(emptyList()))
        assertEquals(PatternMath.MAX_PULSES, PatternMath.addPulse(List(PatternMath.MAX_PULSES) { Pulse(10, 10) }).size)
        assertEquals(1, PatternMath.addPulse(emptyList()).size)
    }

    @Test
    fun `tone picker results map to storage values`() {
        val default = "content://settings/system/notification_sound"
        assertEquals(ChatNotificationSettings.SILENT_TONE, ToneSelection.fromPicked(null, default))
        assertNull(ToneSelection.fromPicked(default, default))
        assertEquals("content://media/1", ToneSelection.fromPicked("content://media/1", default))
        assertEquals(default, ToneSelection.toExisting(null, default))
        assertNull(ToneSelection.toExisting(ChatNotificationSettings.SILENT_TONE, default))
        assertEquals(ToneTarget.chat("abc").let(ToneTarget::chatIdOf), "abc")
        assertNull(ToneTarget.chatIdOf(ToneTarget.MESSAGES))
    }

    @Test
    fun `ui state lists custom chats and offers only uncustomized chats`() {
        val prefs = NotificationPreferences(chats = mapOf("b" to ChatNotificationSettings(channelVersion = 1)))
        val state = prefs.toUiState(listOf(ChatOption("a", "Ann"), ChatOption("b", "Bob"))) { uri -> uri?.let { "T" } }
        assertEquals(listOf("b"), state.customChats.map { it.chatId })
        assertEquals("Bob", state.customChats.single().title)
        assertEquals(listOf("a"), state.chatOptions.map { it.chatId })
    }
}
