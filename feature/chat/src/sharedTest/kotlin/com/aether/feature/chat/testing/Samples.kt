package com.aether.feature.chat.testing

import com.aether.core.common.id.Ulid
import com.aether.core.designsystem.icon.MessageTickStatus
import com.aether.feature.chat.markdown.MarkdownParser
import com.aether.feature.chat.model.MessageKind
import com.aether.feature.chat.model.MessageUiModel
import com.aether.feature.chat.model.PollOptionUi
import com.aether.feature.chat.model.PollUi
import com.aether.feature.chat.model.ReactionPillUi
import com.aether.feature.chat.model.TimelineItem
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.persistentListOf

/** Deterministic ULIDs: `ulid(1)` < `ulid(2)` < … */
fun ulid(n: Int): Ulid = Ulid.fromBytes(ByteArray(Ulid.BYTES).also { it[Ulid.BYTES - 1] = n.toByte(); it[5] = 1 })

const val CHAT = "01J0000000000000000000CHAT"
const val BASE_MILLIS = 1_700_000_000_000L

@Suppress("LongParameterList")
fun message(
    n: Int,
    atMillis: Long = BASE_MILLIS + n * 1_000L,
    outgoing: Boolean = false,
    sender: String? = if (outgoing) "me" else "alice",
    body: String? = "message $n",
    kind: MessageKind = MessageKind.TEXT,
    revoked: Boolean = false,
    viewOnce: Boolean = false,
    starred: Boolean = false,
    edited: Boolean = false,
    canEdit: Boolean = false,
    failed: Boolean = false,
    reactions: ImmutableList<ReactionPillUi> = persistentListOf(),
    poll: PollUi? = null,
    threadReplies: Int = 0,
    tick: MessageTickStatus? = if (outgoing) MessageTickStatus.Sent else null,
) = MessageUiModel(
    id = ulid(n).toString(),
    chatId = CHAT,
    senderId = sender,
    senderName = sender?.replaceFirstChar { it.uppercase() },
    isOutgoing = outgoing,
    kind = kind,
    body = body,
    markdown = body?.let(MarkdownParser::parse) ?: com.aether.feature.chat.markdown.MarkdownDocument.EMPTY,
    timestampMillis = atMillis,
    tick = tick,
    isFailed = failed,
    isEdited = edited,
    isRevoked = revoked,
    forwardCount = 0,
    isStarred = starred,
    isViewOnce = viewOnce,
    viewOnceConsumed = false,
    isSilent = false,
    expiresAtMillis = null,
    replyTo = null,
    reactions = reactions,
    poll = poll,
    threadReplyCount = threadReplies,
    canEdit = canEdit,
)

fun samplePoll(quiz: Boolean = false) = PollUi(
    pollId = ulid(90).toString(),
    question = "Lunch?",
    options = persistentListOf(
        PollOptionUi(0, "Pizza", 2, 2 / 3f, selectedBySelf = true, isCorrect = quiz),
        PollOptionUi(1, "Sushi", 1, 1 / 3f, selectedBySelf = false, isCorrect = false),
    ),
    multipleChoice = false,
    anonymous = false,
    isQuiz = quiz,
    explanation = null,
    totalVoters = 3,
    hasVoted = true,
    closed = false,
    isOwn = false,
)

fun item(message: MessageUiModel): TimelineItem = TimelineItem.Message(message)
