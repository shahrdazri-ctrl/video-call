package com.aether.feature.chat.conversation.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.RadioButtonUnchecked
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.onLongClick
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.aether.core.designsystem.avatar.AetherAvatar
import com.aether.core.designsystem.avatar.AvatarUiModel
import com.aether.core.designsystem.bubble.AetherMessageBubble
import com.aether.core.designsystem.bubble.ClusterPosition
import com.aether.core.designsystem.bubble.MessageBubbleUiModel
import com.aether.core.designsystem.bubble.ReplyQuote
import com.aether.core.designsystem.icon.AetherIcon
import com.aether.core.designsystem.icon.AetherIcons
import com.aether.core.designsystem.icon.MessageTickStatus
import com.aether.core.designsystem.theme.AetherTheme
import com.aether.feature.chat.R
import com.aether.feature.chat.model.MessageKind
import com.aether.feature.chat.model.MessageUiModel
import com.aether.feature.chat.model.ReplyPreviewUi
import com.aether.feature.chat.ui.ChatFormatters
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.persistentListOf

/** Per-row presentation flags computed by the timeline. */
@Immutable
data class MessageRowState(
    val position: ClusterPosition,
    val showSender: Boolean,
    val highlighted: Boolean,
    val selecting: Boolean,
    val selected: Boolean,
    val quickReaction: String = "",
    /** Avatar ids of the latest thread repliers (Phase 106). */
    val threadParticipants: ImmutableList<String> = persistentListOf(),
)

/** Row-level callbacks (gestures, quote jumps, reactions, retry, threads). */
class MessageRowCallbacks(
    val onTap: (MessageUiModel) -> Unit,
    val onDoubleTap: (MessageUiModel) -> Unit,
    val onLongPress: (MessageUiModel, Rect) -> Unit,
    val onSwipeReply: (MessageUiModel) -> Unit,
    val onQuoteClick: (String) -> Unit,
    val onToggleReaction: (MessageUiModel, String) -> Unit,
    val onShowReactors: (MessageUiModel) -> Unit,
    val onRetry: (MessageUiModel) -> Unit,
    val onOpenThread: (MessageUiModel) -> Unit,
    val replyAuthor: (ReplyPreviewUi) -> String,
    val content: MessageContentActions,
)

/**
 * One message in the timeline (Phases 090–092): clustered [AetherMessageBubble] with rich content in its media slot,
 * swipe-to-reply, tap (reveal exact time / toggle selection), double-tap (quick reaction), long-press (action
 * overlay), highlight pulse after a reply-quote jump, reaction pills, thread reply chip, and failed-send retry.
 */
@Composable
fun MessageRow(
    message: MessageUiModel,
    state: MessageRowState,
    formatters: ChatFormatters,
    callbacks: MessageRowCallbacks,
    modifier: Modifier = Modifier,
) {
    var reactionAt by remember(message.id) { mutableStateOf<Offset?>(null) }
    var revealed by remember(message.id) { mutableStateOf(false) }
    // Parent scrolling changes window coordinates even when this row is unchanged.
    // Resolve the anchor once, when the menu actually opens.
    var anchor by remember(message.id) { mutableStateOf<LayoutCoordinates?>(null) }
    fun menuBounds() = anchor?.takeIf { it.isAttached }?.boundsInWindow() ?: Rect.Zero
    val pulse = remember { Animatable(0f) }
    val motion = AetherTheme.motion
    LaunchedEffect(state.highlighted) {
        if (state.highlighted) {
            pulse.snapTo(1f)
            pulse.animateTo(0f, if (motion.reducedMotion) tween(0) else tween(PULSE_MILLIS))
        }
    }
    val accent = AetherTheme.colors.accent
    val tapLabel = stringResource(if (state.selecting) R.string.chat_action_select else R.string.chat_exact_time_reveal)
    val menuLabel = stringResource(R.string.chat_send_options)
    val selectedLabel = stringResource(R.string.chat_selected_single)
    Row(
        modifier
            .fillMaxWidth()
            .drawBehind {
                val opacity = HIGHLIGHT_ALPHA * pulse.value + if (state.selected) SELECTED_ALPHA else 0f
                if (opacity > 0f) drawRect(accent.copy(alpha = opacity))
            }
            .testTag("message-${message.id}")
            .semantics(mergeDescendants = false) {
                selected = state.selected
                if (state.selected) stateDescription = selectedLabel
                onClick(tapLabel) {
                    if (state.selecting) callbacks.onTap(message) else revealed = !revealed
                    true
                }
                onLongClick(menuLabel) {
                    callbacks.onLongPress(message, menuBounds())
                    true
                }
            }
            .pointerInput(message.id, state.selecting, message.isRevoked, motion.reducedMotion) {
                detectTapGestures(
                    onTap = { if (state.selecting) callbacks.onTap(message) else revealed = !revealed },
                    onDoubleTap = if (state.selecting || message.isRevoked) null else ({ position ->
                        if (!motion.reducedMotion) reactionAt = position
                        callbacks.onDoubleTap(message)
                    }),
                    onLongPress = { callbacks.onLongPress(message, menuBounds()) },
                )
            }
            .padding(horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (state.selecting) {
            Icon(
                if (state.selected) Icons.Rounded.CheckCircle else Icons.Rounded.RadioButtonUnchecked,
                contentDescription = null,
                tint = if (state.selected) accent else AetherTheme.colors.inkTertiary,
                modifier = Modifier.padding(end = 6.dp).size(22.dp),
            )
        }
        Column(Modifier.weight(1f)) {
            SwipeToReply(enabled = !state.selecting && !message.isRevoked, onReply = { callbacks.onSwipeReply(message) }) {
                Bubble(message, state, formatters, callbacks, Modifier.onPlaced { anchor = it })
                reactionAt?.let { origin ->
                    Box(Modifier.matchParentSize()) {
                        ReactionBurst(origin, state.quickReaction) { reactionAt = null }
                    }
                }
            }
            RowFooter(message, revealed, state.threadParticipants, formatters, callbacks)
        }
    }
}

/** Only composed for a double tap. The reaction rises from the touch, independent of layout direction. */
@Composable
private fun ReactionBurst(origin: Offset, emoji: String, onEnd: () -> Unit) {
    val flight = remember { Animatable(0f) }
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val accent = AetherTheme.colors.accent
    LaunchedEffect(origin) {
        flight.snapTo(0f)
        flight.animateTo(1f, tween(600))
        onEnd()
    }
    Box(
        Modifier.fillMaxWidth().height(1.dp).drawBehind {
            val t = flight.value
            val radius = (12f + t * 48f).dp.toPx()
            repeat(10) { n ->
                val angle = n * PI / 5
                val at = origin + Offset(cos(angle).toFloat(), sin(angle).toFloat()) * radius
                val color = if (n % 2 == 0) accent else Color(0xFFFFCA75)
                drawCircle(color.copy(alpha = 1f - t), 3.dp.toPx() * (1f - t), at)
            }
        },
    )
    Box(Modifier.fillMaxWidth(), contentAlignment = if (rtl) Alignment.TopEnd else Alignment.TopStart) {
        Text(
            emoji,
            fontSize = 34.sp,
            modifier = Modifier.clearAndSetSemantics { }.graphicsLayer {
                val t = flight.value
                translationX = origin.x - size.width / 2
                translationY = origin.y - size.height / 2 - t * 45.dp.toPx()
                scaleX = (t * 6f).coerceAtMost(1f) + sin(t * 3.14f) * 0.28f
                scaleY = scaleX
                rotationZ = 12f * sin(t * 6.28f)
                alpha = ((1f - t) * 3f).coerceAtMost(1f)
            },
        )
    }
}

/** The bubble alone (no gestures, footer or swipe), used as the lifted copy in the long-press overlay. */
@Composable
fun MessageBubblePreview(
    message: MessageUiModel,
    formatters: ChatFormatters,
    callbacks: MessageRowCallbacks,
    modifier: Modifier = Modifier,
) {
    Bubble(
        message,
        MessageRowState(ClusterPosition.Single, showSender = false, highlighted = false, selecting = false, selected = false),
        formatters,
        callbacks,
        modifier,
    )
}

@Composable
private fun Bubble(
    message: MessageUiModel,
    state: MessageRowState,
    formatters: ChatFormatters,
    callbacks: MessageRowCallbacks,
    modifier: Modifier,
) {
    val plain = message.isPlainBubble()
    val caption = !message.isRevoked && !message.isViewOnce && message.markdown.isPlainText &&
        (message.kind == MessageKind.IMAGE || message.kind == MessageKind.VIDEO || message.kind == MessageKind.GIF)
    val model = MessageBubbleUiModel(
        id = message.id,
        text = if (plain || caption) message.body.orEmpty() else "",
        isOutgoing = message.isOutgoing,
        timestamp = formatters.time(message.timestampMillis),
        position = state.position,
        tickStatus = message.tick,
        replyQuote = message.replyTo?.let { ReplyQuote(callbacks.replyAuthor(it), it.snippet.ifEmpty { replySnippetFallback(it) }) },
        edited = message.isEdited && !message.isRevoked,
        editedLabel = stringResource(R.string.chat_edited),
    )
    val needsSlot = !plain || (state.showSender && !message.isOutgoing) || message.isForwarded
    AetherMessageBubble(
        model = model,
        modifier = modifier,
        onReplyQuoteClick = message.replyTo?.let { quote -> { callbacks.onQuoteClick(quote.messageId) } },
        media = if (needsSlot) {
            { MessageContent(message, callbacks.content, state.showSender) }
        } else {
            null
        },
    )
}

@Composable
private fun replySnippetFallback(reply: ReplyPreviewUi): String = stringResource(
    when (reply.kind) {
        MessageKind.IMAGE -> R.string.chat_photo
        MessageKind.VIDEO -> R.string.chat_video
        MessageKind.GIF -> R.string.chat_gif
        MessageKind.VOICE_NOTE -> R.string.chat_voice_message
        MessageKind.VIDEO_CIRCLE -> R.string.chat_video_message
        MessageKind.DOCUMENT -> R.string.chat_document
        MessageKind.ALBUM -> R.string.chat_album
        MessageKind.STICKER -> R.string.chat_sticker
        MessageKind.LOCATION -> R.string.chat_location
        MessageKind.CONTACT -> R.string.chat_contact
        MessageKind.EVENT -> R.string.chat_event
        MessageKind.POLL -> R.string.chat_poll
        MessageKind.CHECKLIST -> R.string.chat_checklist
        else -> R.string.chat_revoked_other
    },
)

/** Plain text (no markdown, no media) renders through the bubble's own text+inline-meta fast path. */
private fun MessageUiModel.isPlainBubble(): Boolean =
    !isRevoked && !isViewOnce && kind == MessageKind.TEXT && linkPreview == null && body != null && markdown.isPlainText

@Composable
private fun RowFooter(
    message: MessageUiModel,
    revealed: Boolean,
    threadParticipants: ImmutableList<String>,
    formatters: ChatFormatters,
    callbacks: MessageRowCallbacks,
) {
    val align = if (message.isOutgoing) Alignment.End else Alignment.Start
    Column(Modifier.fillMaxWidth(), horizontalAlignment = align) {
        ReactionPills(
            reactions = message.reactions,
            isOutgoing = message.isOutgoing,
            onToggle = { callbacks.onToggleReaction(message, it) },
            onShowReactors = { callbacks.onShowReactors(message) },
            modifier = Modifier.padding(horizontal = 6.dp),
        )
        if (message.threadReplyCount > 0) {
            Row(
                Modifier
                    .padding(top = 2.dp, start = 6.dp, end = 6.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .clickable(role = Role.Button) { callbacks.onOpenThread(message) }
                    .padding(horizontal = 8.dp, vertical = 4.dp)
                    .testTag("thread-${message.id}"),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                threadParticipants.forEach { userId ->
                    AetherAvatar(AvatarUiModel(id = userId, displayName = userId), size = 18.dp, contentDescription = null)
                    Spacer(Modifier.width(2.dp))
                }
                if (threadParticipants.isNotEmpty()) Spacer(Modifier.width(4.dp))
                Text(
                    pluralStringResource(R.plurals.chat_thread_replies, message.threadReplyCount, message.threadReplyCount),
                    style = AetherTheme.typography.labelSmall,
                    color = AetherTheme.colors.accent,
                )
            }
        }
        if (message.isFailed) {
            val label = stringResource(R.string.chat_status_failed)
            Row(
                Modifier
                    .padding(top = 2.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .clickable(role = Role.Button) { callbacks.onRetry(message) }
                    .padding(horizontal = 8.dp, vertical = 4.dp)
                    .semantics(mergeDescendants = true) { contentDescription = label },
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    Icons.Rounded.ErrorOutline,
                    contentDescription = null,
                    tint = AetherTheme.colors.error,
                    modifier = Modifier.size(14.dp),
                )
                Spacer(Modifier.width(4.dp))
                Text(label, style = AetherTheme.typography.caption, color = AetherTheme.colors.error)
            }
        }
        AnimatedVisibility(revealed, enter = expandVertically() + fadeIn(), exit = shrinkVertically() + fadeOut()) {
            RevealedDetails(message, formatters)
        }
    }
}

@Composable
private fun RevealedDetails(message: MessageUiModel, formatters: ChatFormatters) {
    val secondary = AetherTheme.colors.inkSecondary
    val parts = buildList {
        add(formatters.dateTime(message.timestampMillis))
        message.tick?.let { add(stringResource(it.labelRes())) }
        if (message.isSilent) add(stringResource(R.string.chat_silent_badge))
        message.expiresAtMillis?.let { at ->
            add(stringResource(R.string.chat_expires_in, ChatFormatters.duration((at - System.currentTimeMillis()).coerceAtLeast(0))))
        }
    }
    Row(Modifier.padding(horizontal = 12.dp, vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
        if (message.isStarred) {
            Icon(
                AetherIcons.vector(AetherIcon.Star),
                contentDescription = stringResource(R.string.chat_action_star),
                tint = AetherTheme.colors.accent,
                modifier = Modifier.size(12.dp),
            )
            Spacer(Modifier.width(4.dp))
        }
        Text(
            parts.joinToString(" · "),
            style = AetherTheme.typography.caption,
            color = secondary,
            modifier = Modifier.testTag("revealed-${message.id}"),
        )
    }
}

private fun MessageTickStatus.labelRes(): Int = when (this) {
    MessageTickStatus.Queued -> R.string.chat_status_queued
    MessageTickStatus.Sent -> R.string.chat_status_sent
    MessageTickStatus.Delivered -> R.string.chat_status_delivered
    MessageTickStatus.Read -> R.string.chat_status_read
    MessageTickStatus.Failed -> R.string.chat_status_failed
}

private const val PULSE_MILLIS = 1600
private const val HIGHLIGHT_ALPHA = 0.28f
private const val SELECTED_ALPHA = 0.12f
