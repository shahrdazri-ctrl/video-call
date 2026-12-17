package com.aether.core.designsystem.wallpaper

import com.aether.core.designsystem.theme.prefs.ThemePreferences
import com.aether.core.designsystem.theme.prefs.ThemeResolver
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

class MeshWallpaperPresetTest {
    @Test
    fun `palette default defers to the palette mesh`() {
        assertNull(MeshWallpaperPreset.PaletteDefault.colors(dark = true))
        val resolved = ThemeResolver.resolve(ThemePreferences(), systemDark = true, dynamicSeed = null)
        assertNull(resolved.wallpaper.meshColors)
    }

    @Test
    fun `presets provide four colours per mode`() {
        MeshWallpaperPreset.entries.filter { it != MeshWallpaperPreset.PaletteDefault }.forEach { preset ->
            assertEquals(4, preset.colors(dark = true)?.size)
            assertNotEquals(preset.colors(dark = true), preset.colors(dark = false))
        }
        val resolved = ThemeResolver.resolve(ThemePreferences(meshWallpaper = MeshWallpaperPreset.Ember), systemDark = false, null)
        assertEquals(MeshWallpaperPreset.Ember.colors(dark = false), resolved.wallpaper.meshColors)
    }

    @Test
    fun `chat text scale is clamped and resolved`() {
        assertEquals(ThemePreferences.MAX_CHAT_TEXT_SCALE, ThemePreferences(chatTextScale = 9f).sanitized().chatTextScale)
        assertEquals(ThemePreferences.DEFAULT_CHAT_TEXT_SCALE, ThemePreferences(chatTextScale = Float.NaN).sanitized().chatTextScale)
        assertEquals(1.2f, ThemeResolver.resolve(ThemePreferences(chatTextScale = 1.2f), false, null).chatTextScale)
    }
}
