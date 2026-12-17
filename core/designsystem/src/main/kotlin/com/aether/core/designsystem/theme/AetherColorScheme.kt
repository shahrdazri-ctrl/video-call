package com.aether.core.designsystem.theme

import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.persistentListOf

/**
 * Semantic color tokens for every Aether surface. Components never reference raw hex values, only these roles,
 * so all five palettes, dynamic Material You blends and custom accent hues flow through one type.
 */
@Immutable
data class AetherColorScheme(
    val palette: AetherPalette,
    val isDark: Boolean,
    /** Window background behind all content. */
    val canvas: Color,
    /** Opaque card / list surface. */
    val surface: Color,
    /** Raised opaque surface (menus, sheets on API 26–30). */
    val surfaceElevated: Color,
    /** Frosted glass tint drawn over a blurred backdrop (alpha encodes the spec'd translucency). */
    val surfaceGlass: Color,
    /** 1dp hairline borders and dividers. */
    val hairline: Color,
    /** Primary ink for body text and icons. */
    val ink: Color,
    /** Secondary ink for supporting text (still AA on canvas and surfaces). */
    val inkSecondary: Color,
    /** Tertiary ink for disabled glyphs and placeholders (non-text contrast only). */
    val inkTertiary: Color,
    val outgoingBubbleStart: Color,
    val outgoingBubbleEnd: Color,
    val onOutgoingBubble: Color,
    val onOutgoingBubbleSecondary: Color,
    val incomingBubble: Color,
    val onIncomingBubble: Color,
    val onIncomingBubbleSecondary: Color,
    /** Read-receipt tick color rendered on top of outgoing bubbles. */
    val tickRead: Color,
    val accent: Color,
    val onAccent: Color,
    val alert: Color,
    val onAlert: Color,
    val error: Color,
    val onError: Color,
    val online: Color,
    val storyRingStart: Color,
    val storyRingEnd: Color,
    val storySeen: Color,
    val closeFriends: Color,
    val scrim: Color,
    val shimmerBase: Color,
    val shimmerHighlight: Color,
    /** Four control colors for the procedural mesh wallpaper (Phase 027). */
    val meshColors: ImmutableList<Color>,
) {
    /** Diagonal outgoing bubble fill. */
    val outgoingBubbleBrush: Brush
        get() = Brush.linearGradient(listOf(outgoingBubbleStart, outgoingBubbleEnd))

    /** Sweep colors for an unseen story halo. */
    val storyRingColors: ImmutableList<Color>
        get() = persistentListOf(storyRingStart, storyRingEnd, storyRingStart)
}

/** Factory for the five handcrafted palettes. Values come verbatim from master prompt §3 where specified. */
object AetherColorSchemes {

    fun forPalette(palette: AetherPalette, highContrastBubbles: Boolean = false): AetherColorScheme = when (palette) {
        AetherPalette.ObsidianVelvet -> obsidianVelvet
        AetherPalette.AmoledPitch -> amoledPitch
        AetherPalette.PorcelainStudio -> if (highContrastBubbles) porcelainStudioHighContrast else porcelainStudio
        AetherPalette.BotanicalDusk -> botanicalDusk
        AetherPalette.SolarWarmth -> solarWarmth
    }

    val obsidianVelvet = AetherColorScheme(
        palette = AetherPalette.ObsidianVelvet,
        isDark = true,
        canvas = Color(0xFF0B0D12),
        surface = Color(0xFF141821),
        surfaceElevated = Color(0xFF1A1F2B),
        surfaceGlass = Color(0xFF141821).copy(alpha = 0.82f),
        hairline = Color(0xFF262C3A),
        ink = Color(0xFFF3F4F6),
        inkSecondary = Color(0xFF9CA3AF),
        inkTertiary = Color(0xFF6B7280),
        outgoingBubbleStart = Color(0xFF2563EB),
        outgoingBubbleEnd = Color(0xFF4F46E5),
        onOutgoingBubble = Color(0xFFFFFFFF),
        onOutgoingBubbleSecondary = Color(0xFFF5F8FF),
        incomingBubble = Color(0xFF1C212E),
        onIncomingBubble = Color(0xFFF3F4F6),
        onIncomingBubbleSecondary = Color(0xFF9CA3AF),
        tickRead = Color(0xFFCFFAFE),
        accent = Color(0xFF10B981),
        onAccent = Color(0xFF0B0D12),
        alert = Color(0xFFF59E0B),
        onAlert = Color(0xFF0B0D12),
        error = Color(0xFFF87171),
        onError = Color(0xFF0B0D12),
        online = Color(0xFF10B981),
        storyRingStart = Color(0xFF6366F1),
        storyRingEnd = Color(0xFFEC4899),
        storySeen = Color(0xFF374151),
        closeFriends = Color(0xFF10B981),
        scrim = Color(0xFF000000).copy(alpha = 0.56f),
        shimmerBase = Color(0xFF161A24),
        shimmerHighlight = Color(0xFF232937),
        meshColors = persistentListOf(Color(0xFF0B0D12), Color(0xFF1E1B4B), Color(0xFF0F2A44), Color(0xFF052E2B)),
    )

    val amoledPitch = AetherColorScheme(
        palette = AetherPalette.AmoledPitch,
        isDark = true,
        canvas = Color(0xFF000000),
        surface = Color(0xFF0E1117),
        surfaceElevated = Color(0xFF0E1117),
        surfaceGlass = Color(0xFF0E1117).copy(alpha = 0.88f),
        hairline = Color(0xFF1F2937),
        ink = Color(0xFFF9FAFB),
        inkSecondary = Color(0xFF9CA3AF),
        inkTertiary = Color(0xFF6B7280),
        outgoingBubbleStart = Color(0xFF2563EB),
        outgoingBubbleEnd = Color(0xFF4F46E5),
        onOutgoingBubble = Color(0xFFFFFFFF),
        onOutgoingBubbleSecondary = Color(0xFFF5F8FF),
        incomingBubble = Color(0xFF0E1117),
        onIncomingBubble = Color(0xFFF9FAFB),
        onIncomingBubbleSecondary = Color(0xFF9CA3AF),
        tickRead = Color(0xFFCFFAFE),
        accent = Color(0xFF34D399),
        onAccent = Color(0xFF000000),
        alert = Color(0xFFFBBF24),
        onAlert = Color(0xFF000000),
        error = Color(0xFFF87171),
        onError = Color(0xFF000000),
        online = Color(0xFF34D399),
        storyRingStart = Color(0xFF6366F1),
        storyRingEnd = Color(0xFFEC4899),
        storySeen = Color(0xFF1F2937),
        closeFriends = Color(0xFF34D399),
        scrim = Color(0xFF000000).copy(alpha = 0.72f),
        shimmerBase = Color(0xFF0B0E13),
        shimmerHighlight = Color(0xFF1A1F29),
        meshColors = persistentListOf(Color(0xFF000000), Color(0xFF0B1020), Color(0xFF0A0F1A), Color(0xFF02140F)),
    )

    val porcelainStudio = AetherColorScheme(
        palette = AetherPalette.PorcelainStudio,
        isDark = false,
        canvas = Color(0xFFF8F9FB),
        surface = Color(0xFFFFFFFF),
        surfaceElevated = Color(0xFFFFFFFF),
        surfaceGlass = Color(0xFFFFFFFF).copy(alpha = 0.78f),
        hairline = Color(0xFFE2E8F0),
        ink = Color(0xFF0F172A),
        inkSecondary = Color(0xFF475569),
        inkTertiary = Color(0xFF94A3B8),
        outgoingBubbleStart = Color(0xFFEEF2FF),
        outgoingBubbleEnd = Color(0xFFE0E7FF),
        onOutgoingBubble = Color(0xFF1E1B4B),
        onOutgoingBubbleSecondary = Color(0xFF3730A3),
        incomingBubble = Color(0xFFFFFFFF),
        onIncomingBubble = Color(0xFF0F172A),
        onIncomingBubbleSecondary = Color(0xFF475569),
        tickRead = Color(0xFF4F46E5),
        accent = Color(0xFF047857),
        onAccent = Color(0xFFFFFFFF),
        alert = Color(0xFFB45309),
        onAlert = Color(0xFFFFFFFF),
        error = Color(0xFFB91C1C),
        onError = Color(0xFFFFFFFF),
        online = Color(0xFF059669),
        storyRingStart = Color(0xFF4F46E5),
        storyRingEnd = Color(0xFFDB2777),
        storySeen = Color(0xFFCBD5E1),
        closeFriends = Color(0xFF059669),
        scrim = Color(0xFF0F172A).copy(alpha = 0.32f),
        shimmerBase = Color(0xFFEEF0F4),
        shimmerHighlight = Color(0xFFFFFFFF),
        meshColors = persistentListOf(Color(0xFFF8F9FB), Color(0xFFE0E7FF), Color(0xFFFCE7F3), Color(0xFFD1FAE5)),
    )

    /** Porcelain with the spec's rich slate (`#1E293B`) high-contrast outgoing bubble option. */
    val porcelainStudioHighContrast = porcelainStudio.copy(
        outgoingBubbleStart = Color(0xFF1E293B),
        outgoingBubbleEnd = Color(0xFF334155),
        onOutgoingBubble = Color(0xFFF8FAFC),
        onOutgoingBubbleSecondary = Color(0xFFE2E8F0),
        tickRead = Color(0xFF7DD3FC),
    )

    val botanicalDusk = AetherColorScheme(
        palette = AetherPalette.BotanicalDusk,
        isDark = true,
        canvas = Color(0xFF0A1412),
        surface = Color(0xFF132420),
        surfaceElevated = Color(0xFF182D28),
        surfaceGlass = Color(0xFF132420).copy(alpha = 0.82f),
        hairline = Color(0xFF1F3832),
        ink = Color(0xFFECFDF5),
        inkSecondary = Color(0xFFA7C4BC),
        inkTertiary = Color(0xFF5F7F77),
        outgoingBubbleStart = Color(0xFF0D9488),
        outgoingBubbleEnd = Color(0xFF14B8A6),
        onOutgoingBubble = Color(0xFF011A17),
        onOutgoingBubbleSecondary = Color(0xFF011A17),
        incomingBubble = Color(0xFF132420),
        onIncomingBubble = Color(0xFFECFDF5),
        onIncomingBubbleSecondary = Color(0xFFA7C4BC),
        tickRead = Color(0xFF0F172A),
        accent = Color(0xFF6EE7B7),
        onAccent = Color(0xFF0A1412),
        alert = Color(0xFFFBBF24),
        onAlert = Color(0xFF0A1412),
        error = Color(0xFFFCA5A5),
        onError = Color(0xFF0A1412),
        online = Color(0xFF6EE7B7),
        storyRingStart = Color(0xFF14B8A6),
        storyRingEnd = Color(0xFFA3E635),
        storySeen = Color(0xFF2A4740),
        closeFriends = Color(0xFF10B981),
        scrim = Color(0xFF000000).copy(alpha = 0.56f),
        shimmerBase = Color(0xFF10201C),
        shimmerHighlight = Color(0xFF1C3330),
        meshColors = persistentListOf(Color(0xFF0A1412), Color(0xFF0F3D36), Color(0xFF1A2E1A), Color(0xFF132420)),
    )

    val solarWarmth = AetherColorScheme(
        palette = AetherPalette.SolarWarmth,
        isDark = false,
        canvas = Color(0xFFFAF6F0),
        surface = Color(0xFFFFFFFF),
        surfaceElevated = Color(0xFFFFFFFF),
        surfaceGlass = Color(0xFFFFFBF5).copy(alpha = 0.78f),
        hairline = Color(0xFFEADFD0),
        ink = Color(0xFF1C1917),
        inkSecondary = Color(0xFF57534E),
        inkTertiary = Color(0xFFA8A29E),
        outgoingBubbleStart = Color(0xFFC2410C),
        outgoingBubbleEnd = Color(0xFF9A3412),
        onOutgoingBubble = Color(0xFFFFFFFF),
        onOutgoingBubbleSecondary = Color(0xFFFFFAF5),
        incomingBubble = Color(0xFFFFFFFF),
        onIncomingBubble = Color(0xFF1C1917),
        onIncomingBubbleSecondary = Color(0xFF57534E),
        tickRead = Color(0xFFFEF3C7),
        accent = Color(0xFFB45309),
        onAccent = Color(0xFFFFFFFF),
        alert = Color(0xFFB45309),
        onAlert = Color(0xFFFFFFFF),
        error = Color(0xFFB91C1C),
        onError = Color(0xFFFFFFFF),
        online = Color(0xFF15803D),
        storyRingStart = Color(0xFFEA580C),
        storyRingEnd = Color(0xFFDB2777),
        storySeen = Color(0xFFD6CCBF),
        closeFriends = Color(0xFF059669),
        scrim = Color(0xFF1C1917).copy(alpha = 0.32f),
        shimmerBase = Color(0xFFF1EAE0),
        shimmerHighlight = Color(0xFFFFFCF7),
        meshColors = persistentListOf(Color(0xFFFAF6F0), Color(0xFFFED7AA), Color(0xFFFECDD3), Color(0xFFFEF3C7)),
    )

    val all: ImmutableList<AetherColorScheme> =
        persistentListOf(obsidianVelvet, amoledPitch, porcelainStudio, porcelainStudioHighContrast, botanicalDusk, solarWarmth)
}
