package com.aether.core.database.prefs

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

/** Single source of truth for privacy, anti-spam and call-privacy settings (Phases 167/168). */
class PrivacyPreferencesRepository(private val store: JsonPreferencesStore<PrivacyPreferences>) {

    val preferences: Flow<PrivacyPreferences> = store.data

    /** The WebRTC layer reads this to force relay-only ICE transport. */
    val protectIpAddressInCalls: Flow<Boolean> = preferences.map { it.protectIpAddressInCalls }.distinctUntilChanged()

    /** The call layer reads this to log unknown callers as silenced missed calls. */
    val silenceUnknownCallers: Flow<Boolean> = preferences.map { it.silenceUnknownCallers }.distinctUntilChanged()

    fun audience(setting: PrivacySetting): Flow<AudienceSetting> = preferences.map { it.audience(setting) }.distinctUntilChanged()

    suspend fun setRule(setting: PrivacySetting, rule: AudienceRule) = updateAudience(setting) { it.copy(rule = rule) }

    /** Replaces the exception list and switches the rule to [AudienceRule.MyContactsExcept]. */
    suspend fun setExceptions(setting: PrivacySetting, userIds: Set<String>) =
        updateAudience(setting) { AudienceSetting(AudienceRule.MyContactsExcept, userIds) }

    suspend fun setSilenceUnknownCallers(enabled: Boolean) = store.update { it.copy(silenceUnknownCallers = enabled) }

    suspend fun setProtectIpAddressInCalls(enabled: Boolean) = store.update { it.copy(protectIpAddressInCalls = enabled) }

    suspend fun setSuspiciousLinkWarnings(enabled: Boolean) = store.update { it.copy(suspiciousLinkWarnings = enabled) }

    private suspend fun updateAudience(setting: PrivacySetting, transform: (AudienceSetting) -> AudienceSetting) = store.update {
        it.copy(audiences = it.audiences + (setting to transform(it.audience(setting))))
    }

    companion object {
        const val FILE_NAME = "aether_privacy_preferences.json"
        const val TAG = "PrivacyPrefs"
        val DEFAULT = PrivacyPreferences()
        val sanitize: (PrivacyPreferences) -> PrivacyPreferences = PrivacyPreferences::sanitized
    }
}
