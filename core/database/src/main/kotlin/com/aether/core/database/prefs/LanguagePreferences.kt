package com.aether.core.database.prefs

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.serialization.Serializable

/** Languages Aether ships complete translations for (must match `res/xml/locales_config.xml`). */
enum class AppLanguage(val tag: String) {
    English("en"),
    Spanish("es"),
    Arabic("ar"),
    Hindi("hi"),
    French("fr"),
    ;

    val isRtl: Boolean get() = this == Arabic

    companion object {
        /** Matches by language subtag, so `es-MX` maps to [Spanish]; `null` for unsupported tags. */
        fun fromTag(tag: String?): AppLanguage? {
            val language = tag?.substringBefore('-')?.substringBefore('_')?.lowercase() ?: return null
            return entries.firstOrNull { it.tag == language }
        }
    }
}

/**
 * Per-app language choice (Phase 175). `null` [appLanguageTag] follows the system. The platform/AppCompat per-app
 * locale is the runtime source; this mirror lets non-UI modules (notification text, server-side push language,
 * translation targets) read the choice as a Flow.
 */
@Serializable
data class LanguagePreferences(val appLanguageTag: String? = null) {
    val language: AppLanguage? get() = AppLanguage.fromTag(appLanguageTag)

    fun sanitized(): LanguagePreferences = copy(appLanguageTag = language?.tag)
}

class LanguagePreferencesRepository(private val store: JsonPreferencesStore<LanguagePreferences>) {
    val preferences: Flow<LanguagePreferences> = store.data

    val language: Flow<AppLanguage?> = preferences.map { it.language }.distinctUntilChanged()

    suspend fun setLanguage(language: AppLanguage?) = store.update { it.copy(appLanguageTag = language?.tag) }

    companion object {
        const val FILE_NAME = "aether_language_preferences.json"
        const val TAG = "LanguagePrefs"
        val DEFAULT = LanguagePreferences()
        val sanitize: (LanguagePreferences) -> LanguagePreferences = LanguagePreferences::sanitized
    }
}
