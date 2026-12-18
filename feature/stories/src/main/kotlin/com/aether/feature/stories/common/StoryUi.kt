package com.aether.feature.stories.common

import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color
import com.aether.core.sync.stories.StoryStyle
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.toImmutableList

/** Text-card fonts offered by the studio; the key travels in [StoryStyle.font]. */
enum class StoryFont(val key: String) {
    Modern("modern"),
    Serif("serif"),
    Mono("mono"),
    Bold("bold"),
    ;

    companion object {
        fun of(key: String?): StoryFont = entries.firstOrNull { it.key == key } ?: Modern
    }
}

/** Gradient presets for text cards (ARGB stops). */
enum class StoryGradient(val stops: List<Long>) {
    Aurora(listOf(0xFF6A11CB, 0xFF2575FC)),
    Ember(listOf(0xFFFF512F, 0xFFDD2476)),
    Lagoon(listOf(0xFF0F9B8E, 0xFF38EF7D)),
    Dusk(listOf(0xFF232526, 0xFF414345)),
    Citrus(listOf(0xFFF7971E, 0xFFFFD200)),
    ;

    val colors: ImmutableList<Color> get() = stops.map { Color(it.toInt()) }.toImmutableList()

    fun style(font: StoryFont): StoryStyle = StoryStyle(font.key, stops.map { it.toInt() })
}

/** Decoded text-card style for rendering. */
@Immutable
data class StoryCardStyle(val font: StoryFont, val gradient: ImmutableList<Color>) {
    companion object {
        val Default = StoryCardStyle(StoryFont.Modern, StoryGradient.Aurora.colors)

        fun of(spec: String?): StoryCardStyle {
            val style = StoryStyle.decode(spec) ?: return Default
            val colors = style.gradient.map { Color(it) }
            val gradient = if (colors.size == 1) persistentListOf(colors[0], colors[0]) else colors.toImmutableList()
            return StoryCardStyle(StoryFont.of(style.font), gradient)
        }
    }
}
