package com.aether.core.designsystem.wallpaper

import androidx.compose.ui.graphics.Color
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.persistentListOf
import kotlinx.serialization.Serializable

/**
 * Curated animated mesh wallpapers (Phase 170 gallery). [PaletteDefault] follows the active palette's own mesh
 * colours; every other preset supplies four control colours with separate dark and light variants so the wallpaper
 * stays calm behind bubbles in either mode.
 */
@Serializable
enum class MeshWallpaperPreset(private val dark: List<Long>?, private val light: List<Long>?) {
    PaletteDefault(null, null),
    Aurora(listOf(0xFF0B3D2E, 0xFF155E63, 0xFF2D1B69, 0xFF0F172A), listOf(0xFFD1FAE5, 0xFFCCFBF1, 0xFFE0E7FF, 0xFFF0FDFA)),
    Lagoon(listOf(0xFF0C2A4A, 0xFF0E4A6B, 0xFF0B6E79, 0xFF102A43), listOf(0xFFE0F2FE, 0xFFCFFAFE, 0xFFDBEAFE, 0xFFF0F9FF)),
    Ember(listOf(0xFF3B0D0C, 0xFF7C2D12, 0xFF451A03, 0xFF1C1917), listOf(0xFFFFEDD5, 0xFFFEE2E2, 0xFFFEF3C7, 0xFFFFF7ED)),
    Orchid(listOf(0xFF2E1065, 0xFF581C87, 0xFF701A75, 0xFF1E1B4B), listOf(0xFFF3E8FF, 0xFFFAE8FF, 0xFFEDE9FE, 0xFFFDF4FF)),
    Nocturne(listOf(0xFF020617, 0xFF0F172A, 0xFF1E293B, 0xFF111827), listOf(0xFFF1F5F9, 0xFFE2E8F0, 0xFFF8FAFC, 0xFFE5E7EB)),
    ;

    /** The four mesh colours for the given mode, or `null` to use the palette's own mesh. */
    fun colors(dark: Boolean): ImmutableList<Color>? {
        val source = (if (dark) this.dark else light) ?: return null
        return persistentListOf(Color(source[0]), Color(source[1]), Color(source[2]), Color(source[3]))
    }
}
