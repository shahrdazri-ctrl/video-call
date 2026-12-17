package com.aether.core.database.prefs

import java.io.File
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir

class AccessibilityPreferencesTest {
    @TempDir
    lateinit var dir: File

    @Test
    fun `options persist and drive the touch target size`() = runTest {
        val repo = AccessibilityPreferencesRepository(
            JsonPreferencesStore.create(
                file = { File(dir, "a.json") },
                serializer = AccessibilityPreferences.serializer(),
                defaultValue = AccessibilityPreferencesRepository.DEFAULT,
                scope = backgroundScope,
                tag = "t",
            ),
        )
        assertEquals(48, repo.preferences.first().minTouchTargetDp)
        repo.setHighContrastOutlines(true)
        repo.setReduceMotion(true)
        repo.setLargeTouchTargets(true)
        val prefs = repo.preferences.first()
        assertTrue(prefs.highContrastOutlines && prefs.reduceMotion)
        assertEquals(56, prefs.minTouchTargetDp)
    }
}
