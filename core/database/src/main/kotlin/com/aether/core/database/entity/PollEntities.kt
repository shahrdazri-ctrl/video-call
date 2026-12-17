package com.aether.core.database.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey
import com.aether.core.common.id.Ulid
import java.time.Instant

/** In-chat poll or quiz (Phase 107) attached to a [com.aether.core.database.model.MessageType.POLL] message. */
@Entity(
    tableName = "polls",
    foreignKeys = [
        ForeignKey(entity = MessageEntity::class, parentColumns = ["id"], childColumns = ["message_id"], onDelete = ForeignKey.CASCADE),
    ],
    indices = [Index(value = ["message_id"], unique = true)],
)
data class PollEntity(
    @PrimaryKey @ColumnInfo(name = "id") val id: Ulid,
    @ColumnInfo(name = "message_id") val messageId: Ulid,
    @ColumnInfo(name = "question") val question: String,
    @ColumnInfo(name = "is_multiple_choice") val isMultipleChoice: Boolean = false,
    @ColumnInfo(name = "is_anonymous") val isAnonymous: Boolean = false,
    @ColumnInfo(name = "is_quiz") val isQuiz: Boolean = false,
    /** Quiz mode only: revealed after voting. */
    @ColumnInfo(name = "correct_option_index") val correctOptionIndex: Int? = null,
    @ColumnInfo(name = "explanation") val explanation: String? = null,
    @ColumnInfo(name = "closes_at") val closesAt: Instant? = null,
    @ColumnInfo(name = "closed_at") val closedAt: Instant? = null,
    @ColumnInfo(name = "created_at") val createdAt: Instant,
)

@Entity(
    tableName = "poll_options",
    primaryKeys = ["poll_id", "option_index"],
    foreignKeys = [
        ForeignKey(entity = PollEntity::class, parentColumns = ["id"], childColumns = ["poll_id"], onDelete = ForeignKey.CASCADE),
    ],
)
data class PollOptionEntity(
    @ColumnInfo(name = "poll_id") val pollId: Ulid,
    @ColumnInfo(name = "option_index") val optionIndex: Int,
    @ColumnInfo(name = "text") val text: String,
)

/** One voter's choice. Single-choice polls keep at most one row per voter (enforced by `PollDao.castVote`). */
@Entity(
    tableName = "poll_votes",
    primaryKeys = ["poll_id", "option_index", "voter_user_id"],
    foreignKeys = [
        ForeignKey(
            entity = PollOptionEntity::class,
            parentColumns = ["poll_id", "option_index"],
            childColumns = ["poll_id", "option_index"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [Index(value = ["poll_id", "voter_user_id"])],
)
data class PollVoteEntity(
    @ColumnInfo(name = "poll_id") val pollId: Ulid,
    @ColumnInfo(name = "option_index") val optionIndex: Int,
    @ColumnInfo(name = "voter_user_id") val voterUserId: String,
    @ColumnInfo(name = "voted_at") val votedAt: Instant,
    @ColumnInfo(name = "is_pending") val isPending: Boolean = false,
    @ColumnInfo(name = "hlc") val hlc: Long = 0,
)
