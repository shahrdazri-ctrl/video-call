package com.aether.feature.settings.privacy

import androidx.annotation.StringRes
import com.aether.core.database.prefs.AudienceRule
import com.aether.core.database.prefs.PrivacySetting
import com.aether.feature.settings.R

@StringRes
internal fun PrivacySetting.titleRes(): Int = when (this) {
    PrivacySetting.LastSeen -> R.string.settings_privacy_last_seen
    PrivacySetting.OnlineStatus -> R.string.settings_privacy_online_status
    PrivacySetting.ProfilePhoto -> R.string.settings_privacy_profile_photo
    PrivacySetting.Bio -> R.string.settings_privacy_bio
    PrivacySetting.GroupAdd -> R.string.settings_privacy_group_add
    PrivacySetting.ReadReceipts -> R.string.settings_privacy_read_receipts
}

@StringRes
internal fun PrivacySetting.descriptionRes(): Int = when (this) {
    PrivacySetting.LastSeen -> R.string.settings_privacy_last_seen_description
    PrivacySetting.OnlineStatus -> R.string.settings_privacy_online_status_description
    PrivacySetting.ProfilePhoto -> R.string.settings_privacy_profile_photo_description
    PrivacySetting.Bio -> R.string.settings_privacy_bio_description
    PrivacySetting.GroupAdd -> R.string.settings_privacy_group_add_description
    PrivacySetting.ReadReceipts -> R.string.settings_privacy_read_receipts_description
}

@StringRes
internal fun AudienceRule.labelRes(): Int = when (this) {
    AudienceRule.Everyone -> R.string.settings_audience_everyone
    AudienceRule.MyContacts -> R.string.settings_audience_my_contacts
    AudienceRule.MyContactsExcept -> R.string.settings_audience_my_contacts_except
    AudienceRule.Nobody -> R.string.settings_audience_nobody
}
