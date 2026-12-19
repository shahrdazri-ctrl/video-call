package com.aether.feature.chat.conversation.components

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.PushPin
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.aether.core.designsystem.glass.AetherGlassSurface
import com.aether.core.designsystem.theme.AetherTheme
import com.aether.core.designsystem.theme.cabochon
import com.aether.feature.chat.R
import com.aether.feature.chat.conversation.PinnedUi
import com.aether.feature.chat.model.MessageKind
import kotlinx.collections.immutable.ImmutableList

/** Pure pinned-banner cycling (Phase 109): newest pin first, each tap jumps then advances, wrapping around. */
object PinnedCycler {
    fun current(index: Int, size: Int): Int = if (size == 0) 0 else index.mod(size)

    fun next(index: Int, size: Int): Int = if (size == 0) 0 else (current(index, size) + 1) % size
}

/**
 * Phase 109 — frosted single-line pinned banner. Shows "Pinned message i of n" with segment indicators; tapping jumps
 * to the shown pin and advances to the next one, so repeated taps walk the carousel.
 */
@Composable
fun PinnedBanner(
    pinned: ImmutableList<PinnedUi>,
    onJump: (String) -> Unit,
    onUnpin: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    if (pinned.isEmpty()) return
    var index by remember { mutableIntStateOf(0) }
    val shown = PinnedCycler.current(index, pinned.size)
    val pin = pinned[shown]
    val colors = AetherTheme.colors
    AetherGlassSurface(modifier.fillMaxWidth().padding(horizontal = 8.dp), shape = RoundedCornerShape(18.dp)) {
        Row(
            Modifier
                .fillMaxWidth()
                .clickable(role = Role.Button) {
                    onJump(pin.messageId)
                    index = PinnedCycler.next(shown, pinned.size)
                }
                .padding(start = 12.dp, top = 6.dp, bottom = 6.dp)
                .testTag("pinned-banner"),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.height(34.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                pinned.indices.forEach { i ->
                    Box(
                        Modifier
                            .width(3.dp)
                            .weight(1f)
                            .background(if (i == shown) colors.accent else colors.hairline, RoundedCornerShape(2.dp)),
                    )
                }
            }
            Spacer(Modifier.width(10.dp))
            Icon(Icons.Rounded.PushPin, contentDescription = null, tint = colors.accent, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(8.dp))
            AnimatedContent(
                pin,
                transitionSpec = { slideInVertically { it } + fadeIn() togetherWith slideOutVertically { -it } + fadeOut() },
                label = "pin",
                modifier = Modifier.weight(1f),
            ) { p ->
                Column {
                    Text(
                        stringResource(R.string.chat_pinned_label, PinnedCycler.current(pinned.indexOf(p), pinned.size) + 1, pinned.size),
                        style = AetherTheme.typography.labelSmall,
                        color = colors.accent,
                        maxLines = 1,
                    )
                    Text(
                        p.snippet.ifEmpty { stringResource(kindLabel(p.kind)) },
                        style = AetherTheme.typography.bodySmall,
                        color = colors.ink,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.testTag("pinned-snippet"),
                    )
                }
            }
            IconButton(onClick = { onUnpin(pin.messageId) }) {
                Icon(Icons.Rounded.Close, contentDescription = stringResource(R.string.chat_pinned_unpin), tint = colors.inkSecondary)
            }
        }
    }
}

internal fun kindLabel(kind: MessageKind): Int = when (kind) {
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
    else -> R.string.chat_unsupported
}

/** Centered chip between days (and the floating date pill uses the same look). */
@Composable
fun DayChip(label: String, modifier: Modifier = Modifier) {
    Box(modifier.padding(vertical = 6.dp).cabochon(RoundedCornerShape(18.dp), raised = false)) {
        Text(
            label,
            style = AetherTheme.typography.labelSmall,
            color = AetherTheme.colors.ink,
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp),
        )
    }
}

@Composable
fun DayDividerRow(label: String) {
    Box(Modifier.fillMaxWidth().testTag("day-divider"), contentAlignment = Alignment.Center) { DayChip(label) }
}

@Composable
fun UnreadDividerRow(count: Int) {
    val colors = AetherTheme.colors
    Box(
        Modifier.fillMaxWidth().padding(vertical = 6.dp).background(colors.surfaceGlass).testTag("unread-divider"),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            pluralStringResource(R.plurals.chat_unread_divider, count, count),
            style = AetherTheme.typography.labelSmall,
            color = colors.accent,
            modifier = Modifier.padding(vertical = 4.dp),
        )
    }
}

/** Phase 089 — jump-to-bottom FAB with the unread counter badge. */
@Composable
fun JumpToBottomFab(visible: Boolean, unread: Int, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val colors = AetherTheme.colors
    val label = if (unread > 0) pluralStringResource(
        R.plurals.chat_jump_unread,
        unread,
        unread,
    ) else stringResource(R.string.chat_jump_to_bottom)
    AnimatedVisibility(visible, modifier = modifier, enter = scaleIn() + fadeIn(), exit = scaleOut() + fadeOut()) {
        Box {
            AetherGlassSurface(
                Modifier
                    .padding(top = 8.dp, end = 4.dp)
                    .size(44.dp)
                    .clip(CircleShape)
                    .clickable(role = Role.Button, onClick = onClick)
                    .semantics { contentDescription = label }
                    .testTag("jump-fab"),
                shape = CircleShape,
            ) {
                Icon(
                    Icons.Rounded.KeyboardArrowDown,
                    contentDescription = null,
                    tint = colors.ink,
                    modifier = Modifier.align(Alignment.Center),
                )
            }
            if (unread > 0) {
                Text(
                    if (unread > MAX_BADGE) "$MAX_BADGE+" else unread.toString(),
                    style = AetherTheme.typography.labelSmall,
                    color = colors.onAccent,
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .background(colors.accent, RoundedCornerShape(10.dp))
                        .padding(horizontal = 6.dp, vertical = 1.dp)
                        .testTag("jump-fab-badge"),
                )
            }
        }
    }
}

private const val MAX_BADGE = 99
