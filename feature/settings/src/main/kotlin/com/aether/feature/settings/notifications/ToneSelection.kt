package com.aether.feature.settings.notifications

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.media.RingtoneManager
import android.net.Uri
import android.provider.Settings
import androidx.activity.result.contract.ActivityResultContract
import androidx.core.content.IntentCompat
import com.aether.core.database.prefs.ChatNotificationSettings

/** What the studio is currently choosing a tone or vibration for. Encoded as a string so it survives recreation. */
internal object ToneTarget {
    const val MESSAGES = "messages"
    const val GROUPS = "groups"
    private const val CHAT_PREFIX = "chat:"

    fun chat(chatId: String) = "$CHAT_PREFIX$chatId"

    fun chatIdOf(target: String): String? = target.removePrefix(CHAT_PREFIX).takeIf { target.startsWith(CHAT_PREFIX) }
}

/** Maps between stored tone values and the system ringtone picker's URIs. */
internal object ToneSelection {
    /**
     * The picker returns `null` for "Silent" and [defaultUri] for "Default"; storage uses
     * [ChatNotificationSettings.SILENT_TONE] and `null` respectively.
     */
    fun fromPicked(picked: String?, defaultUri: String): String? = when (picked) {
        null -> ChatNotificationSettings.SILENT_TONE
        defaultUri -> null
        else -> picked
    }

    /** URI pre-selected in the picker for a stored value; `null` pre-selects "Silent". */
    fun toExisting(stored: String?, defaultUri: String): String? = when (stored) {
        null -> defaultUri
        ChatNotificationSettings.SILENT_TONE -> null
        else -> stored
    }
}

/** Input of [PickNotificationTone]: the stored tone and the picker title. */
internal data class ToneRequest(val current: String?, val title: String)

/** Result of the system picker; [cancelled] when the user backed out. */
internal data class TonePick(val cancelled: Boolean, val stored: String?)

/** `RingtoneManager.ACTION_RINGTONE_PICKER` restricted to notification sounds, with Default and Silent entries. */
internal class PickNotificationTone : ActivityResultContract<ToneRequest, TonePick>() {
    private val defaultUri: Uri get() = Settings.System.DEFAULT_NOTIFICATION_URI

    override fun createIntent(context: Context, input: ToneRequest): Intent {
        val existing = ToneSelection.toExisting(input.current, defaultUri.toString())?.let(Uri::parse)
        return Intent(RingtoneManager.ACTION_RINGTONE_PICKER)
            .putExtra(RingtoneManager.EXTRA_RINGTONE_TYPE, RingtoneManager.TYPE_NOTIFICATION)
            .putExtra(RingtoneManager.EXTRA_RINGTONE_SHOW_DEFAULT, true)
            .putExtra(RingtoneManager.EXTRA_RINGTONE_SHOW_SILENT, true)
            .putExtra(RingtoneManager.EXTRA_RINGTONE_DEFAULT_URI, defaultUri)
            .putExtra(RingtoneManager.EXTRA_RINGTONE_EXISTING_URI, existing)
            .putExtra(RingtoneManager.EXTRA_RINGTONE_TITLE, input.title)
    }

    override fun parseResult(resultCode: Int, intent: Intent?): TonePick {
        if (resultCode != Activity.RESULT_OK || intent == null) return TonePick(cancelled = true, stored = null)
        val picked = IntentCompat.getParcelableExtra(intent, RingtoneManager.EXTRA_RINGTONE_PICKED_URI, Uri::class.java)
        return TonePick(cancelled = false, stored = ToneSelection.fromPicked(picked?.toString(), defaultUri.toString()))
    }
}
