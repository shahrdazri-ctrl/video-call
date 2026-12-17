package com.aether.core.database.relation

import androidx.room.ColumnInfo
import androidx.room.Embedded
import androidx.room.Relation
import com.aether.core.common.id.Ulid
import com.aether.core.database.entity.AttachmentEntity
import com.aether.core.database.entity.ChecklistItemEntity
import com.aether.core.database.entity.ContactCardEntity
import com.aether.core.database.entity.LinkPreviewEntity
import com.aether.core.database.entity.MentionEntity
import com.aether.core.database.entity.MessageEntity
import com.aether.core.database.entity.MessageLocationEntity
import com.aether.core.database.entity.PinnedMessageEntity
import com.aether.core.database.entity.PollEntity
import com.aether.core.database.entity.PollOptionEntity
import com.aether.core.database.entity.PollVoteEntity
import com.aether.core.database.entity.ReactionEntity
import com.aether.core.database.entity.StarredMessageEntity
import com.aether.core.database.entity.UserEntity
import java.time.Instant

/**
 * Everything a chat bubble renders, loaded without N+1: Room resolves each `@Relation` with one batched
 * `WHERE key IN (…)` query per relation for the whole page, inside the DAO method's `@Transaction`.
 */
data class MessageWithRelations(
    @Embedded val message: MessageEntity,
    @Relation(parentColumn = "sender_user_id", entityColumn = "id")
    val sender: UserEntity?,
    @Relation(parentColumn = "id", entityColumn = "message_id")
    val attachments: List<AttachmentEntity>,
    @Relation(parentColumn = "id", entityColumn = "message_id")
    val reactions: List<ReactionEntity>,
    @Relation(parentColumn = "reply_to_message_id", entityColumn = "id")
    val replyTo: MessageEntity?,
    @Relation(parentColumn = "id", entityColumn = "message_id")
    val mentions: List<MentionEntity>,
    @Relation(parentColumn = "id", entityColumn = "message_id")
    val linkPreview: LinkPreviewEntity?,
    @Relation(parentColumn = "id", entityColumn = "message_id")
    val location: MessageLocationEntity?,
    @Relation(parentColumn = "id", entityColumn = "message_id")
    val contactCards: List<ContactCardEntity>,
    @Relation(entity = PollEntity::class, parentColumn = "id", entityColumn = "message_id")
    val poll: PollWithOptionsAndVotes?,
    @Relation(parentColumn = "id", entityColumn = "message_id")
    val checklistItems: List<ChecklistItemEntity>,
    @Relation(parentColumn = "id", entityColumn = "message_id")
    val star: StarredMessageEntity?,
) {
    val isStarred: Boolean get() = star != null

    /** Album order. */
    val orderedAttachments: List<AttachmentEntity> get() = attachments.sortedBy { it.position }

    /** Live checklist view: tombstones hidden, fractional-index order with id tie-break. */
    val visibleChecklistItems: List<ChecklistItemEntity>
        get() = checklistItems.filterNot { it.isDeleted }.sortedWith(compareBy({ it.position }, { it.id }))
}

data class PollWithOptionsAndVotes(
    @Embedded val poll: PollEntity,
    @Relation(parentColumn = "id", entityColumn = "poll_id")
    val options: List<PollOptionEntity>,
    @Relation(parentColumn = "id", entityColumn = "poll_id")
    val votes: List<PollVoteEntity>,
) {
    val orderedOptions: List<PollOptionEntity> get() = options.sortedBy { it.optionIndex }

    /** Votes per option index (options without votes map to 0). */
    val tally: Map<Int, Int>
        get() {
            val counts = votes.groupingBy { it.optionIndex }.eachCount()
            return options.associate { it.optionIndex to (counts[it.optionIndex] ?: 0) }
        }

    val voterCount: Int get() = votes.map { it.voterUserId }.toSet().size

    fun choicesOf(userId: String): Set<Int> = votes.filter { it.voterUserId == userId }.map { it.optionIndex }.toSet()
}

data class PinnedMessageWithMessage(
    @Embedded val pin: PinnedMessageEntity,
    @Relation(parentColumn = "message_id", entityColumn = "id")
    val message: MessageEntity,
)

/** One distinct replier of a thread (Phase 106). */
data class ThreadParticipant(
    @ColumnInfo(name = "root_id") val rootId: Ulid,
    @ColumnInfo(name = "user_id") val userId: String,
    @ColumnInfo(name = "last_reply_at") val lastReplyAt: Instant,
)
