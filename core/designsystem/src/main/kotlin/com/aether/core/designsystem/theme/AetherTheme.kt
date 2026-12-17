package com.aether.core.designsystem.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.platform.LocalContext

val LocalAetherColors = staticCompositionLocalOf { AetherColorSchemes.obsidianVelvet }

/** Accessors for the current Aether design tokens, mirroring `MaterialTheme`. */
object AetherTheme {
    val colors: AetherColorScheme
        @Composable @ReadOnlyComposable
        get() = LocalAetherColors.current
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
    content: @Composable () -> Unit,
) {
    val context = LocalContext.current
    val colors = remember(palette, dynamicColor, context) {
        val base = AetherColorSchemes.forPalette(palette)
        val seed = if (dynamicColor) DynamicColorBlending.systemSeed(context, palette.isDark) else null
        if (seed == null) base else DynamicColorBlending.blend(base, seed)
    }
    CompositionLocalProvider(LocalAetherColors provides colors) {
        MaterialTheme(colorScheme = remember(colors) { colors.toMaterialColorScheme() }, content = content)
    }
}
