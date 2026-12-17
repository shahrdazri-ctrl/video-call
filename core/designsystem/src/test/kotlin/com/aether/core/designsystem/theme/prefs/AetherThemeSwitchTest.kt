package com.aether.core.designsystem.theme.prefs

import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.junit4.createComposeRule
import com.aether.core.designsystem.theme.AetherPalette
import com.aether.core.designsystem.theme.AetherTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class AetherThemeSwitchTest {

    @get:Rule
    val rule = createComposeRule()

    @Test
    fun switchingPreferencesRethemesWithoutRecreation() {
        val prefs = mutableStateOf(ThemePreferences(mode = ThemeMode.Dark))
        var seen: AetherPalette? = null
        var compositions = 0
        rule.setContent {
            AetherTheme(preferences = prefs.value, systemDark = false) {
                seen = AetherTheme.colors.palette
                compositions++
            }
        }
        assertEquals(AetherPalette.ObsidianVelvet, seen)
        prefs.value = prefs.value.copy(darkPalette = AetherPalette.AmoledPitch)
        rule.waitForIdle()
        assertEquals(AetherPalette.AmoledPitch, seen)
        prefs.value = prefs.value.copy(mode = ThemeMode.Light)
        rule.waitForIdle()
        assertEquals(AetherPalette.PorcelainStudio, seen)
        assertEquals(3, compositions)
    }
}
