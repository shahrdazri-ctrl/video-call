package com.aether.core.database.prefs

import kotlinx.coroutines.flow.Flow
import kotlinx.serialization.Serializable

/**
 * App-level accessibility options (Phase 177) on top of the system ones. Read by every feature: chat bubbles
 * and cards draw [highContrastOutlines], animations honour [reduceMotion] in addition to the system
 * animator-duration scale, and interactive elements grow to [largeTouchTargets] size.
 */
@Serializable
data class AccessibilityPreferences(
    /** 2dp ink outlines around cards, buttons and switches for low-vision users. */
    val highContrastOutlines: Boolean = false,
    /** Replace springs, parallax and animated wallpapers with instant transitions. */
    val reduceMotion: Boolean = false,
    /** Grow the minimum touch target from 48dp to 56dp for motor-impaired users. */
    val largeTouchTargets: Boolean = false,
) {
    val minTouchTargetDp: Int get() = if (largeTouchTargets) LARGE_TOUCH_TARGET_DP else TOUCH_TARGET_DP

    companion object {
        const val TOUCH_TARGET_DP = 48
        const val LARGE_TOUCH_TARGET_DP = 56
    }
}

class AccessibilityPreferencesRepository(private val store: JsonPreferencesStore<AccessibilityPreferences>) {
    val preferences: Flow<AccessibilityPreferences> = store.data

    suspend fun setHighContrastOutlines(enabled: Boolean) = store.update { it.copy(highContrastOutlines = enabled) }

    suspend fun setReduceMotion(enabled: Boolean) = store.update { it.copy(reduceMotion = enabled) }

    suspend fun setLargeTouchTargets(enabled: Boolean) = store.update { it.copy(largeTouchTargets = enabled) }

    companion object {
        const val FILE_NAME = "aether_accessibility_preferences.json"
        const val TAG = "AccessibilityPrefs"
        val DEFAULT = AccessibilityPreferences()
    }
}
