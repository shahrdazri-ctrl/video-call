package com.aether.core.designsystem.avatar

import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color
import com.aether.core.designsystem.theme.ContrastMath
import com.aether.core.designsystem.theme.WcagLevel
import java.text.BreakIterator
import java.util.Locale

/** Deterministic monogram fallback: initials and a per-identity gradient. */
object Monogram {
    private const val FNV_OFFSET = 0x811C9DC5.toInt()
    private const val FNV_PRIME = 0x01000193
    private val hues = floatArrayOf(171f, 192f, 219f, 245f, 337f, 7f, 151f, 277f, 196f, 174f, 209f, 15f)
    private const val HUE_SPREAD = 25f
    private const val DEGREES = 360
    private const val ZWNJ = "\u200C"
    const val UNKNOWN = "?"

    @Immutable
    data class Gradient(val start: Color, val end: Color)

    /**
     * Up to two user-perceived characters (grapheme clusters): first of the first word and first of the last word.
     * Emoji and combining sequences stay intact; Arabic initials are separated by a ZWNJ so they render isolated.
     */
    fun initials(displayName: String, locale: Locale = Locale.getDefault()): String {
        val words = displayName.trim().split(Regex("\\s+")).mapNotNull { firstMeaningfulGrapheme(it) }
        if (words.isEmpty()) return UNKNOWN
        val first = words.first().uppercase(locale)
        if (words.size == 1) return first
        val last = words.last().uppercase(locale)
        val separator = if (isArabicScript(first) && isArabicScript(last)) ZWNJ else ""
        return first + separator + last
    }

    private fun firstMeaningfulGrapheme(word: String): String? {
        if (word.isEmpty()) return null
        val iterator = BreakIterator.getCharacterInstance()
        iterator.setText(word)
        var start = iterator.first()
        var end = iterator.next()
        var fallback: String? = null
        while (end != BreakIterator.DONE) {
            val grapheme = word.substring(start, end)
            val cp = grapheme.codePointAt(0)
            if (Character.isLetterOrDigit(cp)) return grapheme
            if (fallback == null && !isPunctuationOrSymbolAscii(cp)) fallback = grapheme
            start = end
            end = iterator.next()
        }
        return fallback
    }

    private fun isPunctuationOrSymbolAscii(cp: Int): Boolean = cp < 0x80 && !Character.isLetterOrDigit(cp)

    private fun isArabicScript(text: String): Boolean =
        Character.UnicodeScript.of(text.codePointAt(0)) == Character.UnicodeScript.ARABIC

    /** 32-bit FNV-1a over UTF-8; stable across processes, devices and app versions. */
    fun stableHash(seed: String): Int {
        var hash = FNV_OFFSET
        seed.toByteArray(Charsets.UTF_8).forEach { byte ->
            hash = hash xor (byte.toInt() and 0xFF)
            hash *= FNV_PRIME
        }
        return hash
    }

    /** Two-stop gradient derived from [seed] (use a stable user id, never the editable display name). */
    fun gradientFor(seed: String): Gradient {
        val hue = hues[Math.floorMod(stableHash(seed), hues.size)]
        val endHue = (hue + HUE_SPREAD) % DEGREES
        return Gradient(
            start = legibleTone(hue, saturation = 0.58f, startLightness = 0.48f),
            end = legibleTone(endHue, saturation = 0.64f, startLightness = 0.38f),
        )
    }

    /**
     * Darkens an HSL tone until white initials reach WCAG AA (4.5:1). Yellows and greens need a lower lightness
     * than blues for the same legibility, so a fixed lightness would fail across the hue wheel.
     */
    private fun legibleTone(hue: Float, saturation: Float, startLightness: Float): Color {
        var lightness = startLightness
        var color = Color.hsl(hue, saturation, lightness)
        while (ContrastMath.contrastRatio(Color.White, color) < WcagLevel.AA.minimumRatio && lightness > MIN_LIGHTNESS) {
            lightness -= LIGHTNESS_STEP
            color = Color.hsl(hue, saturation, lightness)
        }
        return color
    }

    private const val MIN_LIGHTNESS = 0.1f
    private const val LIGHTNESS_STEP = 0.02f
}
