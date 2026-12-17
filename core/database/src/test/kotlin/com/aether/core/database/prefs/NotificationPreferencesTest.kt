package com.aether.core.database.prefs

import java.io.File
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir

class NotificationPreferencesTest {
    @TempDir
    lateinit var dir: File

    private fun repo(scope: kotlinx.coroutines.CoroutineScope) = NotificationPreferencesRepository(
        JsonPreferencesStore.create(
            file = { File(dir, "n.json") },
            serializer = NotificationPreferences.serializer(),
            defaultValue = NotificationPreferencesRepository.DEFAULT,
            scope = scope,
            tag = "t",
            sanitize = NotificationPreferencesRepository.sanitize,
        ),
    )

    @Test
    fun `vibration patterns are bounded`() {
        val huge = VibrationPattern(List(40) { 900L }).sanitized()
        assertTrue(huge.timings.size <= VibrationPattern.MAX_SEGMENTS)
        assertTrue(huge.totalMillis <= VibrationPattern.MAX_TOTAL_MILLIS)
        assertEquals(VibrationPattern(listOf(0L, 2_000L)), VibrationPattern(listOf(-5L, 9_000L)).sanitized())
        assertEquals(listOf(2_000L), VibrationPattern(listOf(6_000L)).sanitized().timings)
        assertEquals(VibrationPattern.DEFAULT, VibrationPattern(emptyList()).sanitized())
    }

    @Test
    fun `chat changes bump the channel version and pick the right channel`() = runTest {
        val repo = repo(backgroundScope)
        repo.updateChat("c1") { it.copy(toneUri = "content://tone/1") }
        val first = repo.preferences.first().chats.getValue("c1")
        assertEquals(1, first.channelVersion)
        repo.updateChat("c1") { it.copy(vibration = VibrationPattern.LONG) }
        val prefs = repo.preferences.first()
        assertEquals(2, prefs.chats.getValue("c1").channelVersion)
        assertEquals("aether.chat.c1.v2", prefs.channelFor("c1", isGroup = false))
        assertEquals(NotificationChannelIds.groups(1), prefs.channelFor("other", isGroup = true))
        repo.removeChat("c1")
        assertEquals(NotificationChannelIds.messages(1), repo.preferences.first().channelFor("c1", isGroup = false))
    }

    @Test
    fun `global tone changes bump the global channel version`() = runTest {
        val repo = repo(backgroundScope)
        repo.setMessageTone(ChatNotificationSettings.SILENT_TONE)
        repo.setLockScreenPrivacy(LockScreenPrivacy.HideAllContent)
        val prefs = repo.preferences.first()
        assertEquals(2, prefs.globalChannelVersion)
        assertEquals(LockScreenPrivacy.HideAllContent, repo.lockScreenPrivacy.first())
        assertTrue(NotificationChannelIds.isManaged(prefs.channelFor("x", false)))
        assertFalse(NotificationChannelIds.isManaged("miscellaneous"))
    }
}
