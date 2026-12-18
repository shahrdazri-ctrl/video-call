package com.aether.feature.home.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.aether.core.designsystem.haptics.AetherHaptics
import com.aether.core.designsystem.haptics.HapticEvent
import com.aether.core.designsystem.haptics.NoOpAetherHaptics
import com.aether.core.designsystem.theme.AetherTheme
import com.aether.feature.home.R
import com.aether.feature.home.model.ChatRowUi
import com.aether.feature.home.model.ChatSwipeAction
import com.aether.feature.home.model.SwipeDetents
import kotlin.math.roundToInt
import kotlinx.collections.immutable.toImmutableList
import kotlinx.coroutines.launch

/**
 * Phase 087 — a chat row with tactile swipe detents. Dragging towards the end edge passes "read/unread" then "pin";
 * towards the start edge "mute" then "archive". Each detent crossing (either way) ticks the haptics, the label behind
 * the row names the action that release will run, and the row springs back. Every action is also exposed as an
 * accessibility custom action, so nothing depends on the gesture.
 */
@Composable
internal fun SwipeableChatRow(
    row: ChatRowUi,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    onAction: (ChatSwipeAction) -> Unit,
    modifier: Modifier = Modifier,
    haptics: AetherHaptics = NoOpAetherHaptics,
) {
    val density = LocalDensity.current
    val detent = with(density) { DETENT.toPx() }
    val max = detent * (SwipeDetents.COUNT + OVERSHOOT)
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val offset = remember { Animatable(0f) }
    var level by remember { mutableIntStateOf(0) }
    val scope = rememberCoroutineScope()
    val labels = ChatSwipeAction.entries.associateWith { actionLabel(row, it) }
    // Remembered so a recomposition of the list does not hand every ChatRow a fresh (unequal) action list.
    val actions = remember(labels, onAction) {
        ChatSwipeAction.entries.map { action ->
            CustomAccessibilityAction(labels.getValue(action)) {
                onAction(action)
                true
            }
        }.toImmutableList()
    }
    val dragState = rememberDraggableState { delta ->
        scope.launch {
            // Offset is kept in "towards the end edge" terms so the detents mean the same thing in RTL.
            val next = (offset.value + if (rtl) -delta else delta).coerceIn(-max, max)
            offset.snapTo(next)
            val reached = SwipeDetents.level(next, detent)
            if (reached != level) {
                level = reached
                haptics.perform(HapticEvent.SwipeReplyThreshold)
            }
        }
    }
    Box(modifier.fillMaxWidth().testTag(HomeTestTags.swipe(row.id))) {
        val action = SwipeDetents.actionAt(level)
        if (offset.value != 0f) {
            SwipeBackground(towardsEnd = offset.value > 0, label = action?.let(labels::getValue), active = action != null)
        }
        ChatRow(
            row,
            onClick = onClick,
            onLongClick = onLongClick,
            customActions = actions,
            modifier = Modifier
                .offset { IntOffset(((if (rtl) -offset.value else offset.value)).roundToInt(), 0) }
                .background(AetherTheme.colors.canvas)
                .draggable(
                    state = dragState,
                    orientation = Orientation.Horizontal,
                    onDragStopped = {
                        SwipeDetents.actionAt(level)?.let(onAction)
                        level = 0
                        offset.animateTo(0f, spring(dampingRatio = SPRING_DAMPING, stiffness = SPRING_STIFFNESS))
                    },
                ),
        )
    }
}

@Composable
private fun androidx.compose.foundation.layout.BoxScope.SwipeBackground(towardsEnd: Boolean, label: String?, active: Boolean) {
    val colors = AetherTheme.colors
    val fill = when {
        !active -> colors.surfaceElevated
        towardsEnd -> colors.accent
        else -> colors.alert
    }
    val ink = when {
        !active -> colors.inkSecondary
        towardsEnd -> colors.onAccent
        else -> colors.onAlert
    }
    Row(
        Modifier.matchParentSize().background(fill).padding(horizontal = 24.dp),
        horizontalArrangement = if (towardsEnd) Arrangement.Start else Arrangement.End,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label.orEmpty(), style = AetherTheme.typography.label, color = if (label == null) Color.Transparent else ink)
    }
}

@Composable
private fun actionLabel(row: ChatRowUi, action: ChatSwipeAction): String = stringResource(
    when (action) {
        ChatSwipeAction.ToggleRead -> if (row.hasUnread) R.string.home_action_mark_read else R.string.home_action_mark_unread
        ChatSwipeAction.TogglePin -> if (row.pinned) R.string.home_action_unpin else R.string.home_action_pin
        ChatSwipeAction.ToggleMute -> if (row.muted) R.string.home_action_unmute else R.string.home_action_mute
        ChatSwipeAction.ToggleArchive -> if (row.archived) R.string.home_action_unarchive else R.string.home_action_archive
    },
)

private val DETENT = 88.dp
private const val OVERSHOOT = 0.4f
private const val SPRING_DAMPING = 0.72f
private const val SPRING_STIFFNESS = 520f
