package com.aether.core.sync.chat

import com.aether.core.database.model.MessageType
import com.aether.core.sync.share.Ics

/**
 * The human-readable text of a stored message for previews, quotes and notifications. Most types store it as the
 * body; a calendar invite stores its RFC 5545 text there (Phase 116), whose readable form is the event title.
 */
object MessageText {
    fun of(type: MessageType, body: String?): String? = when (type) {
        MessageType.CALENDAR_EVENT -> body?.let { Ics.parse(it)?.title }
        else -> body
    }
}
