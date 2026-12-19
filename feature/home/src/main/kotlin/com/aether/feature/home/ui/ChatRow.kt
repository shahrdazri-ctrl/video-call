package com.aether.feature.home.ui

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.onLongClick
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.aether.core.designsystem.avatar.AetherAvatar
import com.aether.core.designsystem.icon.AetherIcon
import com.aether.core.designsystem.icon.AetherIcons
import com.aether.core.designsystem.icon.AnimatedMessageTick
import com.aether.core.designsystem.navigation.AetherBadge
import com.aether.core.designsystem.theme.AetherTheme
import com.aether.core.designsystem.theme.touchLight
import com.aether.feature.home.R
import com.aether.feature.home.model.ActivityKind
import com.aether.feature.home.model.ChatPreview
import com.aether.feature.home.model.ChatRowUi
import com.aether.feature.home.model.LiveActivity
import com.aether.feature.home.model.PreviewKind
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.persistentListOf

/** One chat row: avatar, title + time (with delivery tick), live activity / draft / preview, and unread badge. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun ChatRow(
    row: ChatRowUi,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    onLongClick: (() -> Unit)? = null,
    customActions: ImmutableList<CustomAccessibilityAction> = persistentListOf(),
) {
    val colors = AetherTheme.colors
    val type = AetherTheme.typography
    val secondLine = secondLine(row)
    val description = listOfNotNull(
        row.title,
        secondLine.text,
        row.timeLabel,
        if (row.unread > 0) stringResource(R.string.home_unread, row.unread) else null,
        if (row.mentions > 0) stringResource(R.string.home_mention) else null,
        if (row.muted) stringResource(R.string.home_muted) else null,
    ).joinToString(", ")
    val peekLabel = stringResource(R.string.home_peek)
    Row(
        modifier
            .fillMaxWidth()
            .heightIn(min = ROW_HEIGHT)
            .then(
                if (row.pinned) {
                    val shape = RoundedCornerShape(23.dp)
                    val rim = if (colors.isDark) Color(0x66FFC98E) else Color(0x70B1783E)
                    Modifier.padding(horizontal = 11.dp, vertical = 3.dp)
                        .clip(shape)
                        .background(
                            Brush.horizontalGradient(
                                listOf(
                                    colors.surfaceElevated, colors.surface,
                                    colors.accent.copy(alpha = if (colors.isDark) 0.15f else 0.10f),
                                ),
                            ),
                        )
                        .border(0.8.dp, Brush.linearGradient(listOf(rim, colors.hairline, colors.accent.copy(alpha = 0.32f))), shape)
                } else {
                    Modifier
                },
            )
            .touchLight(RoundedCornerShape(20.dp), depth = 0.025f)
            // Retain the row artwork while the list translates it under the glass bar.
            .graphicsLayer {
                if (row.activity == null && size.width * size.height <= 320_000f) {
                    compositingStrategy = CompositingStrategy.Offscreen
                }
            }
            .testTag(HomeTestTags.row(row.id))
            .combinedClickable(onClick = onClick, onLongClick = onLongClick, onLongClickLabel = peekLabel)
            .clearAndSetSemantics {
                contentDescription = description
                onClick { onClick(); true }
                if (onLongClick != null) onLongClick(peekLabel) { onLongClick(); true }
                if (customActions.isNotEmpty()) this.customActions = customActions
            }
            .padding(horizontal = if (row.pinned) 10.dp else 20.dp, vertical = if (row.pinned) 8.dp else 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        AetherAvatar(row.avatar, size = 56.dp, contentDescription = null)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    row.title,
                    style = if (row.hasUnread) type.titleSmall else type.bodyEmphasis,
                    color = colors.ink,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f).padding(end = 8.dp),
                )
                if (row.pinned) {
                    Icon(
                        AetherIcons.vector(AetherIcon.Pin),
                        contentDescription = null,
                        tint = if (colors.isDark) Color(0xFFEDBF7E) else Color(0xFFA56623),
                        modifier = Modifier.padding(end = 6.dp).size(15.dp),
                    )
                }
                row.tick?.let { AnimatedMessageTick(it, Modifier.padding(end = 4.dp)) }
                Text(
                    row.timeLabel,
                    style = type.timestamp,
                    color = if (row.hasUnread && !row.muted) colors.accent else colors.inkSecondary,
                )
            }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    secondLine.annotated(),
                    style = if (secondLine.live) type.label else type.bodySmall,
                    color = if (secondLine.live) colors.accent else colors.inkSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f).testTag(HomeTestTags.preview(row.id)),
                )
                Trailing(row)
            }
        }
    }
}

@Composable
private fun Trailing(row: ChatRowUi) {
    val colors = AetherTheme.colors
    when {
        row.mentions > 0 -> Text(
            "@",
            style = AetherTheme.typography.label,
            color = colors.onAccent,
            modifier = Modifier.background(colors.accent, CircleShape).padding(horizontal = 6.dp),
        )
        row.unread > 0 -> AetherBadge(row.unread, Modifier.testTag(HomeTestTags.badge(row.id)))
        row.markedUnread -> Spacer(Modifier.size(10.dp).background(colors.accent, CircleShape))
    }
}

/** The second line, resolved to text; [prefix] (draft label / sender) is drawn emphasised. */
private class SecondLine(val prefix: String?, val body: String, val live: Boolean, val draft: Boolean) {
    val text: String get() = listOfNotNull(prefix, body).joinToString(" ")

    @Composable
    fun annotated(): androidx.compose.ui.text.AnnotatedString = androidx.compose.ui.text.buildAnnotatedString {
        if (prefix != null) {
            val color = if (draft) AetherTheme.colors.error else AetherTheme.colors.ink
            pushStyle(androidx.compose.ui.text.SpanStyle(color = color))
            append(prefix)
            pop()
            append(' ')
        }
        append(body)
    }
}

@Composable
private fun secondLine(row: ChatRowUi): SecondLine {
    row.activity?.let { return SecondLine(null, activityText(it), live = true, draft = false) }
    row.draft?.let { return SecondLine(stringResource(R.string.home_draft), it, live = false, draft = true) }
    return when (val preview = row.preview) {
        ChatPreview.Empty -> SecondLine(null, stringResource(R.string.home_no_messages), live = false, draft = false)
        ChatPreview.Deleted -> SecondLine(null, stringResource(R.string.home_deleted), live = false, draft = false)
        is ChatPreview.Message -> {
            val label = kindLabel(preview.kind)
            val body = when {
                preview.kind == PreviewKind.Text -> preview.text.orEmpty()
                preview.text.isNullOrBlank() -> label
                else -> "$label · ${preview.text}"
            }
            val sender = when {
                preview.fromSelf -> stringResource(R.string.home_you) + ":"
                preview.sender != null -> preview.sender + ":"
                else -> null
            }
            SecondLine(sender, body, live = false, draft = false)
        }
    }
}

@Composable
private fun activityText(activity: LiveActivity): String {
    val actor = activity.actor
    return when (activity.kind) {
        ActivityKind.Typing -> actor?.let { stringResource(R.string.home_named_typing, it) } ?: stringResource(R.string.home_typing)
        ActivityKind.RecordingVoice -> actor?.let { stringResource(R.string.home_named_recording_voice, it) }
            ?: stringResource(R.string.home_recording_voice)
        ActivityKind.RecordingVideo -> actor?.let { stringResource(R.string.home_named_recording_video, it) }
            ?: stringResource(R.string.home_recording_video)
    }
}

@Composable
internal fun kindLabel(kind: PreviewKind): String = stringResource(
    when (kind) {
        PreviewKind.Text, PreviewKind.Other -> R.string.home_preview_other
        PreviewKind.Photo -> R.string.home_preview_photo
        PreviewKind.Video -> R.string.home_preview_video
        PreviewKind.Voice -> R.string.home_preview_voice
        PreviewKind.VideoCircle -> R.string.home_preview_video_circle
        PreviewKind.Document -> R.string.home_preview_document
        PreviewKind.Sticker -> R.string.home_preview_sticker
        PreviewKind.Gif -> R.string.home_preview_gif
        PreviewKind.Location -> R.string.home_preview_location
        PreviewKind.Contact -> R.string.home_preview_contact
        PreviewKind.Poll -> R.string.home_preview_poll
        PreviewKind.Checklist -> R.string.home_preview_checklist
        PreviewKind.Call -> R.string.home_preview_call
        PreviewKind.Album -> R.string.home_preview_album
        PreviewKind.Event -> R.string.home_preview_event
        PreviewKind.StoryReply -> R.string.home_preview_story_reply
    },
)

private val ROW_HEIGHT = 76.dp
