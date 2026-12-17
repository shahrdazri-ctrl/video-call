package com.aether.core.designsystem.theme

import androidx.compose.ui.graphics.Color
import com.aether.core.designsystem.wallpaper.MeshWallpaperPreset
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class ChatThemeOverrideTest {
    @Test
    fun `keys map to design-system types and unknown keys are ignored`() {
        val override = ChatThemeOverride.fromKeys("SolarWarmth", 0xFF0D9488.toInt(), 0xFF0F766E.toInt(), "Aurora")
        assertEquals(AetherPalette.SolarWarmth, override.palette)
        assertEquals(MeshWallpaperPreset.Aurora, override.wallpaper)
        assertEquals(Color(0xFF0D9488), override.outgoingStart)
        val unknown = ChatThemeOverride.fromKeys("Gone", null, null, "Removed")
        assertNull(unknown.palette)
        assertTrue(unknown.isEmpty)
    }

    @Test
    fun `gradient override stays legible`() {
        val base = AetherColorSchemes.porcelainStudio
        val applied = ChatThemeOverride(outgoingStart = Color(0xFFFFFF00), outgoingEnd = Color(0xFFFFF59D)).apply(base)
        assertTrue(ContrastMath.contrastRatio(applied.onOutgoingBubble, applied.outgoingBubbleStart) >= WcagLevel.AA.minimumRatio)
        assertTrue(ContrastMath.contrastRatio(applied.onOutgoingBubble, applied.outgoingBubbleEnd) >= WcagLevel.AA.minimumRatio)
    }

    @Test
    fun `palette override replaces the base scheme`() {
        val applied = ChatThemeOverride(palette = AetherPalette.AmoledPitch).apply(AetherColorSchemes.porcelainStudio)
        assertEquals(AetherPalette.AmoledPitch, applied.palette)
    }
}
