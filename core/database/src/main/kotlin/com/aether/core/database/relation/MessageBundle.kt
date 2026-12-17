package com.aether.core.database.relation

import com.aether.core.database.entity.AttachmentEntity
import com.aether.core.database.entity.ContactCardEntity
import com.aether.core.database.entity.LinkPreviewEntity
import com.aether.core.database.entity.MentionEntity
import com.aether.core.database.entity.MessageEntity
import com.aether.core.database.entity.MessageLocationEntity

/** A message plus its child rows, written atomically by `MessageDao.insertBundle`. */
data class MessageBundle(
    val message: MessageEntity,
    val attachments: List<AttachmentEntity> = emptyList(),
    val mentions: List<MentionEntity> = emptyList(),
    val linkPreview: LinkPreviewEntity? = null,
    val location: MessageLocationEntity? = null,
    val contactCards: List<ContactCardEntity> = emptyList(),
) {
    init {
        val id = message.id
        require(attachments.all { it.messageId == id }) { "attachment belongs to another message" }
        require(mentions.all { it.messageId == id }) { "mention belongs to another message" }
        require(linkPreview == null || linkPreview.messageId == id) { "link preview belongs to another message" }
        require(location == null || location.messageId == id) { "location belongs to another message" }
        require(contactCards.all { it.messageId == id }) { "contact card belongs to another message" }
    }
}
