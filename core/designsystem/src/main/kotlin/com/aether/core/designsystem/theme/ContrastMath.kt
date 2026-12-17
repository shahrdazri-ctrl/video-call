package com.aether.core.designsystem.theme

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.lerp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow

/** WCAG 2.x success levels for text contrast (1.4.3 / 1.4.6) and non-text UI contrast (1.4.11). */
enum class WcagLevel(val minimumRatio: Double) {
    /** Non-text UI components and large text AA (3:1). */
    UiComponent(3.0),

    /** Normal body text AA (4.5:1). */
    AA(4.5),

    /** Normal body text AAA (7:1). */
    AAA(7.0),
}

/**
 * Pure WCAG 2.x relative-luminance and contrast-ratio math (sRGB, D65), independent of Android so it can be
 * unit-tested on the JVM and reused at runtime to repair blended dynamic palettes.
 */
object ContrastMath {
    private const val LINEAR_THRESHOLD = 0.04045
    private const val LINEAR_DIVISOR = 12.92
    private const val GAMMA_OFFSET = 0.055
    private const val GAMMA_DIVISOR = 1.055
    private const val GAMMA = 2.4
    private const val RED_WEIGHT = 0.2126
    private const val GREEN_WEIGHT = 0.7152
    private const val BLUE_WEIGHT = 0.0722
    private const val FLARE = 0.05
    private const val REPAIR_STEPS = 64

    /** Linearises one gamma-encoded sRGB channel in [0, 1]. */
    fun linearize(channel: Double): Double =
        if (channel <= LINEAR_THRESHOLD) channel / LINEAR_DIVISOR else ((channel + GAMMA_OFFSET) / GAMMA_DIVISOR).pow(GAMMA)

    /** WCAG relative luminance of an opaque sRGB color given as 0..255 channels. */
    fun relativeLuminance(red: Int, green: Int, blue: Int): Double =
        RED_WEIGHT * linearize(red / 255.0) + GREEN_WEIGHT * linearize(green / 255.0) + BLUE_WEIGHT * linearize(blue / 255.0)

    /** Relative luminance of a Compose [Color]; translucent colors must be composited first (see [contrastRatio]). */
    fun relativeLuminance(color: Color): Double = relativeLuminance(
        red = (color.red * 255f + 0.5f).toInt(),
        green = (color.green * 255f + 0.5f).toInt(),
        blue = (color.blue * 255f + 0.5f).toInt(),
    )

    /** Contrast ratio from two luminances, in [1, 21]. */
    fun contrastRatio(luminanceA: Double, luminanceB: Double): Double =
        (max(luminanceA, luminanceB) + FLARE) / (min(luminanceA, luminanceB) + FLARE)

    /**
     * Contrast of [foreground] over [background]. A translucent foreground is composited over the background and a
     * translucent background is composited over [backdrop] first, which is how the pixels are actually perceived.
     */
    fun contrastRatio(foreground: Color, background: Color, backdrop: Color = Color.Black): Double {
        val opaqueBackground = if (background.alpha < 1f) background.compositeOver(backdrop) else background
        val opaqueForeground = if (foreground.alpha < 1f) foreground.compositeOver(opaqueBackground) else foreground
        return contrastRatio(relativeLuminance(opaqueForeground), relativeLuminance(opaqueBackground))
    }

    fun meets(foreground: Color, background: Color, level: WcagLevel): Boolean =
        contrastRatio(foreground, background) >= level.minimumRatio

    /**
     * Returns [foreground] unchanged when it already reaches [minimumRatio] against every color in [backgrounds];
     * otherwise moves it in small steps towards white or black (whichever pole gives more headroom) until it does.
     * Hue is preserved as long as possible, so a dynamic-color accent stays recognisable after repair.
     */
    fun ensureContrast(foreground: Color, backgrounds: List<Color>, minimumRatio: Double): Color {
        require(backgrounds.isNotEmpty()) { "At least one background is required" }
        fun worst(candidate: Color) = backgrounds.minOf { contrastRatio(candidate, it) }
        if (worst(foreground) >= minimumRatio) return foreground
        val darkestBackground = backgrounds.minOf { relativeLuminance(it) }
        val lightestBackground = backgrounds.maxOf { relativeLuminance(it) }
        val headroomTowardsWhite = contrastRatio(1.0, darkestBackground)
        val headroomTowardsBlack = contrastRatio(0.0, lightestBackground)
        val pole = if (headroomTowardsWhite >= headroomTowardsBlack) Color.White else Color.Black
        for (step in 1..REPAIR_STEPS) {
            val candidate = lerp(foreground, pole, step / REPAIR_STEPS.toFloat())
            if (worst(candidate) >= minimumRatio) return candidate
        }
        return pole
    }
}
