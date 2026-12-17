package com.aether.core.database.prefs

import kotlinx.serialization.Serializable

/** Who may see a piece of profile/presence information (Phase 167). */
@Serializable
enum class AudienceRule {
    Everyone,
    MyContacts,

    /** Contacts, minus the user ids listed in [AudienceSetting.exceptions]. */
    MyContactsExcept,
    Nobody,
}

/** Every audience-controlled item of the Privacy Control Center. */
@Serializable
enum class PrivacySetting {
    LastSeen,
    OnlineStatus,
    ProfilePhoto,
    Bio,

    /** Who may add the user to groups without an invite. */
    GroupAdd,
    ReadReceipts,
}

/**
 * One audience rule. [exceptions] (user ids) are only consulted for [AudienceRule.MyContactsExcept] but are kept
 * across rule changes so switching back restores the user's earlier selection.
 */
@Serializable
data class AudienceSetting(
    val rule: AudienceRule = AudienceRule.Everyone,
    val exceptions: Set<String> = emptySet(),
)

/** Persisted privacy configuration shared by sync (presence/receipts), groups and calls. */
@Serializable
data class PrivacyPreferences(
    val audiences: Map<PrivacySetting, AudienceSetting> = DEFAULT_AUDIENCES,
    /** Phase 168: calls from non-contacts are logged as missed without ringing. */
    val silenceUnknownCallers: Boolean = false,
    /** Phase 168: force every WebRTC candidate through TURN so peers never learn the device's IP address. */
    val protectIpAddressInCalls: Boolean = false,
    /** Phase 168: warn before opening links that look deceptive. */
    val suspiciousLinkWarnings: Boolean = true,
) {
    fun audience(setting: PrivacySetting): AudienceSetting = audiences[setting] ?: DEFAULT_AUDIENCES.getValue(setting)

    /** Fills missing settings with defaults and drops blank exception ids. */
    fun sanitized(): PrivacyPreferences = copy(
        audiences = PrivacySetting.entries.associateWith { setting ->
            val current = audience(setting)
            current.copy(exceptions = current.exceptions.filterTo(LinkedHashSet()) { it.isNotBlank() })
        },
    )

    companion object {
        /** Defaults mirror mainstream messengers: presence for everyone, group adds limited to contacts. */
        val DEFAULT_AUDIENCES: Map<PrivacySetting, AudienceSetting> = mapOf(
            PrivacySetting.LastSeen to AudienceSetting(AudienceRule.Everyone),
            PrivacySetting.OnlineStatus to AudienceSetting(AudienceRule.Everyone),
            PrivacySetting.ProfilePhoto to AudienceSetting(AudienceRule.Everyone),
            PrivacySetting.Bio to AudienceSetting(AudienceRule.Everyone),
            PrivacySetting.GroupAdd to AudienceSetting(AudienceRule.MyContacts),
            PrivacySetting.ReadReceipts to AudienceSetting(AudienceRule.Everyone),
        )
    }
}

/**
 * Pure evaluation of audience rules, used by every module that shares presence, photos, receipts or accepts group
 * adds. Reciprocity: like mainstream messengers, hiding last seen / online status / read receipts from someone also
 * hides theirs from you ([isReciprocal]).
 */
object AudiencePolicy {
    /** Whether a viewer with id [viewerId] (a contact iff [viewerIsContact]) may see/do [setting]. */
    fun allows(preferences: PrivacyPreferences, setting: PrivacySetting, viewerId: String, viewerIsContact: Boolean): Boolean =
        allows(preferences.audience(setting), viewerId, viewerIsContact)

    fun allows(audience: AudienceSetting, viewerId: String, viewerIsContact: Boolean): Boolean = when (audience.rule) {
        AudienceRule.Everyone -> true
        AudienceRule.MyContacts -> viewerIsContact
        AudienceRule.MyContactsExcept -> viewerIsContact && viewerId !in audience.exceptions
        AudienceRule.Nobody -> false
    }

    /** Settings whose restriction also hides the other party's equivalent information from the user. */
    fun isReciprocal(setting: PrivacySetting): Boolean = when (setting) {
        PrivacySetting.LastSeen, PrivacySetting.OnlineStatus, PrivacySetting.ReadReceipts -> true
        PrivacySetting.ProfilePhoto, PrivacySetting.Bio, PrivacySetting.GroupAdd -> false
    }

    /**
     * Online status can never be more visible than last seen: if last seen is hidden from a viewer, so is the
     * live "online" indicator.
     */
    fun allowsOnlineStatus(preferences: PrivacyPreferences, viewerId: String, viewerIsContact: Boolean): Boolean =
        allows(preferences, PrivacySetting.OnlineStatus, viewerId, viewerIsContact) &&
            allows(preferences, PrivacySetting.LastSeen, viewerId, viewerIsContact)
}
