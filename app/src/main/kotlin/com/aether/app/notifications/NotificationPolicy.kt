package com.aether.app.notifications

import com.aether.core.database.model.MessageType
import com.aether.core.database.prefs.LockScreenPrivacy
import com.aether.core.sync.chat.ChatMuteRepository
import java.time.Instant

/** Pure decisions behind message notifications (unit-tested without Android). */
internal object NotificationPolicy {
    /**
     * A muted chat stays silent until [mutedUntil], except for messages that mention this user (or everyone) or reply
     * to one of their messages when the chat's mention override (Phase 117) is on.
     */
    fun shouldNotify(mutedUntil: Instant?, now: Instant, mentionOverride: Boolean, addressesMe: Boolean): Boolean =
        ChatMuteRepository.shouldNotify(mutedUntil, now, mentionOverride, addressesMe)

    /** Posted notification tags (chat ids) whose chats are no longer unread, each once (Phase 179). */
    fun dismissCandidates(posted: List<String>, unread: Set<String>): List<String> = posted.filterNot { it in unread }.distinct()

    /** What the notification may show (in-app and on the lock screen, per Notification Studio's privacy level). */
    enum class Detail { NAME_AND_MESSAGE, NAME_ONLY, NOTHING }

    fun detail(privacy: LockScreenPrivacy): Detail = when (privacy) {
        LockScreenPrivacy.ShowNameAndMessage -> Detail.NAME_AND_MESSAGE
        LockScreenPrivacy.ShowNameOnly -> Detail.NAME_ONLY
        LockScreenPrivacy.HideAllContent -> Detail.NOTHING
    }

    /** Resource key for a message without text (so a photo reads "Photo", a voice note "Voice message", ...). */
    fun placeholderFor(type: MessageType): Placeholder = when (type) {
        MessageType.IMAGE, MessageType.ALBUM -> Placeholder.PHOTO
        MessageType.VIDEO -> Placeholder.VIDEO
        MessageType.VOICE_NOTE -> Placeholder.VOICE
        MessageType.VIDEO_CIRCLE -> Placeholder.VIDEO_MESSAGE
        MessageType.DOCUMENT -> Placeholder.FILE
        MessageType.STICKER -> Placeholder.STICKER
        MessageType.GIF -> Placeholder.GIF
        MessageType.LOCATION, MessageType.LIVE_LOCATION -> Placeholder.LOCATION
        MessageType.CONTACT_CARD -> Placeholder.CONTACT
        MessageType.POLL -> Placeholder.POLL
        MessageType.CHECKLIST -> Placeholder.CHECKLIST
        MessageType.CALENDAR_EVENT -> Placeholder.EVENT
        MessageType.TEXT, MessageType.STORY_REPLY, MessageType.CALL_EVENT, MessageType.SYSTEM, MessageType.UNKNOWN -> Placeholder.MESSAGE
    }

    enum class Placeholder { MESSAGE, PHOTO, VIDEO, VOICE, VIDEO_MESSAGE, FILE, STICKER, GIF, LOCATION, CONTACT, POLL, CHECKLIST, EVENT }
}
