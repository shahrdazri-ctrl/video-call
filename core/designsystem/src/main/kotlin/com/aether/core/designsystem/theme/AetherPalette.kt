package com.aether.core.designsystem.theme

/** The five first-class handcrafted Aether palettes (master prompt §3). */
enum class AetherPalette(val isDark: Boolean) {
    /** Default dark: deep charcoal-indigo canvas with indigo outgoing gradient and emerald accent. */
    ObsidianVelvet(isDark = true),

    /** Battery-saver dark: true-black canvas with hairline-bordered cards. */
    AmoledPitch(isDark = true),

    /** Default light: warm alabaster canvas, white cards, soft indigo outgoing bubbles. */
    PorcelainStudio(isDark = false),

    /** Deep pine canvas with sage glass and jade outgoing accent. */
    BotanicalDusk(isDark = true),

    /** Sandstone light canvas with terracotta outgoing accent. */
    SolarWarmth(isDark = false),
}
