package com.aether.core.designsystem.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import com.aether.core.designsystem.bubble.BubbleGeometry
import com.aether.core.designsystem.bubble.LocalAetherBubbleGeometry
import com.aether.core.designsystem.haptics.AetherHaptics
import com.aether.core.designsystem.haptics.LocalAetherHaptics
import com.aether.core.designsystem.haptics.rememberAetherHaptics
import com.aether.core.designsystem.motion.AetherMotionScheme
import com.aether.core.designsystem.motion.LocalAetherMotion
import com.aether.core.designsystem.motion.rememberAetherMotionScheme

val LocalAetherColors = staticCompositionLocalOf { AetherColorSchemes.obsidianVelvet }
val LocalAetherTypography = staticCompositionLocalOf { AetherTypography.forFontScale(1f) }

/** Accessors for the current Aether design tokens, mirroring `MaterialTheme`. */
object AetherTheme {
    val colors: AetherColorScheme
        @Composable @ReadOnlyComposable
        get() = LocalAetherColors.current

    val typography: AetherTypography
        @Composable @ReadOnlyComposable
        get() = LocalAetherTypography.current

    val motion: AetherMotionScheme
        @Composable @ReadOnlyComposable
        get() = LocalAetherMotion.current

    val haptics: AetherHaptics
        @Composable @ReadOnlyComposable
        get() = LocalAetherHaptics.current

    val bubbleGeometry: BubbleGeometry
        @Composable @ReadOnlyComposable
        get() = LocalAetherBubbleGeometry.current
}

/** Picks the default palette for the system dark/light mode. */
fun defaultPaletteFor(darkTheme: Boolean): AetherPalette =
    if (darkTheme) AetherPalette.ObsidianVelvet else AetherPalette.PorcelainStudio

/**
 * Root Aether theme. Resolves [palette] (optionally blended with Material You on API 31+) and provides it both as
 * Aether tokens and as a Material 3 color scheme.
 */
@Composable
fun AetherTheme(
    palette: AetherPalette = defaultPaletteFor(isSystemInDarkTheme()),
    dynamicColor: Boolean = false,
    hapticsEnabled: Boolean = true,
    content: @Composable () -> Unit,
) {
    val context = LocalContext.current
    val colors = remember(palette, dynamicColor, context) {
        val base = AetherColorSchemes.forPalette(palette)
        val seed = if (dynamicColor) DynamicColorBlending.systemSeed(context, palette.isDark) else null
        if (seed == null) base else DynamicColorBlending.blend(base, seed)
    }
    val fontScale = LocalDensity.current.fontScale
    val typography = remember(fontScale) { AetherTypography.forFontScale(fontScale) }
    val motion = rememberAetherMotionScheme()
    val haptics = rememberAetherHaptics(hapticsEnabled)
    CompositionLocalProvider(
        LocalAetherColors provides colors,
        LocalAetherTypography provides typography,
        LocalAetherMotion provides motion,
        LocalAetherHaptics provides haptics,
    ) {
        MaterialTheme(
            colorScheme = remember(colors) { colors.toMaterialColorScheme() },
            typography = remember(typography) { typography.toMaterialTypography() },
            content = content,
        )
    }
}
